package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Answers of the NHL as fetched on 25.12.2026. */
class NhlTest {
    private fun file(n: String) = json.parseToJsonElement(javaClass.getResource("/$n.json")!!.readText()).obj()!!
    private val list = Nhl.schedule(file("nhl_schedule"), ZoneId.of("Europe/Zurich"))
    private fun at(s: String) = Instant.parse(s).toEpochMilli()

    @Test fun scheduleInSwissTime() {
        val next = list.last().g
        assertEquals("2026-12-27", next.date); assertEquals("01:00", next.time); assertEquals("DET", next.away.abbr)
        assertEquals("shootout", list.first().g.decision); assertEquals("2:3", list.first().g.score)
    }

    @Test fun pick() {
        val a = list.first(); val b = list.last()
        assertEquals(a, Nhl.pick(list, at("2026-12-23T07:00:00Z")))   // the morning after: result
        assertEquals(b, Nhl.pick(list, at("2026-12-25T07:00:00Z")))   // then the next game
        assertEquals(b, Nhl.pick(list, at("2026-12-27T01:30:00Z")))   // running
        assertNull(Nhl.pick(list, at("2027-01-27T01:30:00Z")))
    }

    @Test fun finishedGame() {
        val o = file("nhl_landing"); val ev = Nhl.events(o); val g = Nhl.game(o, list.first(), ev)
        assertTrue(g.finished); assertEquals("2:3", g.score); assertEquals("shootout", g.decision); assertNull(g.clock)
        assertEquals(4, ev.count { it.type == "goal" }); assertEquals(2, g.periods.sumOf { it.first }); assertEquals(2, g.periods.sumOf { it.second })
        val first = ev.first { it.type == "goal" }
        assertEquals("03:55", first.time); assertEquals("WPG", first.teamId); assertEquals(listOf("PP"), first.tags); assertEquals(2, first.assists.size)
        assertEquals("Hoher Stock", ev.first { it.type == "penalty" }.detail)
        assertEquals("Connor 1 Tor", Nhl.points(o, mapOf(8478398L to "Connor", 1L to "Niemand")))
    }

    @Test fun runningGame() {
        val txt = javaClass.getResource("/nhl_landing.json")!!.readText()
            .replace("\"gameState\": \"OFF\"", "\"gameState\": \"LIVE\"").replace("\"gameState\":\"OFF\"", "\"gameState\":\"LIVE\"")
            .replace(Regex("\"periodDescriptor\": ?\\{\"number\": ?5, ?\"periodType\": ?\"SO\""), "\"situation\":{\"homeTeam\":{\"situationDescriptions\":[\"PP\"]},\"awayTeam\":{}},\"periodDescriptor\":{\"number\":2,\"periodType\":\"REG\"")
            .replace(Regex("\"secondsRemaining\": ?0"), "\"secondsRemaining\":466")
        val o = json.parseToJsonElement(txt).obj()!!; val g = Nhl.game(o, list.first(), Nhl.events(o))
        assertTrue(g.live); assertEquals("2. Drittel", g.period); assertEquals("12:14", g.clock); assertEquals("Powerplay NSH", g.powerplay); assertEquals(2, g.periods.size)
    }

    @Test fun table() {
        val t = Nhl.table(file("nhl_standings"))
        assertEquals(32, t.size); assertEquals(8, t.count { it.division == "Central" })
        assertEquals("Nashville Predators", t.first { it.team.id == Nhl.TEAM }.team.name)
        assertEquals(6, Nhl.stats(file("nhl_rail")).size)
    }
}
