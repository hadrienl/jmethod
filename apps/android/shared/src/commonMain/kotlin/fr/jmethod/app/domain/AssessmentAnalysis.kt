package fr.jmethod.app.domain

import fr.jmethod.app.model.AssessmentAutomaticReview
import fr.jmethod.app.model.AssessmentFinding
import java.math.BigDecimal

internal object AssessmentAnalysis {
    private val heading = Regex("""(?i)^(?:exercice|ex\.|question)\s+(\d{1,3})\s*[:.)–-]?\s*(.*)$""")
    private val numbered = Regex("""^(\d{1,3})[.)]\s+(.+)$""")
    private val lettered = Regex("""(?i)^([a-h])[.)]\s+(.+)$""")
    private val explicit = Regex("""(?i)^(?:réponse|reponse|résultat|resultat|solution)\s*[:=]\s*(.+)$""")
    private val answerLabel = Regex("""(?i)^(?:réponse|reponse|résultat|resultat|solution)\s*[:=]\s*$""")
    private val expression = Regex("""(?i)([+-]?\d{1,12}(?:[.,]\d{1,12})?)(?:\s*[/⁄]\s*([+-]?\d{1,12}(?:[.,]\d{1,12})?))?\s*(%|km|cm|mm|mg|kg|ml|cl|min|[mglsh€])?\.?""")
    private val equation = Regex("""^.+?\s*=\s*(.+)$""")

    private data class Answer(val text: String, val page: Int)
    private data class Number(val numerator: BigDecimal, val denominator: BigDecimal, val dimension: String)
    private val units = mapOf(
        "km" to ("longueur" to "1000"), "m" to ("longueur" to "1"),
        "cm" to ("longueur" to "0.01"), "mm" to ("longueur" to "0.001"),
        "kg" to ("masse" to "1000"), "g" to ("masse" to "1"), "mg" to ("masse" to "0.001"),
        "l" to ("volume" to "1"), "cl" to ("volume" to "0.01"), "ml" to ("volume" to "0.001"),
        "h" to ("durée" to "3600"), "min" to ("durée" to "60"), "s" to ("durée" to "1"),
        "€" to ("prix" to "1"),
    )

    fun compare(copy: List<List<String>>, correction: List<List<String>>, partial: Boolean = false): AssessmentAutomaticReview {
        val student = answers(copy)
        val expected = answers(correction)
        val findings = mutableListOf<AssessmentFinding>()
        var compared = 0
        student.forEach { (id, response) ->
            val reference = expected[id] ?: return@forEach
            val got = number(response.text)
            val wanted = number(reference.text)
            val verified = got != null && wanted != null && got.dimension == wanted.dimension
            val differs = if (got != null && wanted != null && verified) {
                compared++
                (got.numerator * wanted.denominator).compareTo(wanted.numerator * got.denominator) != 0
            } else {
                normalize(response.text) != normalize(reference.text)
            }
            if (differs) findings += AssessmentFinding(
                id, response.text, reference.text, response.page, reference.page, verified,
            )
        }
        return AssessmentAutomaticReview(compared, copy.flatten().isEmpty() || correction.flatten().isEmpty(), findings, partial)
    }

    private fun answers(pages: List<List<String>>): Map<String, Answer> {
        val found = mutableMapOf<String, Answer>()
        val ambiguous = mutableSetOf<String>()
        var exercise: String? = null
        var item: String? = null
        var expectingAnswer = false
        fun save(id: String?, answer: String, page: Int) {
            if (id == null || answer.isBlank()) return
            val value = Answer(answer.trim().take(240), page)
            val previous = found.putIfAbsent(id, value)
            if (previous != null && normalize(previous.text) != normalize(value.text)) ambiguous += id
        }
        pages.forEachIndexed { index, lines ->
            for (raw in lines) {
                val line = raw.trim().replace('−', '-')
                val header = heading.matchEntire(line)
                if (header != null) {
                    expectingAnswer = false
                    exercise = if (line.startsWith("question", ignoreCase = true)) null else "Exercice ${header.groupValues[1]}"
                    item = exercise ?: "Question ${header.groupValues[1]}"
                    answerValue(header.groupValues[2])?.let { save(item, it, index + 1) }
                    continue
                }
                val numberedItem = numbered.matchEntire(line) ?: lettered.matchEntire(line)
                if (numberedItem != null) {
                    expectingAnswer = false
                    val label = numberedItem.groupValues[1].lowercase()
                    item = exercise?.let { "$it · $label" } ?: "Question $label"
                    val content = numberedItem.groupValues[2]
                    val answer = answerValue(content) ?: content.takeIf { it.length <= 160 && it.none { char -> char in "?:" } }
                    answer?.let { save(item, it, index + 1) }
                    continue
                }
                if (line.isEmpty()) continue
                if (answerLabel.matches(line)) {
                    expectingAnswer = true
                    continue
                }
                val value = answerValue(line) ?: line.takeIf { expectingAnswer }
                expectingAnswer = false
                value?.let { save(item, it, index + 1) }
            }
        }
        return found - ambiguous
    }

    private fun answerValue(line: String): String? =
        explicit.matchEntire(line)?.groupValues?.get(1)
            ?: line.takeIf { number(it) != null }
            ?: equation.matchEntire(line)?.groupValues?.get(1)?.takeIf { number(it) != null }

    private fun number(text: String): Number? {
        val match = expression.matchEntire(text.trim()) ?: return null
        val numerator = match.groupValues[1].replace(',', '.').toBigDecimalOrNull() ?: return null
        val fraction = match.groupValues[2]
        val unit = match.groupValues[3].lowercase()
        val percent = unit == "%"
        if (percent && fraction.isNotEmpty()) return null
        val denominator = when {
            percent -> BigDecimal(100)
            fraction.isEmpty() -> BigDecimal.ONE
            else -> fraction.replace(',', '.').toBigDecimalOrNull() ?: return null
        }
        val (dimension, factor) = units[unit] ?: ("" to "1")
        return if (denominator.signum() == 0) null else Number(numerator * BigDecimal(factor), denominator, dimension)
    }

    private fun normalize(text: String) = text.lowercase().trim().trimEnd('.', '!', '?').replace(Regex("""\s+"""), " ")
}
