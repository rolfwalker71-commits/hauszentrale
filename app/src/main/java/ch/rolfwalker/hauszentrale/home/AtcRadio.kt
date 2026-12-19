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
    /** [station]: what the stream calls itself (Icecast/Shoutcast name, description, frequency if it gives one). */
    data class State(val phase: Phase = Phase.OFF, val error: String? = null, val station: String? = null)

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
            val station = runCatching { withContext(Dispatchers.IO) { station(stream) } }.getOrNull()
            _state.value = State(Phase.LOADING, station = station)
            val mp = MediaPlayer()
            player = mp
            runCatching {
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                mp.setDataSource(stream)
                mp.setOnPreparedListener { if (player === it) { it.start(); _state.value = State(Phase.PLAYING, station = station) } }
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

    /**
     * The stream's own name from its headers (icy-name, icy-description), e.g. "LSZH Approach 118.100".
     * Only the headers are read; the connection closes before any sound.
     */
    private fun station(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 6000
        c.setRequestProperty("Icy-MetaData", "1")
        return try {
            c.connect()
            val name = c.getHeaderField("icy-name")?.trim()?.takeIf { it.isNotEmpty() && !it.equals("no name", true) }
            val desc = c.getHeaderField("icy-description")?.trim()?.takeIf { it.isNotEmpty() && it != name && !it.equals("unspecified description", true) }
            val freq = Regex("""\b1[1-3]\d[.,]\d{1,3}\b""").find(listOfNotNull(name, desc).joinToString(" "))?.value
            listOfNotNull(name, desc?.takeIf { name == null || it.length < 60 }).joinToString(" · ").ifEmpty { null }
                ?.let { if (freq != null && !it.contains("MHz")) it.replace(freq, "$freq MHz") else it }
                ?.take(90)
        } finally { c.disconnect() }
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
