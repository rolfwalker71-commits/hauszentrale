package ch.rolfwalker.hauszentrale.home

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Air traffic control radio in the flight view: plays one audio stream whose address the user enters in the
 * settings (nothing built in). Playlists (.pls, .m3u) are resolved to their first stream address.
 */
object AtcRadio {
    enum class Phase { OFF, LOADING, PLAYING, ERROR }
    data class State(val phase: Phase = Phase.OFF, val error: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var player: MediaPlayer? = null
    private var job: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main)

    fun start(url: String) {
        stop()
        if (url.isBlank()) return
        _state.value = State(Phase.LOADING)
        job = scope.launch {
            val stream = runCatching { withContext(Dispatchers.IO) { resolve(url.trim()) } }.getOrElse {
                _state.value = State(Phase.ERROR, "Stream nicht erreichbar"); return@launch
            }
            val mp = MediaPlayer()
            player = mp
            runCatching {
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                mp.setDataSource(stream)
                mp.setOnPreparedListener { if (player === it) { it.start(); _state.value = State(Phase.PLAYING) } }
                mp.setOnErrorListener { p, _, _ -> if (player === p) { release(); _state.value = State(Phase.ERROR, "Wiedergabe abgebrochen") }; true }
                mp.setOnCompletionListener { if (player === it) { release(); _state.value = State(Phase.ERROR, "Stream beendet") } }
                mp.prepareAsync()
            }.onFailure { release(); _state.value = State(Phase.ERROR, "Stream nicht abspielbar") }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        release()
        _state.value = State(Phase.OFF)
    }

    private fun release() {
        player?.let { runCatching { it.stop() }; runCatching { it.release() } }
        player = null
    }

    /** A playlist address becomes the first stream address in it; anything else stays as it is. */
    private fun resolve(url: String): String {
        val path = url.substringBefore('?').lowercase()
        if (!path.endsWith(".pls") && !path.endsWith(".m3u")) return url
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        val text = c.inputStream.bufferedReader().use { it.readText() }
        return text.lineSequence().map { it.trim().substringAfter('=', it.trim()) }.firstOrNull { it.startsWith("http") } ?: error("leer")
    }
}
