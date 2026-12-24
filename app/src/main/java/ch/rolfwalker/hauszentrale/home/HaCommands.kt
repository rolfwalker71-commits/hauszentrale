package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import android.view.KeyEvent
import ch.rolfwalker.hauszentrale.MainActivity
import ch.rolfwalker.hauszentrale.apps.AppRepo
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import ch.rolfwalker.hauszentrale.system.Device
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * TV only, off until switched on: the box listens on Home Assistant's websocket for the event «hauszentrale», which
 * scripts there send (and Google Home starts those by voice). Only the few actions in [run] exist.
 * event_data: box (part of the box name, empty = all), aktion, wert.
 */
object HaCommands {
    private const val TAG = "HzCommands"
    const val EVENT = "hauszentrale"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val _status = MutableStateFlow("aus")
    val status: StateFlow<String> = _status
    private var app: Context? = null
    private var socket: WebSocket? = null
    private var retry: Job? = null
    private var fails = 0

    @Synchronized fun start(ctx: Context) { app = ctx.applicationContext; restart() }

    @Synchronized fun restart() {
        retry?.cancel(); retry = null
        socket?.let { val s = it; socket = null; s.cancel() }
        val ctx = app ?: return
        if (!Settings.haCommands || !Device.isTv(ctx)) { _status.value = "aus"; return }
        val base = HomeAssistant.base()
        if (!HomeAssistant.configured()) { _status.value = "Home Assistant ist nicht eingerichtet"; return }
        _status.value = "verbindet …"
        val client = Http.lan(null, timeoutSeconds = 15).first.newBuilder().pingInterval(30, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
        val req = runCatching { Request.Builder().url("$base/api/websocket").header("User-Agent", Http.USER_AGENT).build() }.getOrElse { _status.value = "Adresse ungültig"; return }
        socket = client.newWebSocket(req, Listener())
    }

    private class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== socket) return
            val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            when (o.str("type")) {
                "auth_required" -> webSocket.send(buildJsonObject { put("type", "auth"); put("access_token", HomeAssistant.token()) }.toString())
                "auth_ok" -> webSocket.send(buildJsonObject { put("id", 1); put("type", "subscribe_events"); put("event_type", EVENT) }.toString())
                "auth_invalid" -> { _status.value = "Token ungültig"; synchronized(HaCommands) { socket = null }; webSocket.cancel() }
                "result" -> if (o.str("success") == "true") { fails = 0; _status.value = "bereit"; Log.i(TAG, "bereit") }
                    else { _status.value = "Home Assistant lehnt ab: das Token braucht ein Administrator-Konto"; Log.w(TAG, "Abo abgelehnt") }
                "event" -> ((o["event"] as? JsonObject)?.get("data") as? JsonObject)?.let { d ->
                    val c = Command.of(d.str("box").orEmpty(), d.str("aktion").orEmpty(), d.str("wert").orEmpty())
                    if (c != null && c.isFor(Device.name())) scope.launch { runCatching { run(app!!, c) }.onFailure { Log.w(TAG, "${c.action}: ${it.message}") } }
                }
            }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket, t.message)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, reason)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    private fun lost(w: WebSocket, why: String?): Unit = synchronized(this) {
        if (w !== socket) return
        socket = null
        _status.value = "getrennt, neuer Versuch folgt"
        val wait = (5_000L shl fails.coerceAtMost(6)).coerceAtMost(300_000L); fails++
        Log.i(TAG, "getrennt (${why ?: "?"}), neu in ${wait / 1000} s")
        retry = scope.launch { delay(wait); restart() }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    data class Command(val box: String, val action: String, val value: String) {
        fun isFor(name: String) = box.isBlank() || name.trim().contains(box.trim(), true)
        companion object {
            val ACTIONS = setOf("app", "start", "pause", "weiter", "licht_ein", "licht_aus", "info", "timer", "timer_stopp", "karte")
            fun of(box: String, action: String, value: String) = action.trim().lowercase().takeIf { it in ACTIONS }?.let { Command(box, it, value.trim().take(200)) }
        }
    }

    private suspend fun run(ctx: Context, c: Command) {
        Log.i(TAG, "Befehl ${c.action}")
        when (c.action) {
            "app" -> {
                if (AppRepo.apps.value.isEmpty()) AppRepo.load(ctx)
                val a = AppRepo.apps.value.let { l -> l.firstOrNull { it.label.equals(c.value, true) } ?: l.firstOrNull { c.value.isNotBlank() && it.label.contains(c.value, true) } }
                if (a == null) Log.w(TAG, "App nicht gefunden") else { wake(ctx); AppRepo.launch(ctx, a) }
            }
            "start" -> { wake(ctx); ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "pause" -> key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
            "weiter" -> key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
            "licht_ein", "licht_aus" -> {
                val on = c.action == "licht_ein"
                val hits = Lamps.load().filter { c.value.isBlank() || it.name.contains(c.value, true) }
                hits.forEach { l -> Lamps.power(l.did, on)?.let { Log.w(TAG, "Lampe: $it") } }
            }
            "info" -> {
                Speakers.refresh()
                val s = Speakers.state.value.speakers.filter { it.available }
                val to = if (c.value.isNotBlank()) s.filter { it.id == c.value || it.name.contains(c.value, true) }.let { l -> l.filter { it.hub }.ifEmpty { l } } else s.filter { it.hub }
                val hub = to.firstOrNull()
                val err = if (hub == null) "nicht gefunden" else HubScreen.show(ctx, hub.id)
                if (err != null) Log.w(TAG, "Hub: $err")
            }
            "timer" -> c.value.toIntOrNull()?.takeIf { it in 1..720 }?.let { KitchenTimer.start(ctx, it * 60, "") }
            "timer_stopp" -> KitchenTimer.stop(ctx)
            "karte" -> if (c.value.isNotBlank()) ch.rolfwalker.hauszentrale.system.WarningOverlay.announce(ctx, c.value, "Home Assistant")
        }
    }

    private fun key(ctx: Context, k: Int) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k))
    }

    /** The user asked for the picture, so the screen may come on (the TV follows over HDMI). */
    @Suppress("DEPRECATION")
    private fun wake(ctx: Context) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        if (!pm.isInteractive) pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "hauszentrale:voice").acquire(5_000)
    }
}
