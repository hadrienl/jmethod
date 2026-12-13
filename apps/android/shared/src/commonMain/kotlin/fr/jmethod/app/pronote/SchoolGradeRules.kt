package fr.jmethod.app.pronote

import fr.jmethod.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Contrat de lecture `DernieresNotes`, onglet 198 (protocole mobile Pronote). */
object SchoolGradeRules {
    private fun unbox(value: Any?): Any? = if (value is JSONObject && value.has("V")) value.opt("V") else value
    fun list(value: Any?): List<JSONObject> = (unbox(value) as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
    fun number(value: Any?): Double? = unbox(value)?.toString()?.replace(',', '.')?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    private fun label(value: Any?): String = (unbox(value) as? JSONObject)?.optString("L").orEmpty()
    fun period(general: JSONObject, resource: JSONObject, today: String): JSONObject? {
        val periods = list(general.opt("ListePeriodes"))
        val preferred = list(resource.opt("listeOngletsPourPeriodes")).firstOrNull { it.optInt("G") == 198 }
            ?.let { unbox(it.opt("periodeParDefaut")) as? JSONObject }?.optString("N")
        return periods.firstOrNull { it.optString("N") == preferred }
            ?: periods.firstOrNull { p -> date(p.opt("dateDebut"))?.let { it <= today } == true && date(p.opt("dateFin"))?.let { it >= today } == true }
            ?: periods.filter { date(it.opt("dateDebut"))?.let { d -> d <= today } == true }.maxByOrNull { date(it.opt("dateDebut"))!! }
    }
    private fun date(value: Any?): String? = runCatching { PronotePolicy.date(value!!).take(10) }.getOrNull()?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
    fun parse(data: JSONObject, period: JSONObject, readAt: String): SchoolGrades {
        if (!data.has("listeDevoirs") && !data.has("listeServices") && !data.has("moyGenerale")) throw PronoteException("grades-unavailable", "Les notes ne sont pas disponibles pour ce compte.")
        for (key in listOf("listeDevoirs", "listeServices")) if (data.has(key) && unbox(data.opt(key)) !is JSONArray) {
            throw PronoteException("grades-unavailable", "La réponse des notes est incomplète.")
        }
        val marks = list(data.opt("listeDevoirs")).mapNotNull { row ->
            val id = row.optString("N").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val subject = label(row.opt("service")).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val value = number(row.opt("note")); val out = number(row.opt("bareme"))?.takeIf { it > 0 }
            SchoolMark(id, subject, date(row.opt("date")).orEmpty(), value?.takeIf { out != null }, out,
                number(row.opt("coefficient")), row.optString("commentaire"), row.optBoolean("estBonus"), row.optBoolean("estFacultatif"))
        }.distinctBy { it.id }
        val subjects = list(data.opt("listeServices")).mapNotNull { row ->
            val name = row.optString("L").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val denominator = number(row.opt("baremeMoyEleve"))?.takeIf { it > 0 }
            val value = number(row.opt("moyEleve"))?.takeIf { denominator != null }
            SchoolSubjectAverage(row.optString("N"), name, value?.let { it * 20 / denominator!! })
        }
        return SchoolGrades(periodId = period.optString("N"), period = period.optString("L"), readAt = readAt,
            average = number(data.opt("moyGenerale"))?.let { value -> number(data.opt("baremeMoyGenerale"))?.takeIf { it > 0 && it != 20.0 }?.let { value * 20 / it } ?: value }, marks = marks, subjects = subjects)
    }
}
