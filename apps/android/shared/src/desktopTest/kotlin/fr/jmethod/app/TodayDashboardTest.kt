package fr.jmethod.app

import fr.jmethod.app.data.AppDocumentCodec
import fr.jmethod.app.domain.TodayDashboard
import fr.jmethod.app.model.*
import fr.jmethod.app.pronote.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class TodayDashboardTest {
    private val today = "2026-12-05"
    private fun revision(id: String, score: Int?, label: String = "J3", status: RevisionStatus = RevisionStatus.COMPLETED, day: String = today, course: String = "c1") =
        Revision(id, course, 1, label, today, completedDate = day.takeIf { status == RevisionStatus.COMPLETED }, score = score, status = status, phase = Phase.CONSOLIDATION)
    @Test fun trueScoresAndPeriodOnly() {
        val course = Course("c1", "maths", "", 1, "Cours", today, createdAt = today)
        val doc = AppDocument(courses = listOf(course), revisions = listOf(revision("a",80),revision("b",0),revision("zero",20,"J0"),revision("pending",99,status=RevisionStatus.PENDING),revision("future",100,day="2026-12-06"),revision("orphan",100,course="missing")))
        val stats = TodayDashboard.build(doc,today,7)
        assertEquals(40,stats.average); assertEquals(3,stats.completed); assertEquals(4,stats.planned)
        assertEquals(40.0,stats.points.single().value,0.0); assertEquals(40,stats.subjects.single().average)
        assertNull(TodayDashboard.build(AppDocument(),today,7).average)
    }
    @Test fun usageIsDistinctPersistedAndNotInferred() {
        val days = TodayDashboard.recordUsage(listOf(today,today,"2026-12-01","2026-02-31","bad"),today)
        assertEquals(listOf("2026-12-01",today),days)
        assertEquals(days,TodayDashboard.recordUsage(days,today))
        val doc = AppDocument(schemaVersion=3,usageDays=days)
        assertEquals(days,AppDocumentCodec.decode(AppDocumentCodec.encode(doc)).usageDays)
        assertEquals(days,AppDocumentCodec.decodeExport(AppDocumentCodec.export(doc,Instant.parse("2026-12-05T12:00:00Z")))?.usageDays)
        assertTrue(AppDocumentCodec.decode("{\"initialized\":true}").usageDays.isEmpty())
        // Import réel d’une sauvegarde : les jours de l’appareil et ceux du fichier sont réunis, rien n’est perdu.
        val accepted = fr.jmethod.app.domain.ImportExport.parse(AppDocumentCodec.export(AppDocument(schemaVersion=3,usageDays=listOf("2026-11-30")),Instant.parse("2026-12-05T12:00:00Z")))
        val imported = (accepted as fr.jmethod.app.domain.ImportExport.Result.Accepted).applyTo(doc)
        assertEquals(listOf("2026-11-30","2026-12-01",today),imported.usageDays)
        val corrupt = AppDocumentCodec.encode(doc)
        assertEquals(days,AppDocumentCodec.decode(corrupt.dropLast(1) + ",\"schoolGrades\":{\"bad\":true}}").usageDays)
    }
    @Test fun pronoteValuesAreParsedWithoutRecomputingSchoolAverages() {
        val fixture = JSONObject(javaClass.classLoader.getResource("domain/today-dashboard-vectors.json")!!.readText())
        val read = SchoolGradeRules.parse(fixture.getJSONObject("grades"),fixture.getJSONObject("period"),"2026-12-04T23:30:00.000Z")
        assertEquals(15.53,read.average!!,0.0)
        assertEquals(15.0,SchoolGradeRules.parse(JSONObject("{\"moyGenerale\":{\"V\":\"7,5\"},\"baremeMoyGenerale\":{\"V\":\"10\"}}"),fixture.getJSONObject("period"),read.readAt).average!!,.0001);assertEquals(16.4,read.subjects.first().value!!,.0001)
        assertNull(read.subjects.last().value);assertEquals(4,read.marks.size)
        assertEquals(.5,read.marks.first().coefficient!!,0.0);assertEquals(0.0,read.marks[1].value!!,0.0)
        assertNull(read.marks[2].value);assertNull(read.marks[3].value)
        assertEquals("2026-12-05",read.retainingHistory(null).history.single().day)
        val old = read.copy(scope="other",history=listOf(SchoolAveragePoint("2026-12-03",11.0)))
        assertEquals(1,read.copy(scope="current").retainingHistory(old).history.size)
        val hidden = SchoolGradeRules.parse(JSONObject("{\"listeDevoirs\":{\"V\":[]}}"),fixture.getJSONObject("period"),read.readAt)
        assertNull(hidden.average)
    }
    @Test fun notesNetworkPolicyIsPreciselyScoped() {
        val query = JSONObject("{\"Periode\":{\"N\":\"p1\",\"L\":\"Trimestre\"}}")
        PronotePolicy.checkCall("DernieresNotes",198,query)
        for (tab in listOf(null,13,16,88)) assertThrows(PronoteException::class.java) { PronotePolicy.checkCall("DernieresNotes",tab,query) }
        assertThrows(PronoteException::class.java) { PronotePolicy.checkCall("DernieresNotes",198,JSONObject()) }
        assertThrows(PronoteException::class.java) { PronotePolicy.checkCall("SaisieNotes",198,query) }
    }

    @Test fun subjectGradesMatchPronoteNamesToAppSubjects() {
        val subjects = listOf(Subject("maths", "Mathématiques", "#38BDF8"), Subject("histoire-geo", "Histoire-géographie", "#94A3B8"),
            Subject("physique-chimie", "Physique-chimie", "#6366F1"), Subject("eps", "EPS", "#22C55E"), Subject("musique", "Musique", "#65A30D"))
        val grades = SchoolGrades(periodId = "t2", period = "Trimestre 2", readAt = "2026-12-07T10:00:00Z", average = 15.0, marks = emptyList(),
            subjects = listOf(SchoolSubjectAverage("1", "MATHEMATIQUES", 16.4), SchoolSubjectAverage("2", "HISTOIRE-GEOGRAPHIE", 15.0),
                SchoolSubjectAverage("3", "ENS. MORAL & CIVIQUE", 17.0), SchoolSubjectAverage("4", "EMC", 17.0),
                SchoolSubjectAverage("5", "ED.PHYSIQUE & SPORT.", 12.0), SchoolSubjectAverage("6", "MUSIQUE", null),
                SchoolSubjectAverage("7", "PHYSIQUE-CHIMIE", 25.0)))
        val result = TodayDashboard.subjectGrades(grades, subjects)
        assertEquals(16.4, result.getValue("maths"), 1e-9)
        assertEquals(16.0, result.getValue("histoire-geo"), 1e-9)
        assertEquals(12.0, result.getValue("eps"), 1e-9)
        assertFalse("musique" in result)
        assertFalse("physique-chimie" in result)
        assertTrue(TodayDashboard.subjectGrades(null, subjects).isEmpty())
    }
}
