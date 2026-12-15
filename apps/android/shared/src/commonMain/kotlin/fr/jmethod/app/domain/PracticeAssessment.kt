package fr.jmethod.app.domain

import java.text.Normalizer
import kotlin.random.Random

internal data class PracticeQuestion(val prompt: String, val answer: String)

internal object PracticeAssessment {
    private val definition = Regex("""^([\p{L}][\p{L}\p{M}’' -]{2,45})\s*[:=]\s*(.{12,220})$""")
    private val fact = Regex("""^([\p{L}][\p{L}\p{M}’' -]{2,45})\s+((?:est|sont|désigne|désignent|correspond à|permet de)\s+.{12,200})$""", RegexOption.IGNORE_CASE)
    private val datedEvent = Regex("""^(\d{4}(?:\s*(?:–|-)\s*\d{4})?|\d{1,2}\s+\p{L}+\s+\d{4})\s*[:–-]\s*(.{12,180})$""")

    fun generate(subject: String, chapter: String, hint: String, sources: List<String>, random: Random): List<PracticeQuestion> {
        val theme = normalize("$chapter $hint")
        val exercises = if ("math" !in normalize(subject)) emptyList() else when {
            "fraction" in theme -> fractions(random)
            "pourcent" in theme || "proportion" in theme -> percentages(random)
            "equation" in theme -> equations(random)
            else -> emptyList()
        }
        val candidates = sources.asSequence().flatMap { it.lineSequence() }
            .map { it.trim().trimStart('•', '-', ' ').take(260) }
            .mapNotNull { definition.matchEntire(it) ?: fact.matchEntire(it) ?: datedEvent.matchEntire(it) }
            .map { match -> match.groupValues[1].trim() to match.groupValues[2].trim() }
            .filter { (term, value) -> normalize(term) !in normalize(value) && term.count { it == ' ' } < 7 }
            .distinctBy { normalize(it.first) }
            .take(100).toList()
        val clue = normalize(hint)
        val sourced = candidates.shuffled(random)
            .sortedByDescending { (term) -> clue.isNotBlank() && normalize(term) in clue }
            .take((5 - exercises.size).coerceAtLeast(0))
            .map { (term, value) ->
                val prompt = if (term.first().isDigit()) {
                    "À quelle date correspond cet événement ?\n« $value »"
                } else {
                    "Quelle notion correspond à cet extrait du cours ?\n« $value »"
                }
                PracticeQuestion(prompt, term)
            }
        return exercises + sourced
    }

    private fun fractions(random: Random): List<PracticeQuestion> {
        val a = random.nextInt(2, 8)
        val b = random.nextInt(2, 11)
        val factor = random.nextInt(2, 6)
        val relation = when { 3 * a < 2 * b -> "<"; 3 * a > 2 * b -> ">"; else -> "=" }
        return listOf(
            PracticeQuestion("Calcule $a/8 + $b/12. Détaille les étapes.", "Même dénominateur : ${3 * a}/24 + ${2 * b}/24 = ${3 * a + 2 * b}/24."),
            PracticeQuestion("Compare $a/8 et $b/12. Justifie ta réponse.", "$a/8 $relation $b/12, car ${3 * a}/24 $relation ${2 * b}/24."),
            PracticeQuestion("Simplifie ${a * factor}/${(a + 1) * factor} au maximum.", "Divise le numérateur et le dénominateur par $factor. On obtient $a/${a + 1}."),
        )
    }

    private fun percentages(random: Random): List<PracticeQuestion> {
        val amount = random.nextInt(2, 10) * 20
        val rate = listOf(10, 15, 20, 25, 30, 40).random(random)
        val part = amount * rate / 100
        return listOf(
            PracticeQuestion("Calcule $rate % de $amount.", "$amount × $rate ÷ 100 = $part."),
            PracticeQuestion("Un article à $amount € est soldé à −$rate %. Quel est son nouveau prix ?", "$amount − $part = ${amount - part} €."),
            PracticeQuestion("Dans un groupe de $amount personnes, $part ont répondu oui. Quel pourcentage cela représente-t-il ?", "$part ÷ $amount × 100 = $rate %."),
        )
    }

    private fun equations(random: Random): List<PracticeQuestion> =
        List(3) { index ->
            val coefficient = index + 2
            val offset = random.nextInt(1, 15)
            val root = random.nextInt(-8, 10)
            val result = coefficient * root + offset
            PracticeQuestion("Résous ${coefficient}x + $offset = $result.", "${coefficient}x = $result − $offset = ${result - offset}. Donc x = $root.")
        }

    private fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "")
}
