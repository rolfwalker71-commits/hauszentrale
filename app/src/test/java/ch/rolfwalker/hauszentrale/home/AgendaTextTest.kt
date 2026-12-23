package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Test

class AgendaTextTest {
    @Test fun unescapes() {
        assertEquals("Bahnhofstrasse 1, 6460 Altdorf", Agenda.text("Bahnhofstrasse 1\\, 6460 Altdorf"))
        assertEquals("Bahnhofstrasse 1, 6460 Altdorf", Agenda.text("Bahnhofstrasse 1\\\\, 6460 Altdorf"))
        assertEquals("Gasthaus Krone, Altdorf", Agenda.text("Gasthaus Krone\\nAltdorf"))
        assertEquals("A; B", Agenda.text("A\\; B"))
        assertEquals("C:\\Temp", Agenda.text("C:\\\\Temp"))
    }
}
