package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BirthdaysTest {
    private val multistatus = """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">
 <d:response><d:href>/rpc/addressbooks/a%40b.ch/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
 <d:response><d:href>/rpc/addressbooks/a%40b.ch/abc123/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><card:addressbook/></d:resourcetype></d:prop></d:propstat></d:response>
</d:multistatus>"""

    @Test fun findsAddressBook() {
        val books = Birthdays.responses(multistatus).filter { Birthdays.isBook(it) }.map { Birthdays.hrefs(it).first() }
        assertEquals(listOf("/rpc/addressbooks/a%40b.ch/abc123/"), books)
        assertEquals("/rpc/principals/a@b.ch/", Birthdays.hrefs(Birthdays.tagText("<d:prop><d:current-user-principal><d:href>/rpc/principals/a@b.ch/</d:href></d:current-user-principal></d:prop>", "current-user-principal")!!).first())
    }

    @Test fun readsCards() {
        val xml = """<d:multistatus xmlns:d="DAV:" xmlns:C="urn:ietf:params:xml:ns:carddav"><d:response><d:href>/x/1.vcf</d:href><d:propstat><d:prop>
<C:address-data>BEGIN:VCARD&#13;
VERSION:3.0&#13;
FN:Anna M&amp;uuml;ller&#13;
N:Müller;Anna;;;&#13;
BDAY:1986-03-15&#13;
END:VCARD&#13;
</C:address-data></d:prop></d:propstat></d:response></d:multistatus>"""
        val cards = Birthdays.addressData(xml)
        assertEquals(1, cards.size)
        val b = Birthdays.parseVCard(cards[0])!!
        assertEquals(3, b.month); assertEquals(15, b.day); assertEquals(1986, b.year)
    }

    @Test fun dateFormats() {
        fun p(line: String) = Birthdays.parseVCard("BEGIN:VCARD\nFN:Hans Muster\n$line\nEND:VCARD")
        assertEquals(1970, p("BDAY:19700101")!!.year)
        assertNull(p("BDAY:--0704")!!.year)
        assertEquals(7, p("BDAY:--07-04")!!.month)
        assertNull(p("BDAY;X-APPLE-OMIT-YEAR=1604:1604-12-24")!!.year)
        assertEquals(24, p("item1.BDAY;VALUE=date:1950-12-24T00:00:00Z")!!.day)
        assertNull(p("NOTE:keiner"))
        // name from N when FN is missing
        assertEquals("Anna Müller", Birthdays.parseVCard("BEGIN:VCARD\nN:Müller;Anna;;;\nBDAY:2000-02-29\nEND:VCARD")!!.name)
    }

    @Test fun nextAndAge() {
        val b = Birthday("X", 12, 20, 1980)
        val today = LocalDate.of(2026, 12, 18)
        assertEquals(2, b.daysUntil(today)); assertEquals(46, b.turns(today))
        val past = Birthday("Y", 1, 5, null)
        assertTrue(past.next(today).year == 2027)
        assertEquals(LocalDate.of(2027, 2, 28), Birthday("Z", 2, 29, 2000).next(today))
    }

    @Test fun skipsPhotosAndCdata() {
        val photo = "PHOTO;ENCODING=b;TYPE=JPEG:" + "A".repeat(300_000) + "&#13;\n " + "B".repeat(200_000) + "&#13;\n"
        val xml = "<d:multistatus xmlns:d=\"DAV:\"><d:response><d:propstat><d:prop><card:address-data>BEGIN:VCARD&#13;\nVERSION:3.0&#13;\n" + photo +
            "FN:Hans &amp; Heidi&#13;\nBDAY:1970-01-02&#13;\nEND:VCARD&#13;\n</card:address-data></d:prop></d:propstat></d:response>" +
            "<d:response><d:propstat><d:prop><card:address-data><![CDATA[BEGIN:VCARD\nFN:Lea <Probe>\nBDAY:--0704\nEND:VCARD\n]]></card:address-data></d:prop></d:propstat></d:response></d:multistatus>"
        val cards = Birthdays.addressData(xml)
        assertEquals(2, cards.size)
        assertTrue(cards[0].length < 200)
        assertEquals("Hans & Heidi", Birthdays.parseVCard(cards[0])!!.name)
        assertEquals("Lea <Probe>", Birthdays.parseVCard(cards[1])!!.name)
        assertEquals(7, Birthdays.parseVCard(cards[1])!!.month)
    }
}
