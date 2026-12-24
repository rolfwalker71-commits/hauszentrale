package ch.rolfwalker.hauszentrale

import ch.rolfwalker.hauszentrale.home.DocFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocFactsTest {
    private fun f(t: String) = DocFacts.from(t).associate { it.label to it.value }

    @Test fun swissBill() {
        val r = f("Muster Energie AG\nRechnungsnummer: 2026-004711\nKunden-Nr. 88123\nZwischentotal CHF 1'150.00\nMwSt 8.1% 93.15\nTotal inkl. MwSt CHF 1'243.15\nZahlbar bis 31.01.2027\nIBAN CH93 0076 2011 6238 5295 7")
        assertEquals("CHF 1'243.15", r["Betrag"]); assertEquals("31.01.2027", r["Zahlbar bis"])
        assertEquals("2026-004711", r["Rechnungs-Nr."]); assertEquals("88123", r["Kunden-Nr."])
        assertEquals("CH93 0076 2011 6238 5295 7", r["IBAN"])
    }

    @Test fun variants() {
        assertEquals("CHF 85.00", f("Rechnungsbetrag Fr. 85.–")["Betrag"])
        assertEquals("EUR 1'234.50", f("Gesamtbetrag 1.234,50 €")["Betrag"])
        assertEquals("05.03.2027", f("fällig am 5. März 2027")["Zahlbar bis"])
        assertEquals("28.02.2027", f("Zahlungsfrist: 28.2.27")["Zahlbar bis"])
    }

    @Test fun nothingInvented() {
        assertEquals(emptyMap<String, String>(), f("Guten Tag\nWir treffen uns am 12.03.2027 um 14:00. Subtotal 12.00. Total 12 Personen, Rabatt total 10.00%"))
        assertNull(f("IBAN CH93 0076 2011 6238 5295 8")["IBAN"])
        assertNull(f("zahlbar bis 45.13.2027")["Zahlbar bis"])
    }
}
