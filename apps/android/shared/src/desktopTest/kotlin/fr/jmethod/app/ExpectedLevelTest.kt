package fr.jmethod.app

import fr.jmethod.app.data.AppDocumentCodec
import fr.jmethod.app.data.DataMigrations
import fr.jmethod.app.domain.*
import fr.jmethod.app.model.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Écart D15 : `expected-level-vectors.json`, rejoué à l’identique par iOS. */
class ExpectedLevelTest {
    private val vectors by lazy { AppDocumentCodec.json.parseToJsonElement(javaClass.classLoader.getResource("domain/expected-level-vectors.json")!!.readText()).jsonObject }
    private val start by lazy { vectors.getValue("start").jsonPrimitive.content }
    private val settings by lazy {
        val row = vectors.getValue("settings").jsonObject
        AppSettings(sensitivity = row.getValue("sensitivity").jsonPrimitive.double, emergencyThreshold = row.getValue("emergencyThreshold").jsonPrimitive.int)
    }
    private fun rows(key: String) = vectors.getValue(key).jsonArray
    private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.intOrNull
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.contentOrNull
    private val course = Course("c1", "maths", "Sans chapitre", 1, "C1", "2026-11-22", createdAt = "2026-11-22", reference = "C1")
    private fun programme(adaptive: Boolean = true) = RevisionProgrammes.start(
        DataMigrations.emptyDocument().copy(courses = listOf(course), settings = settings.copy(adaptiveEnabled = adaptive)), listOf("c1"), start, "p")
    private fun submit(doc: AppDocument, id: String, score: Int?, date: String = start) = ScoreSubmission.submit(
        doc.courses, doc.revisions, doc.settings, id, score, Instant.parse("${LocalDate.parse(date).minusDays(1)}T19:00:00Z"), ZoneId.of("Europe/Paris"), doc.programmes)
    /** Séances d’avant [day] terminées, prêtes pour noter celle de ce J. */
    private fun at(day: Int, adaptive: Boolean = true) = programme(adaptive).let { doc -> doc.copy(revisions = doc.revisions.map {
        if (it.nominalOffsetDays!! < day) it.copy(status = RevisionStatus.COMPLETED, completedDate = it.scheduledDate) else it
    }) }
    private fun AppDocument.session(day: Int) = revisions.first { it.nominalOffsetDays == day && it.isEmergencySession != true }

    @Test fun levels() {
        rows("levels").map { it.jsonArray }.forEach { assertEquals("J${it[0]}", it[1].jsonPrimitive.intOrNull, ExpectedLevel.atDay(it[0].jsonPrimitive.int)) }
        val template = programme().session(0)
        rows("special").map { it.jsonObject }.forEach {
            assertEquals(it.text("name"), it.int("expected"), ExpectedLevel.of(template.copy(
                programmeId = it.text("programmeId"), nominalOffsetDays = it.int("day"), isEmergencySession = it.getValue("emergency").jsonPrimitive.boolean)))
        }
        rows("catchUpGaps").map { it.jsonArray }.forEach { assertEquals(it[1].jsonPrimitive.int, ExpectedLevel.catchUpGap(it[0].jsonPrimitive.int)) }
    }

    @Test fun previews() = rows("previews").map { it.jsonObject }.forEach {
        val preview = ScorePreview.of(it.int("score")!!, settings.sensitivity, settings.emergencyThreshold, ExpectedLevel.atDay(it.int("day")!!)!!)
        assertEquals("$it", it.text("tone"), preview.tone.wire)
        assertEquals("$it", it.text("band"), preview.scoreBand.wire)
        assertEquals("$it", it.getValue("confetti").jsonPrimitive.boolean, preview.confettiOnSubmit)
    }

    @Test fun submissions() = rows("submissions").map { it.jsonObject }.forEach {
        val doc = at(it.int("day")!!)
        val target = doc.session(it.int("day")!!)
        val outcome = submit(doc, target.id, it.int("score"), target.scheduledDate)
        assertEquals("$it", it.int("storedScore"), outcome.revisions.first { row -> row.id == target.id }.score)
        val next = outcome.revisions.filter { row -> row.status != RevisionStatus.COMPLETED }
        val emergency = next.firstOrNull { row -> row.isEmergencySession == true }
        assertEquals("$it", it.text("nextDate"), (emergency ?: next.firstOrNull())?.scheduledDate)
        val explanation = AdaptiveAlgorithm.applyAdaptiveReview(doc.revisions, target.id, it.int("score"), settings, target.scheduledDate, target.scheduledDate,
            Instant.parse("${target.scheduledDate}T19:00:00Z"), ZoneId.of("Europe/Paris")).explanation
        assertEquals("$it", it.text("action"), explanation.actionType.wire)
        assertEquals("$it", it.text("nextDate"), explanation.nextDate)
        assertEquals("$it", it.text("action") == "emergency", outcome.revisions.any { row -> row.isEmergencySession == true })
    }

    @Test fun firstSessionKeepsEveryDate() {
        val doc = programme()
        val outcome = submit(doc, doc.session(0).id, null)
        assertEquals(doc.revisions.drop(1).map { it.scheduledDate }, outcome.revisions.filter { it.status != RevisionStatus.COMPLETED }.map { it.scheduledDate })
        assertEquals("Première séance validée", outcome.toast!!.title)
        assertFalse(outcome.toast!!.message.contains("null"))
        val validated = outcome.revisions.first { it.status == RevisionStatus.COMPLETED }
        assertTrue(validated.ungraded)
        assertEquals("—", StatsModel.build(doc.courses, outcome.revisions, doc.subjects, LocalDate.parse(start)).overallAvgLabel)
    }

    /** J0 validé en retard : les dates restent, les séances passées sont dues. */
    @Test fun lateFirstSessionKeepsDates() {
        val doc = programme()
        val outcome = submit(doc, doc.session(0).id, null, "2026-11-30")
        assertEquals("2026-11-24", outcome.revisions.first { it.stepLabel == "J1" }.scheduledDate)
        assertEquals("Première séance validée. La prochaine révision est déjà au programme.", outcome.toast!!.message)
    }

    @Test fun gradeIsRequiredAfterFirstSession() {
        assertThrows(IllegalArgumentException::class.java) { submit(at(1), at(1).session(1).id, null) }
        assertThrows(IllegalArgumentException::class.java) { submit(at(1, false), at(1, false).session(1).id, null) }
    }

    @Test fun lastSessionGetsCatchUpJudgedAgainstFifty() {
        val doc = at(100)
        val target = doc.session(100)
        val outcome = submit(doc, target.id, 69, target.scheduledDate)
        val emergency = outcome.revisions.single { it.isEmergencySession == true }
        val after = submit(doc.copy(revisions = outcome.revisions), emergency.id, 50, emergency.scheduledDate)
        assertTrue(after.revisions.all { it.status == RevisionStatus.COMPLETED })
    }

    @Test fun fixedModeNeverMovesNorAddsSessions() {
        val doc = at(7, adaptive = false)
        val outcome = submit(doc, doc.session(7).id, 0, doc.session(7).scheduledDate)
        assertEquals(doc.revisions.map { it.id to it.scheduledDate }.toSet(), outcome.revisions.map { it.id to it.scheduledDate }.toSet())
    }

    @Test fun formerDefaultRhythmIsReplacedButCustomIsKept() {
        assertEquals(RevisionRhythm.DEFAULT, RevisionProgrammes.selectedRhythm(AppSettings(rhythm = RevisionRhythm.FORMER_DEFAULT)))
        val custom = RevisionRhythm.FORMER_DEFAULT.copy(revision = 2)
        assertEquals(custom, RevisionProgrammes.selectedRhythm(AppSettings(rhythm = custom)))
    }

    /** 75 partout : au-dessus de 50, mais sous le niveau attendu à J30 et J100. */
    @Test fun subjectsAreWeakRelativeToExpectedLevels() {
        fun stats(day: Int) = programme().let { doc ->
            StatsModel.build(doc.courses, doc.revisions.map { if (it.nominalOffsetDays == day) it.copy(status = RevisionStatus.COMPLETED, score = 75, completedDate = start) else it }, doc.subjects, LocalDate.parse(start))
        }
        assertTrue(stats(3).weakSubjects.isEmpty())
        assertEquals(listOf("maths"), stats(30).weakSubjects.map { it.subject.id })
        assertEquals("Sous l’équilibre", stats(100).balanceLabel)
    }
}
