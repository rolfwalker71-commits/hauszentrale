package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Test

class CivilAlertTest {
    private fun alert(id: String, canton: String, nation: Boolean = false, test: Boolean = false) = """
        {"identifier":"$id","title":{"title":"Titel $id"},"description":{"description":"Text<br/>Zeile 2"},"nationWide":$nation,
         "instructions":[{"text":"Tun Sie dies."}],"publisherName":"Kanton","event":"Ereignis","allClear":false,"severity":"minor",
         "testAlert":$test,"technicalTestAlert":false,"sent":"Fr., 22.05.2026, 16:07",
         "areas":[{"description":{"description":"Gebiet"},"regions":[{"region":"$canton"}]}]}"""

    @Test fun keepsUriAndNationwideOnly() {
        val body = """{"alerts":[${alert("A", "VS")},${alert("B", "UR")},${alert("C", "BE", nation = true)},${alert("TEST-1", "UR")},${alert("D", "UR", test = true)}]}"""
        val list = Travel.parseCivil(body, setOf("UR"))
        assertEquals(listOf("B", "C"), list.map { it.id })
        assertEquals("Text\nZeile 2", list[0].text)
        assertEquals(listOf("Tun Sie dies."), list[0].instructions)
    }
}
