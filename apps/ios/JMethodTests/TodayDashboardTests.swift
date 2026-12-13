import XCTest
@testable import JMethod

final class TodayDashboardTests: XCTestCase {
    let today = "2026-12-05"
    func testUsageIsDistinctPersistedAndNotInferred() throws {
        let days = TodayDashboard.recordUsage([today,today,"2026-12-01","2026-02-31","bad"],today:today)
        XCTAssertEqual(days,["2026-12-01",today]);XCTAssertEqual(days,TodayDashboard.recordUsage(days,today:today))
        var doc = AppDocument(settings: Constants.defaultSettings,subjects: Constants.defaultSubjects,courses:[],revisions:[],pronoteEvents:[],initialized:true)
        doc.schemaVersion=3;doc.usageDays=days
        XCTAssertEqual(try JSONDecoder().decode(AppDocument.self,from:JSONEncoder().encode(doc)).usageDays,days)
        if case .accepted(let read) = Backup.parse(Data(Backup.export(doc,now:Date()).utf8)) { XCTAssertEqual(read.apply(to:doc).usageDays,days) } else { XCTFail("Sauvegarde illisible") }
        XCTAssertTrue(try JSONDecoder().decode(AppDocument.self,from:Data("{\"initialized\":true}".utf8)).usageDays.isEmpty)
        // Restaurer une sauvegarde plus ancienne réunit les jours au lieu de les remplacer.
        var older=doc;older.schemaVersion=3;older.usageDays=["2026-11-30"]
        if case .accepted(let read) = Backup.parse(Data(Backup.export(older,now:Date()).utf8)) { XCTAssertEqual(read.apply(to:doc).usageDays,(["2026-11-30"]+days).sorted()) } else { XCTFail("Sauvegarde illisible") }
    }
    func testPronoteValuesAndScope() throws {
        let f = try SharedVectors.object("today-dashboard-vectors.json",subdirectory:"domain")
        let read = try SchoolGradeRules.parse(try XCTUnwrap(f["grades"] as? [String:Any]),period:try XCTUnwrap(f["period"] as? [String:Any]),readAt:"2026-12-04T23:30:00.000Z")
        XCTAssertEqual(read.average,15.53);XCTAssertEqual(read.subjects.first?.value ?? -1,16.4,accuracy:0.0001)
        XCTAssertNil(read.subjects.last?.value);XCTAssertEqual(read.marks.count,4)
        XCTAssertEqual(read.marks[0].coefficient,0.5);XCTAssertEqual(read.marks[1].value,0);XCTAssertNil(read.marks[2].value);XCTAssertNil(read.marks[3].value)
        XCTAssertEqual(read.retainingHistory(nil).history.first?.day,today)
        var other=read;other.scope="other";other.history=[.init(day:"2026-12-03",value:11)]
        XCTAssertEqual(read.retainingHistory(other).history.count,1)
        let hidden = try SchoolGradeRules.parse(["listeDevoirs":["V":[]]],period:try XCTUnwrap(f["period"] as? [String:Any]),readAt:read.readAt)
        XCTAssertNil(hidden.average)
        let tenths = try SchoolGradeRules.parse(["moyGenerale":["V":"7,5"],"baremeMoyGenerale":["V":"10"]],period:try XCTUnwrap(f["period"] as? [String:Any]),readAt:read.readAt)
        XCTAssertEqual(tenths.average ?? -1,15,accuracy:0.0001)
    }
    func testNotesNetworkPolicyIsPreciselyScoped() throws {
        let query:[String:Any] = ["Periode":["N":"p1","L":"Trimestre"]]
        try PronoteClient.checkCall("DernieresNotes",tab:198,data:query)
        for tab in [nil,13,16,88] as [Int?] { XCTAssertThrowsError(try PronoteClient.checkCall("DernieresNotes",tab:tab,data:query)) }
        XCTAssertThrowsError(try PronoteClient.checkCall("DernieresNotes",tab:198,data:[:]))
        XCTAssertThrowsError(try PronoteClient.checkCall("SaisieNotes",tab:198,data:query))
    }
    func testRealScoresAndPeriod() throws {
        let f = try SharedVectors.object("today-dashboard-vectors.json",subdirectory:"domain")
        let raw = try JSONSerialization.data(withJSONObject: XCTUnwrap(f["document"]))
        let doc = try JSONDecoder().decode(AppDocument.self,from:raw)
        let stats=TodayDashboard.build(doc,today:today,days:7)
        XCTAssertEqual(stats.average,40);XCTAssertEqual(stats.completed,3);XCTAssertEqual(stats.planned,4)
        XCTAssertEqual(stats.points.first?.value,40);XCTAssertEqual(stats.subjects.first?.average,40)
    }
    func testEmptyDashboardHasNoInventedFigures() {
        let doc = AppDocument(settings:Constants.defaultSettings,subjects:Constants.defaultSubjects,courses:[],revisions:[],pronoteEvents:[],initialized:true)
        let stats=TodayDashboard.build(doc,today:today,days:7)
        XCTAssertNil(stats.average);XCTAssertEqual(stats.completed,0);XCTAssertTrue(stats.points.isEmpty)
    }

    func testSubjectGradesMatchPronoteNamesToAppSubjects() {
        let subjects = [Subject(id: "maths", name: "Mathématiques", color: "#38BDF8"), Subject(id: "histoire-geo", name: "Histoire-géographie", color: "#94A3B8"),
                        Subject(id: "physique-chimie", name: "Physique-chimie", color: "#6366F1"), Subject(id: "eps", name: "EPS", color: "#22C55E"),
                        Subject(id: "musique", name: "Musique", color: "#65A30D")]
        let grades = SchoolGrades(periodId: "t2", period: "Trimestre 2", readAt: "2026-12-07T10:00:00Z", average: 15, marks: [],
                                  subjects: [.init(id: "1", subject: "MATHEMATIQUES", value: 16.4), .init(id: "2", subject: "HISTOIRE-GEOGRAPHIE", value: 15),
                                             .init(id: "3", subject: "ENS. MORAL & CIVIQUE", value: 17), .init(id: "4", subject: "EMC", value: 17),
                                             .init(id: "5", subject: "ED.PHYSIQUE & SPORT.", value: 12), .init(id: "6", subject: "MUSIQUE", value: nil),
                                             .init(id: "7", subject: "PHYSIQUE-CHIMIE", value: 25)])
        let result = TodayDashboard.subjectGrades(grades, subjects: subjects)
        XCTAssertEqual(result["maths"] ?? 0, 16.4, accuracy: 1e-9)
        XCTAssertEqual(result["histoire-geo"] ?? 0, 16, accuracy: 1e-9)
        XCTAssertEqual(result["eps"] ?? 0, 12, accuracy: 1e-9)
        XCTAssertNil(result["musique"])
        XCTAssertNil(result["physique-chimie"])
        XCTAssertTrue(TodayDashboard.subjectGrades(nil, subjects: subjects).isEmpty)
    }
}
