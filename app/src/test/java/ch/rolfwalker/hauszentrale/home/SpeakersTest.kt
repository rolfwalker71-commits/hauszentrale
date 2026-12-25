package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

class SpeakersTest {
    @Test fun parse() {
        val s = Speakers.parse("""{"players":[{"id":"media_player.kuche","name":"Küche","state":"playing","volume":0.35,"muted":false,"title":"SRF 3","artist":null,"app":"Default Media Receiver","content":"u","model":"Google Nest Hub"},{"id":"media_player.wz","name":"Wohnzimmer ","state":"off","volume":null,"muted":null,"title":null,"artist":null,"app":null,"content":null,"model":"4K Google TV Box"}],"tts":["tts.google"]}""")
        assertEquals(listOf("tts.google"), s.tts)
        val (k, w) = s.speakers
        assertTrue(k.hub && k.playing && !k.tv); assertEquals("SRF 3", k.what()); assertEquals(0.35f, k.volume)
        assertTrue(w.tv && !w.hub); assertEquals("Wohnzimmer", w.name); assertEquals("aus", w.what()); assertNull(w.volume)
    }

    @Test fun quietHours() {
        fun q(h: Int) = Speakers.quiet(LocalTime.of(h, 30), 21, 7)
        assertTrue(q(21)); assertTrue(q(3)); assertTrue(q(6)); assertFalse(q(7)); assertFalse(q(20))
        assertTrue(Speakers.quiet(LocalTime.of(13, 0), 12, 14)); assertFalse(Speakers.quiet(LocalTime.of(13, 0), 7, 7))
    }

    @Test fun commands() {
        val c = HaCommands.Command.of("wohnzimmer", "APP", "Zattoo")!!
        assertTrue(c.isFor("Wohnzimmer ")); assertFalse(c.isFor("Schlafzimmer"))
        assertNull(HaCommands.Command.of("", "rm", "x")); assertTrue(HaCommands.Command.of("", "pause", "")!!.isFor("egal"))
    }

    @Test fun stations() = assertEquals(listOf("A"), Speakers.parseStations("A|https://x/y\nkaputt\nB|ftp://z").map { it.name })

    @Test fun permanentPage() {
        val u = "http://192.168.1.5:4000/" + "0a".repeat(16) + ".png"; val old = u.replace("4000", "4001"); val other = u.replace("1.5", "1.6")
        fun s(state: String, content: String? = null) = Speakers.Speaker("media_player.k", "K", state, null, false, null, null, null, "Google Nest Hub", content)
        fun st(x: Speakers.Speaker, due: Boolean = false, night: Boolean = false) = HubScreen.step(x, u, due, night, "192.168.1.5").name
        assertEquals("KEEP", st(s("playing", u))); assertEquals("KEEP", st(s("idle", u))); assertEquals("RENEW", st(s("playing", u), true))
        assertEquals("RENEW", st(s("playing", old))); assertEquals("LEAVE", st(s("playing", other)))
        assertEquals("LEAVE", st(s("playing", "https://radio/x"))); assertEquals("LEAVE", st(s("paused", "x"))); assertEquals("LEAVE", st(s("unavailable")))
        assertEquals("WAIT", st(s("off"))); assertEquals("HIDE", st(s("playing", u), false, true)); assertEquals("LEAVE", st(s("off"), false, true))
        assertEquals(false, s("playing", u).playing); assertEquals("zeigt Infos", s("playing", u).what())
    }

    @Test fun hubVideo() {
        val u = "http://192.168.1.5:4000/" + "0a".repeat(16) + ".mp4"
        fun s(state: String) = Speakers.Speaker("media_player.k", "K", state, null, false, null, null, null, "Google Nest Hub", u)
        fun st(state: String, due: Boolean = false) = HubScreen.step(s(state), u, due, false, "192.168.1.5").name
        assertEquals("KEEP", st("playing")); assertEquals("KEEP", st("buffering")); assertEquals("RENEW", st("playing", true))
        assertEquals("RENEW", st("paused")); assertEquals("WAIT", st("idle")); assertEquals("WAIT", st("off"))
        assertEquals(true, s("playing").page); assertEquals(false, s("playing").playing)
    }

    @Test fun switchedOffAtTheHub() {
        val u = "http://192.168.1.5:4000/" + "0a".repeat(16) + ".mp4"
        val seen = Speakers.parseSeen("""[[{"entity_id":"media_player.k","state":"idle","attributes":{"media_content_id":"http://ha/tts.mp3"}},{"state":"playing","attributes":{"media_content_id":"$u"}},{"state":"off","attributes":{}}]]""")
        assertEquals(listOf("idle" to "http://ha/tts.mp3", "playing" to u, "off" to null), seen)
        fun d(kept: Boolean, min: Int, l: List<Pair<String, String?>>?) = HubScreen.dismissed(kept, u, min * 60_000L, l)
        assertTrue(d(false, 5, seen)); assertTrue(d(true, 5, null)); assertTrue(d(true, 5, emptyList()))
        // never arrived, ran out, announcement or music in between, Hub restarted
        assertFalse(d(false, 1, null)); assertFalse(d(true, 15, seen))
        assertFalse(d(true, 5, seen + ("playing" to "http://ha/tts.mp3"))); assertFalse(d(true, 5, seen + ("unavailable" to null)))
        assertEquals(emptyList<Any>(), Speakers.parseSeen("[]"))
    }

    @Test fun ranges() {
        assertEquals(null, HubScreen.range(null, 100)); assertEquals(0..99, HubScreen.range("bytes=0-", 100)); assertEquals(10..19, HubScreen.range(" bytes=10-19", 100))
        assertEquals(90..99, HubScreen.range("bytes=90-500", 100)); assertEquals(95..99, HubScreen.range("bytes=-5", 100)); assertEquals(null, HubScreen.range("bytes=100-", 100))
    }
}
