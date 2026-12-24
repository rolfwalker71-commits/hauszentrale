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
}
