package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServersTest {
    private val a = Server("aaaa", Server.PVE, "Keller «2»", "https://10.0.0.2:8006", "root@pam!hz", "AA:BB", false)
    private val b = Server("bbbb", Server.PBS, "PBS", "https://10.0.0.3:8007", "root@pam!hz")

    @Test fun listSurvivesSaving() {
        assertEquals(listOf(a, b), Servers.parse(Servers.format(listOf(a, b))))
        assertEquals(emptyList<Server>(), Servers.parse(""))
        assertEquals(emptyList<Server>(), Servers.parse("kaputt"))
        assertEquals(emptyList<Server>(), Servers.parse("""[{"id":"","kind":"pve"},{"id":"x","kind":"neu"},{"id":"../x","kind":"pve"}]"""))
    }

    @Test fun transferJoins() {
        // same id: taken over; own server stays; same address under another id: no duplicate, token goes to the own id
        val (l, ids) = Servers.merge(listOf(a, b), listOf(a.copy(name = "Neu"), b.copy(id = "cccc", name = "PBS neu"), b.copy(id = "dddd", url = "https://10.0.0.4:8007")))
        assertEquals(listOf("aaaa", "bbbb", "dddd"), l.map { it.id })
        assertEquals(listOf("Neu", "PBS neu", "PBS"), l.map { it.name })
        assertEquals(mapOf("aaaa" to "aaaa", "cccc" to "bbbb", "dddd" to "dddd"), ids)
        assertEquals(listOf(a), Servers.merge(listOf(a), emptyList()).first)
    }

    @Test fun addresses() {
        assertEquals("https://10.0.0.3:8007", Servers.normalizeUrl(" 10.0.0.3 ", Server.PBS))
        assertEquals("https://10.0.0.3:8006", Servers.normalizeUrl("http://10.0.0.3/", Server.PVE))
        assertEquals("https://pbs.lan:8007", Servers.normalizeUrl("pbs.lan", Server.PBS))
        assertEquals("https://pbs.example.ch", Servers.normalizeUrl("https://pbs.example.ch/", Server.PBS))
        assertEquals("https://10.0.0.2:8006", Servers.normalizeUrl("https://10.0.0.2:8006/#v1:0:18", Server.PVE))
        assertEquals("", Servers.normalizeUrl("  ", Server.PVE))
    }

    @Test fun guestKeysDoNotClash() {
        val g = PveGuest("qemu/100", 100, "qemu", "pve", "web", "running", 0.0, 0, 0, 0)
        assertEquals("pve/100", g.key)
        assertEquals("aaaa:pve/100", g.copy(server = "aaaa").key)
        assertTrue(g.uid != g.copy(server = "aaaa").uid)
    }

    @Test fun pbsAnswers() {
        val st = Pbs.parseStores(json.parseToJsonElement("""[{"store":"usb","mount-status":"notmounted"},{"store":"main","used":750,"total":1000,"avail":250,"estimated-full-date":2000}]"""), now = 1000)
        assertEquals(listOf("main", "usb"), st.map { it.name })
        assertEquals(75.0, st[0].percent, 0.01); assertEquals(2000L, st[0].fullAt); assertEquals(false, st[1].mounted)
        assertNull(Pbs.parseStores(json.parseToJsonElement("""[{"store":"m","estimated-full-date":0}]"""), now = 1000)[0].fullAt)
        val t = Pbs.parseTasks(json.parseToJsonElement("""[
            {"worker_type":"backup","worker_id":"main:vm/100","starttime":10,"endtime":20,"status":"connection error"},
            {"worker_type":"backup","worker_id":"main:vm/100","starttime":30,"endtime":40,"status":"OK"},
            {"worker_type":"garbage_collection","worker_id":"main","starttime":30,"endtime":40,"status":"chunk missing"},
            {"worker_type":"garbage_collection","worker_id":"main","starttime":50},
            {"worker_type":"verificationjob","worker_id":"main:v-1","starttime":30,"endtime":40,"status":"WARNINGS: 1"},
            {"worker_type":"termproxy","starttime":30,"endtime":40,"status":"exit 1"}]"""))
        assertEquals(listOf("garbage_collection"), PbsExtra(tasks = t).broken.map { it.type })
    }
}
