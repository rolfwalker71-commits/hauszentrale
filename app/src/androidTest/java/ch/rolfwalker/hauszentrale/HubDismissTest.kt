package ch.rolfwalker.hauszentrale

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HubScreen
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.time.Instant
import kotlin.concurrent.thread

/**
 * The permanent page on a Hub against a made-up Home Assistant in this test: switched off there it stays away, after an
 * interruption it returns. Takes eight minutes. Changes the settings of the device: only run on an emulator, never on a box.
 */
@RunWith(AndroidJUnit4::class)
class HubDismissTest {
    private class Player(val id: String) {
        @Volatile var state = "off"; @Volatile var content: String? = null; @Volatile var pushes = 0; @Volatile var stops = 0
        val log = mutableListOf<Triple<Long, String, String?>>()
        @Synchronized fun to(st: String, c: String? = null) { state = st; content = c; log += Triple(System.currentTimeMillis(), st, c) }
        private fun q(s: String?) = if (s == null) "null" else "\"$s\""
        fun json() = """{"id":"$id","name":"$id","state":"$state","content":${q(content)},"model":"Google Nest Hub"}"""
        @Synchronized fun history(from: Long): String {
            val before = log.lastOrNull { it.first < from }
            return (listOfNotNull(before) + log.filter { it.first >= from }).joinToString(",", "[[", "]]") { """{"entity_id":"$id","state":"${it.second}","attributes":{"media_content_id":${q(it.third)}}}""" }
        }
    }

    private val hubs = listOf("own_off", "own_announce", "own_paused", "music", "other_off", "other_short").map { Player("media_player.$it") }
    private fun hub(n: String) = hubs.first { it.id == "media_player.$n" }

    private fun serve(s: Socket) = s.use {
        val r = s.getInputStream().bufferedReader(); val (_, path) = r.readLine().split(' '); var len = 0
        while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; if (l.startsWith("content-length:", true)) len = l.substringAfter(':').trim().toInt() }
        val body = CharArray(len).also { b -> var n = 0; while (n < len) { val k = r.read(b, n, len - n); if (k < 0) break; n += k } }.concatToString()
        val p = hubs.firstOrNull { "\"${it.id}\"" in body || path.contains("filter_entity_id=${it.id}&") }
        val out = when {
            path.endsWith("/template") -> hubs.joinToString(",", """{"tts":[],"players":[""", "]}") { it.json() }
            path.endsWith("/play_media") -> { p!!.pushes++; p.to("playing", Regex("\"media_content_id\":\"([^\"]+)\"").find(body)!!.groupValues[1]); "[]" }
            path.endsWith("/turn_off") -> { p!!.stops++; p.to("off"); "[]" }
            "/history/period/" in path -> p!!.history(Instant.parse(URLDecoder.decode(path.substringAfter("/period/").substringBefore('?'), "UTF-8")).toEpochMilli())
            else -> "[]"
        }.toByteArray()
        s.getOutputStream().run { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
    }

    @Test fun staysOffOrReturns() {
        val srv = ServerSocket(0)
        thread(isDaemon = true) { while (true) { val s = srv.accept(); thread { runCatching { serve(s) }.onFailure { Log.w("HzHubTest", "$it") } } } }
        Settings.haUrl = "http://127.0.0.1:${srv.localPort}"; Secrets.set(Secrets.HA_TOKEN, "erfunden"); Settings.hubNightOff = false
        val other = "http://10.9.9.9:4000/" + "0a".repeat(16) + ".mp4"
        hub("other_off").to("playing", other); hub("other_short").to("playing", other); hub("music").to("playing", "http://radio/x")
        Settings.hubPinned = hubs.map { it.id }
        HubScreen.start(InstrumentationRegistry.getInstrumentation().targetContext)
        fun rest(s: Int) = Thread.sleep(s * 1000L)
        rest(110)
        val pushed = hubs.associate { it.id.substringAfter('.') to it.pushes }
        assertEquals(mapOf("own_off" to 1, "own_announce" to 1, "own_paused" to 1, "music" to 0, "other_off" to 0, "other_short" to 0), pushed)
        hub("own_off").to("off"); hub("own_paused").run { to("paused", content) }; hub("music").to("off"); hub("other_short").to("off")
        hub("own_announce").run { to("playing", "http://ha/tts.mp3"); rest(4); to("off") }
        rest(300)
        hub("other_off").to("idle", other); rest(30); hub("other_off").to("off")
        rest(75)
        val end = hubs.associate { it.id.substringAfter('.') to "${if (it.id in Settings.hubPinned) "ein" else "aus"} ${it.state} ${it.pushes}" }
        Log.i("HzHubTest", "$end")
        Settings.hubPinned = emptyList(); Settings.hubNightOff = true; Settings.haUrl = ""; Secrets.set(Secrets.HA_TOKEN, "")
        assertEquals(mapOf("own_off" to "aus off 1", "own_announce" to "ein playing 2", "own_paused" to "aus off 1", "music" to "ein playing 1", "other_off" to "aus off 0", "other_short" to "ein playing 1"), end)
    }
}
