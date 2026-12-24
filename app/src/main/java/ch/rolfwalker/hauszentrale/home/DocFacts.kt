package ch.rolfwalker.hauszentrale.home

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Picks the facts one looks for on a letter or bill (amount, due date, numbers, IBAN) out of the recognised text.
 * Pure text matching on the device: only values with a clear label next to them are taken, everything else is left out.
 */
object DocFacts {
    data class Fact(val label: String, val value: String)

    private const val AMOUNT = """(\d{1,3}(?:['’`´ .,]\d{3})+(?:[.,]\d{2}|[.,][-–—]+)?|\d+[.,]\d{2}|\d+[.,][-–—]+)(?!\d|[.,]\d|\s?%)"""
    private const val CUR = """(CHF|EUR|USD|SFr\.?|Fr\.|€)"""
    private const val DATE = """(\d{1,2}\.\s?\d{1,2}\.\s?(?:\d{4}|\d{2})(?!\d)|\d{4}-\d{2}-\d{2}|\d{1,2}\.\s?(?:Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\s\d{4})"""

    private val months = listOf("januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")

    // most specific label first
    private val totals = listOf(
        """zu\s?zahlen(?:der\s+betrag)?|zahlbetrag|zahlungsbetrag|rechnungsbetrag|rechnungstotal|gesamtbetrag|endbetrag|total\s+(?:zu\s+(?:ihren|unseren)\s+gunsten|inkl\.?(?:\s+mwst\.?)?|rechnung|chf)|nettolohn|auszahlung""",
        """gesamtsumme|(?<!sub)(?<!zwischen)total|summe""",
        """betrag""",
    ).map { Regex("""\b(?:$it)\b[^\d\n]{0,40}?$CUR?\s{0,6}$AMOUNT(?:\s?$CUR)?""", RegexOption.IGNORE_CASE) }

    private val due = Regex("""\b(?:zahlbar\s+bis|zahlbar\s+per|zu\s+zahlen\s+bis|bezahlen\s+bis|fällig(?:keit)?(?:\s*(?:am|bis|per))?|fälligkeitsdatum|zahlungsfrist|zahlungstermin)\b[^\d\n]{0,25}$DATE""", RegexOption.IGNORE_CASE)
    private val validTo = Regex("""\b(?:gültig\s+bis|läuft\s+ab\s+am|kündbar\s+(?:bis|per)|ablaufdatum)\b[^\d\n]{0,20}$DATE""", RegexOption.IGNORE_CASE)
    private val iban = Regex("""\b((?:CH|LI)\d{2}(?:\s?[0-9A-Z]{4}){4}\s?[0-9A-Z]|DE\d{2}(?:\s?\d{4}){4}\s?\d{2}|AT\d{2}(?:\s?\d{4}){4})\b""")

    private val numbers = listOf(
        "Rechnungs-Nr." to """rechnungs?[\s-]*(?:nr\.?|nummer|no\.?)""",
        "Kunden-Nr." to """kunden[\s-]*(?:nr\.?|nummer|no\.?)""",
        "Policen-Nr." to """polic(?:e|en)[\s-]*(?:nr\.?|nummer|no\.?)""",
        "Vertrags-Nr." to """vertrags?[\s-]*(?:nr\.?|nummer|no\.?)""",
    ).map { (l, p) -> l to Regex("""\b$p\s*[:.]?\s*([A-Z]{0,4}[-/. ]?\d[\dA-Z./-]{2,24})""", RegexOption.IGNORE_CASE) }

    fun from(text: String): List<Fact> {
        val t = text.take(60_000).replace('\u00A0', ' ').replace('\u202F', ' ')
        val out = mutableListOf<Fact>()
        for (r in totals) {
            // the largest amount behind the best label: a bill repeats its total, partial sums are smaller
            val best = r.findAll(t).mapNotNull { m ->
                val cur = m.groupValues[1].ifBlank { m.groupValues[3] }
                amount(m.groupValues[2])?.let { it to currency(cur) }
            }.maxByOrNull { it.first } ?: continue
            out += Fact("Betrag", listOfNotNull(best.second ?: if (t.contains("CHF")) "CHF" else null, money(best.first)).joinToString(" "))
            break
        }
        due.find(t)?.let { m -> date(m.groupValues[1])?.let { out += Fact("Zahlbar bis", it) } }
        validTo.find(t)?.let { m -> date(m.groupValues[1])?.let { out += Fact("Gültig bis", it) } }
        for ((label, r) in numbers) r.find(t)?.let { out += Fact(label, it.groupValues[1].trim().trimEnd('.', '-', '/')) }
        iban.findAll(t).map { it.value.replace(" ", "") }.firstOrNull(::ibanOk)?.let { out += Fact("IBAN", it.chunked(4).joinToString(" ")) }
        return out
    }

    private fun currency(s: String): String? = when {
        s.isBlank() -> null
        s == "€" -> "EUR"
        s.startsWith("S", true) || s.startsWith("Fr", true) -> "CHF"
        else -> s.uppercase()
    }

    /** "1'234.50", "1.234,50", "1 234.50", "85.–" → number. */
    fun amount(s: String): BigDecimal? {
        val m = Regex("""^(.*?)(?:[.,](\d{2}|[-–—]+))?$""").find(s.trim()) ?: return null
        val whole = m.groupValues[1].filter(Char::isDigit).ifBlank { return null }
        val cents = m.groupValues[2].takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: "00"
        return "$whole.$cents".toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    }

    fun money(v: BigDecimal): String {
        val p = v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString().split('.')
        return p[0].reversed().chunked(3).joinToString("'").reversed() + "." + p[1]
    }

    private fun date(s: String): String? = runCatching {
        val d = if (s.contains('-')) LocalDate.parse(s) else {
            val p = s.lowercase().split('.', ' ').filter { it.isNotBlank() }
            val y = p[2].toInt().let { if (it < 100) 2000 + it else it }
            LocalDate.of(y, p[1].toIntOrNull() ?: (months.indexOf(p[1]) + 1), p[0].toInt())
        }
        "%02d.%02d.%d".format(d.dayOfMonth, d.monthValue, d.year)
    }.getOrNull()

    /** ISO 13616 check digits: a misread IBAN is not shown. */
    fun ibanOk(s: String): Boolean {
        val r = (s.drop(4) + s.take(4)).map { if (it.isDigit()) it.toString() else (it.uppercaseChar() - 'A' + 10).toString() }.joinToString("")
        return r.toBigIntegerOrNull()?.mod(97.toBigInteger()) == 1.toBigInteger()
    }
}
