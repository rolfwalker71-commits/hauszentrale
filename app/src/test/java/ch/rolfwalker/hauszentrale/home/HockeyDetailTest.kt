package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HockeyDetailTest {
    private val body = """
    {"game":{"id":"20271105000019","date":"2026-09-19","time":"19:45","status":"finished","decision":"regulation","homeScore":4,"awayScore":1,
      "homeTeamId":"101151","awayTeamId":"101152",
      "home":{"id":"101151","name":"Lausanne HC","abbreviation":"LHC","logo":"https://x.ch/api/logos/101151","color":"#003399"},
      "away":{"id":"101152","name":"HC Ambrì-Piotta","abbreviation":"HCAP","logo":null,"color":null}},
     "events":[
      {"id":"e1","gameId":"g","type":"penalty","period":1,"time":"05:10","teamId":"101152","player":"Muster","assists":[],"tags":["2 Min"],"homeScore":null,"awayScore":null,"detail":"Haken","penaltyMinutes":2,"scored":null,"ordinal":1},
      {"id":"e2","gameId":"g","type":"goal","period":3,"time":"45:04","teamId":"101151","player":"Joly","assists":["Schnarr","Järventie"],"tags":["PP1"],"homeScore":3,"awayScore":1,"detail":null,"penaltyMinutes":null,"scored":null,"ordinal":2}],
     "teamStats":{"stats":[{"key":"SOG Total","home":"36","away":"23"},{"key":"PPG","home":"2","away":"1"},{"key":"PP OP","home":"6","away":"2"},{"key":"PIM Total","home":"6","away":"12"}]},
     "playerStats":{"home":{"skaters":[],"goalies":[{"name":"Kevin Pasche","shotsAgainst":23,"saves":22,"savePct":95.65}]},
                    "away":{"skaters":[],"goalies":[{"name":"Gilles Senn","shotsAgainst":35,"saves":32,"savePct":91.43},{"name":"Ersatz","shotsAgainst":0,"saves":0,"savePct":null}]}}}
    """

    @Test fun game() {
        val d = HockeyDetail.parseGame(json.parseToJsonElement(body).obj()!!)
        val g = d.game!!
        assertEquals("4:1", g.score)
        assertEquals("HCAP", g.away.abbr)
        assertNull(g.away.logo)
        assertEquals(2, d.events.size)
        assertEquals(listOf("Schnarr", "Järventie"), d.events[1].assists)
        assertEquals(2, d.events[0].pim)
        assertEquals(listOf("Schüsse aufs Tor", "Powerplay-Tore", "Strafminuten"), d.stats.map { it.label })
        assertEquals("2/6", d.stats[1].home)
        assertEquals(36.0, d.stats[0].homeVal!!, 0.0)
        assertEquals(1, d.goaliesAway.size)   // the goalie without shots is left out
        assertEquals(91.43, d.goaliesAway[0].pct!!, 0.001)
    }
}
