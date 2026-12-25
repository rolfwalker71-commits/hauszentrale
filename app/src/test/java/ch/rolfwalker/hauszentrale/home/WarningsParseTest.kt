package ch.rolfwalker.hauszentrale.home

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WarningsParseTest {
    @Test fun onlyWeather() {
        val o = Json.parseToJsonElement("""{"warnings":[
          {"warnType":3,"warnLevel":2,"validFrom":1000,"htmlText":"Schnee"},
          {"warnType":8,"warnLevel":4,"validFrom":1000,"htmlText":"Lawinen"},
          {"warnType":9,"warnLevel":3,"validFrom":1000,"htmlText":"Erdbeben"},
          {"warnType":0,"warnLevel":3,"validFrom":1000,"htmlText":"Wind"}]}""").jsonObject
        assertEquals(listOf("Wind", "Schnee"), Travel.parseWarnings(o).map { it.name })
    }
}
