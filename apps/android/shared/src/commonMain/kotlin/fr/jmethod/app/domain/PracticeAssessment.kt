package fr.jmethod.app.domain

import java.text.Normalizer
import kotlin.random.Random

internal data class PracticeQuestion(val prompt: String, val answer: String, val points: Int = 4, val title: String = "Question de cours")

internal object PracticeAssessment {
    private val definition = Regex("""^([\p{L}][\p{L}\p{M}’' -]{2,45})\s*[:=]\s*(.{12,220})$""")
    private val fact = Regex("""^([\p{L}][\p{L}\p{M}’' -]{2,45})\s+((?:est|sont|désigne|désignent|correspond à|permet de)\s+.{12,200})$""", RegexOption.IGNORE_CASE)
    private val datedEvent = Regex("""^(\d{4}(?:\s*(?:–|-)\s*\d{4})?|\d{1,2}\s+\p{L}+\s+\d{4})\s*[:–-]\s*(.{12,180})$""")

    fun availableTopics(subject: String): List<String> = when {
        "math" in normalize(subject) -> listOf("Fractions", "Pourcentages", "Équations", "Pythagore")
        "francais" in normalize(subject) -> listOf("Homophones grammaticaux")
        else -> emptyList()
    }

    fun matchingTopic(subject: String, context: String): String? {
        val text = normalize(context)
        return availableTopics(subject).firstOrNull { name ->
            when (name) {
                "Fractions" -> "fraction" in text
                "Pourcentages" -> "pourcent" in text || "proportion" in text
                "Équations" -> "equation" in text
                "Pythagore" -> "pythagor" in text || "hypotenuse" in text
                else -> "homophone" in text
            }
        }
    }

    fun generate(subject: String, chapter: String, hint: String, sources: List<String>, random: Random): List<PracticeQuestion> {
        val exercises = when (matchingTopic(subject, chapter) ?: matchingTopic(subject, hint)) {
            "Fractions" -> fractions(random)
            "Pourcentages" -> percentages(random)
            "Équations" -> equations(random)
            "Pythagore" -> pythagoras(random)
            "Homophones grammaticaux" -> homophones(random)
            else -> emptyList()
        }
        if (exercises.isNotEmpty()) return exercises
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
            .take(5)
            .map { (term, value) ->
                val prompt = if (term.first().isDigit()) {
                    "À quelle date correspond cet événement ?\n« $value »"
                } else {
                    "Quelle notion correspond à cet extrait du cours ?\n« $value »"
                }
                PracticeQuestion(prompt, term)
            }
        return sourced
    }

    private fun fractions(random: Random): List<PracticeQuestion> {
        val a = random.nextInt(2, 8)
        val b = random.nextInt(2, 11)
        val factor = random.nextInt(2, 6)
        val relation = when { 3 * a < 2 * b -> "<"; 3 * a > 2 * b -> ">"; else -> "=" }
        val parts = listOf(2, 3, 5).random(random)
        val batch = random.nextInt(3, 9) * 2 * parts
        return listOf(
            PracticeQuestion(
                "a) Simplifie ${a * factor}/${(a + 1) * factor}. (2 pts)\nb) Compare $a/8 et $b/12. Justifie. (3 pts)",
                "a) Divise les deux termes par $factor : $a/${a + 1}.\nb) $a/8 $relation $b/12 car ${3 * a}/24 $relation ${2 * b}/24.",
                5, "Simplifier et comparer",
            ),
            PracticeQuestion(
                "a) Écris $a/8 et $b/12 avec le plus petit dénominateur commun. (3 pts)\nb) Calcule leur somme. (4 pts)",
                "a) Le plus petit dénominateur commun est 24 : ${3 * a}/24 et ${2 * b}/24.\nb) Leur somme vaut ${3 * a + 2 * b}/24.",
                7, "Calculer avec des fractions",
            ),
            PracticeQuestion(
                "Un club dispose de $batch billets. Il en distribue 1/$parts le matin, puis la moitié des billets restants l’après-midi.\na) Combien de billets restent après le matin ? (3 pts)\nb) Combien de billets restent à la fin de la journée ? Justifie. (5 pts)",
                "a) $batch ÷ $parts = ${batch / parts} billets distribués, donc ${batch - batch / parts} restent.\nb) La moitié de ${batch - batch / parts} vaut ${(batch - batch / parts) / 2} billets.",
                8, "Résoudre un problème",
            ),
        )
    }

    private fun percentages(random: Random): List<PracticeQuestion> {
        val amount = random.nextInt(2, 10) * 20
        val rate = listOf(10, 15, 20, 25, 30, 40).random(random)
        val part = amount * rate / 100
        return listOf(
            PracticeQuestion("Calcule $rate % de $amount. Écris ton calcul et explique ce que signifie « $rate % ».", "$rate % signifie $rate pour 100. $amount × $rate ÷ 100 = $part.", 5, "Calculer une proportion"),
            PracticeQuestion("Un article à $amount € est soldé à −$rate %.\na) Calcule la réduction. (3 pts)\nb) Donne le prix soldé. (4 pts)", "a) La réduction est de $part €.\nb) $amount − $part = ${amount - part} €.", 7, "Calculer une remise"),
            PracticeQuestion("Dans un groupe de $amount personnes, $part ont répondu oui.\na) Calcule le pourcentage de oui. (4 pts)\nb) Calcule le pourcentage de non et explique le lien entre les deux résultats. (4 pts)", "a) $part ÷ $amount × 100 = $rate %.\nb) 100 − $rate = ${100 - rate} %, car les deux réponses couvrent tout le groupe.", 8, "Interpréter un résultat"),
        )
    }

    private fun equations(random: Random): List<PracticeQuestion> =
        List(3) { index ->
            val coefficient = index + 2
            val offset = random.nextInt(1, 15)
            val root = random.nextInt(-8, 10)
            val result = coefficient * root + offset
            if (index < 2) PracticeQuestion(
                "Résous ${coefficient}x + $offset = $result. Justifie tes transformations.",
                "${coefficient}x = $result − $offset = ${result - offset}. Donc x = $root.",
                5 + 2 * index, "Résoudre une équation",
            ) else {
                val count = random.nextInt(3, 12)
                val total = coefficient * count + offset
                PracticeQuestion(
                    "Un club paie $offset € de réservation et $coefficient € par élève. La facture est de $total €.\na) Pose une équation. (3 pts)\nb) Trouve le nombre d’élèves puis vérifie ton résultat. (5 pts)",
                    "a) ${coefficient}x + $offset = $total.\nb) x = ($total − $offset) ÷ $coefficient = $count. Vérification : $coefficient × $count + $offset = $total.",
                    8, "Mettre un problème en équation",
                )
            }
        }

    private fun pythagoras(random: Random): List<PracticeQuestion> {
        val k = random.nextInt(1, 5)
        val a = 3 * k
        val b = 4 * k
        val c = 5 * k
        return listOf(
            PracticeQuestion("Un triangle ABC est rectangle en A. Nomme l’hypoténuse et écris l’égalité de Pythagore.",
                "L’hypoténuse est BC. BC² = AB² + AC².", 5, "Connaître le théorème"),
            PracticeQuestion("AB = $a cm et AC = $b cm. Calcule BC et rédige ta justification.",
                "BC² = $a² + $b² = ${c * c}. Donc BC = $c cm.", 7, "Calculer une longueur"),
            PracticeQuestion("Un autre triangle a pour côtés $a cm, $b cm et ${c + 1} cm. Est-il rectangle ? Justifie.",
                "Le carré du plus grand côté vaut ${(c + 1) * (c + 1)}. La somme des deux autres carrés vaut ${c * c}. Ces nombres diffèrent : ce triangle n’est pas rectangle.", 8, "Vérifier si un triangle est rectangle"),
        )
    }

    private fun homophones(random: Random): List<PracticeQuestion> {
        val name = listOf("Lou", "Sacha", "Camille").random(random)
        return listOf(
            PracticeQuestion("Complète avec a ou à, puis justifie chaque choix.\n« $name … rendez-vous … la bibliothèque. »",
                "« $name a rendez-vous à la bibliothèque. » On peut remplacer « a » par « avait ». « À » introduit le lieu.", 5, "Distinguer a et à"),
            PracticeQuestion("Complète avec et, est, son ou sont.\n« $name … en classe avec … cahier … ses livres, qui … prêts. »",
                "« $name est en classe avec son cahier et ses livres, qui sont prêts. »", 7, "Choisir l’homophone dans une phrase"),
            PracticeQuestion("Corrige les erreurs et explique deux corrections.\n« $name et arrivé a l’heure. Ces amis son déjà là. »",
                "« $name est arrivé à l’heure. Ses amis sont déjà là. » « Est » et « sont » sont des formes du verbe être. « À » introduit l’expression de temps. « Ses » marque la possession.", 8, "Corriger un texte"),
        )
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "")
}
