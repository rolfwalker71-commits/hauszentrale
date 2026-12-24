package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParseTest {
    @Test fun hockeyLive() {
        val body = """{"v":1,"type":"gameday","mode":"live","demo":false,
          "team":{"id":"101152","abbr":"HCAP","name":"HC Ambrì-Piotta","logo":"https://x/api/logos/101152","color":"#1b2b4b"},
          "game":{"id":"g1","status":"live","isHome":true,"date":"2026-12-18","time":"19:45","startAt":null,"arena":"Gottardo Arena",
            "home":{"id":"101152","abbr":"HCAP","name":"HC Ambrì-Piotta","logo":null,"color":"#1b2b4b","score":3,"shots":27},
            "away":{"id":"101","abbr":"EVZ","name":"EV Zug","logo":null,"color":null,"score":2,"shots":24},
            "period":"3. Drittel","periodShort":"3.","clock":"12:14","periods":[[1,0],[1,1],[1,1]],"decision":null,"powerplay":null,
            "lastEvent":{"type":"goal","team":"HCAP","player":"Michael Joly","time":"12:14","period":"3.","score":"3:2","tags":[],"ageSec":42}},
          "games":[{"id":"g2","date":"2026-12-20","time":"19:45","isHome":false,"opp":{"id":"102","abbr":"HCL","name":"HC Lugano","logo":null,"color":null},"score":null,"result":null,"status":"scheduled"}],
          "standings":[{"rank":1,"id":"101152","abbr":"HCAP","logo":null,"gp":30,"pts":60,"gd":21,"fav":true,"breakAfter":false}],
          "rank":1,"points":60,"gamesPlayed":30,"form":["W","L","OTW"],"updatedAt":"x","generatedAt":"x","refresh":60}"""
        val st = Hockey.parse(body)
        assertEquals("live", st.mode)
        assertEquals("3:2", st.game?.score)
        assertTrue(st.hot && st.game!!.live)
        assertEquals("EVZ", st.opponent?.abbr)
        assertEquals(0xFF1B2B4B, st.team?.color)
        assertEquals(listOf(1 to 0, 1 to 1, 1 to 1), st.game!!.periods)
        assertEquals("Michael Joly", st.game!!.lastEvent?.player)
        assertEquals(1, st.games.size); assertEquals(1, st.standings.size); assertEquals(3, st.form.size)
    }

    @Test fun hockeyNoGame() {
        val st = Hockey.parse("""{"v":1,"type":"gameday","mode":"next","team":{"id":"1","abbr":"A","name":"A","logo":null,"color":null},"game":null,"games":[],"standings":[],"rank":null,"points":null,"gamesPlayed":null,"form":[]}""")
        assertNull(st.game); assertTrue(!st.hot)
    }

    @Test fun poschte() {
        val body = """{"me":{"id":"u","name":"Rolf","avatar":""},"groups":[],
          "lists":[{"id":"l1","name":"Coop","groupId":"g","private":false},{"id":"l2","name":"Privat","groupId":null,"private":true}],
          "items":[
            {"id":"i1","listId":"l1","name":"Milch","category":"Milch","catalogKey":"milch","quantity":"2 l","note":"","urgent":false,"offer":false,"optional":false,"price":null,"addedAt":"x","boughtAt":null},
            {"id":"i2","listId":"l1","name":"Brot","category":"Brot","catalogKey":"brot","quantity":"","note":"","urgent":true,"offer":false,"optional":false,"addedAt":"x","boughtAt":null},
            {"id":"i3","listId":"l1","name":"Eier","category":"Milch","catalogKey":"eier","quantity":"","note":"","urgent":false,"offer":false,"optional":false,"addedAt":"x","boughtBy":"u","boughtAt":"2026-12-17T10:00:00Z"}
          ],"shopping":[],"plans":[],"serverTime":"x"}"""
        val st = Poschte.parse(body)
        assertEquals("Rolf", st.me)
        assertEquals(2, st.open); assertEquals(1, st.urgent)
        assertEquals("Brot", st.lists[0].items.first().name)   // urgent first
        assertEquals("2 l", st.lists[0].items[1].quantity)
        assertNull(st.lists[0].items.first().quantity)
        assertEquals(0, st.lists[1].items.size)
        assertEquals(listOf("Eier"), st.bought.map { it.name })
        assertEquals("Rolf", st.bought[0].by)
        assertNotNull(st.openItem("l1", "milch")); assertNull(st.openItem("l2", "Milch")); assertNull(st.openItem("l1", "Eier"))
    }

    @Test fun poschteCatalog() {
        val d = ShopCatalog.parse("""// Kopf
export const pictures = {"Rüebli":"ruebli"};
export const groups = [["Gemüse",["Rüebli","Pak Choi"]],["Brot",["Ruchbrot","Brot"]]];
export const aisles = [{"category":"Gemüse","label":"Grünes","image":"x"}];
export const basics = ["Brot","Gibt es nicht"];
""")
        assertEquals(listOf("ruebli", "pak_choi", "ruchbrot", "brot"), d.entries.map { it.key })
        assertEquals("Grünes", d.aisles[0].label)
        assertEquals("Rüebli", d.search("ruebli").first().name)
        assertEquals(listOf("Brot", "Ruchbrot"), d.search("brot").map { it.name })   // beginnings first
        fun b(n: String) = ShopBought(n, "l", n, "x", "", null, null, 0)
        assertEquals(listOf("Eier", "Milch", "Brot"), ShopCatalog.often(listOf(b("Milch"), b("Eier"), b("eier")), "l", d).map { it.name })
    }

    @Test fun flightTrack() {
        val o = json.parseToJsonElement("""{"aircraft":null,"trail":[[47.1,8.5,1200,1000],[47.0,8.6,null,2000],[46.9,8.7,2400.5,3000],[46.8,8.8]]}""").obj()!!
        val t = Flights.trackOf(o)
        assertEquals(4, t.trail.size)   // a point without height still belongs to the trail
        assertEquals(listOf(1000L to 1200.0, 3000L to 2400.5), t.heights)
    }
}
