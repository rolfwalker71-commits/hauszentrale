package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AgendaTest {
    @Test fun findsCalendars() {
        val xml = """<d:multistatus xmlns:d="DAV:" xmlns:cal="urn:ietf:params:xml:ns:caldav">
<d:response><d:href>/rpc/calendars/u/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
<d:response><d:href>/rpc/calendars/u/abc/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:displayname>Arbeitsplan Valentyna</d:displayname>
<cal:supported-calendar-component-set><cal:comp name="VEVENT"/></cal:supported-calendar-component-set></d:prop></d:propstat></d:response>
<d:response><d:href>/rpc/calendars/u/tasks/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><cal:calendar/></d:resourcetype>
<cal:supported-calendar-component-set><cal:comp name="VTODO"/></cal:supported-calendar-component-set></d:prop></d:propstat></d:response></d:multistatus>"""
        val rs = Birthdays.responses(xml)
        assertEquals(listOf(false, true, true), rs.map { Agenda.isCalendar(it) })
        assertEquals(listOf(true, true, false), rs.map { Agenda.supportsEvents(it) })
    }

    @Test fun readsSchichtklarWidget() {
        assertEquals("https://s.example.ch/api/widget/data?token=abcdefghijklmnopqrstuvwxyz", Agenda.schichtklarLink("const BASE = \"https://s.example.ch/\";\nconst TOKEN = \"abcdefghijklmnopqrstuvwxyz\";"))
    }

    @Test fun readsSchichtklarPicture() {
        val ics = "BEGIN:VEVENT\r\nSUMMARY:F2 · Frühdienst\r\nDTSTART:20261218T050000Z\r\nDTEND:20261218T130000Z\r\nURL:https://schichten.rolfwalker.ch/uploads/u1/abc\r\n def.png\r\nATTACH;FMTTYPE=image/png:https://schichten.rolfwalker.ch/uploads/u1/abcdef.png\r\nEND:VEVENT\r\n"
        val l = Agenda.parseIcs(ics, "c", null)
        assertEquals("https://schichten.rolfwalker.ch/uploads/u1/abcdef.png", l[0].image)
        assertEquals("F2", l[0].code)
        assertEquals("Frühdienst", l[0].title)
    }

    @Test fun parsesEvents() {
        val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nSUMMARY:Frühdienst\r\nDTSTART;TZID=Europe/Zurich:20261218T060000\r\nDTEND;TZID=Europe/Zurich:20261218T140000\r\nCOLOR:orange\r\nEND:VEVENT\r\n" +
            "BEGIN:VEVENT\r\nSUMMARY:Frei\r\nDTSTART;VALUE=DATE:20261219\r\nDTEND;VALUE=DATE:20261220\r\nEND:VEVENT\r\n" +
            "BEGIN:VEVENT\r\nSUMMARY:Abgesagt\r\nSTATUS:CANCELLED\r\nDTSTART:20261219T100000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val l = Agenda.parseIcs(ics, "c", null)
        assertEquals(2, l.size)
        assertEquals("Frühdienst", l[0].title)
        assertFalse(l[0].allDay)
        assertEquals(0xFFE8923A, l[0].color)
        assertTrue(l[1].allDay)
        assertTrue(l[1].covers(LocalDate.of(2026, 12, 19)))
        assertFalse(l[1].covers(LocalDate.of(2026, 12, 20)))
    }

    @Test fun guessesShifts() {
        assertEquals("🌅", Agenda.guess("Frühdienst", null).symbol)
        assertEquals("🌙", Agenda.guess("Nachtschicht", null).symbol)
        assertEquals("🏠", Agenda.guess("Frei", null).symbol)
        assertEquals("BD", Agenda.guess("Bereitschaft Dienst", null).symbol)
    }
}
