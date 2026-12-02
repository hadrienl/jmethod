import XCTest
@testable import JMethod

/// Écart D15 : `expected-level-vectors.json`, rejoué à l’identique par Android et l’ordinateur.
final class ExpectedLevelTests: XCTestCase {
    private var vectors: [String: Any] = [:]
    private var settings = Constants.defaultSettings
    private var start = ""

    override func setUpWithError() throws {
        vectors = try SharedVectors.object("expected-level-vectors.json", subdirectory: "domain")
        start = try XCTUnwrap(vectors["start"] as? String)
        let row = try XCTUnwrap(vectors["settings"] as? [String: Any])
        settings.sensitivity = try XCTUnwrap((row["sensitivity"] as? NSNumber)?.doubleValue)
        settings.emergencyThreshold = try XCTUnwrap((row["emergencyThreshold"] as? NSNumber)?.doubleValue)
    }

    private func rows(_ key: String) throws -> [[String: Any]] { try XCTUnwrap(vectors[key] as? [[String: Any]]) }
    private func programme(adaptive: Bool = true) throws -> AppDocument {
        var course = Course(id: "c1", subjectId: "maths", chapter: "Sans chapitre", courseNumber: 1, title: "C1", date: "2026-11-22", createdAt: "2026-11-22")
        course.reference = "C1"
        var base = RevisionProgrammes.migrate(AppDocument(settings: settings, subjects: Constants.defaultSubjects, courses: [course],
                                                          revisions: [], pronoteEvents: [], initialized: true))
        base.settings.adaptiveEnabled = adaptive
        return try RevisionProgrammes.start(base, courseIds: ["c1"], startDate: start, id: "p")
    }
    /// Séances d’avant `day` terminées, prêtes pour noter celle de ce J.
    private func at(_ day: Int, adaptive: Bool = true) throws -> AppDocument {
        var doc = try programme(adaptive: adaptive)
        for index in doc.revisions.indices where doc.revisions[index].nominalOffsetDays! < day {
            doc.revisions[index].status = .completed
            doc.revisions[index].completedDate = doc.revisions[index].scheduledDate
        }
        return doc
    }
    private func session(_ doc: AppDocument, _ day: Int) throws -> Revision {
        try XCTUnwrap(doc.revisions.first { $0.nominalOffsetDays == day && $0.isEmergencySession != true })
    }
    private func submit(_ doc: AppDocument, _ id: String, _ score: Int?, date: String? = nil) throws -> ScoreSubmission.Outcome {
        let eve = try XCTUnwrap(SchoolDay.adding(-1, to: date ?? start))
        return try ScoreSubmission.submit(revisions: doc.revisions, courses: doc.courses, settings: doc.settings, revisionId: id, score: score,
                                          now: try XCTUnwrap(ISO8601DateFormatter().date(from: "\(eve)T19:00:00Z")), programmes: doc.programmes)
    }

    func testLevels() throws {
        for row in try XCTUnwrap(vectors["levels"] as? [[Any]]) {
            XCTAssertEqual(ExpectedLevel.atDay(try XCTUnwrap(row[0] as? Int)), row[1] as? Int, "J\(row[0])")
        }
        for row in try rows("special") {
            var revision = try session(try programme(), 0)
            revision.programmeId = row["programmeId"] as? String
            revision.nominalOffsetDays = row["day"] as? Int
            revision.isEmergencySession = row["emergency"] as? Bool
            XCTAssertEqual(ExpectedLevel.of(revision), row["expected"] as? Int, "\(row)")
        }
        for row in try XCTUnwrap(vectors["catchUpGaps"] as? [[Int]]) { XCTAssertEqual(ExpectedLevel.catchUpGap(Double(row[0])), Double(row[1])) }
    }

    func testPreviews() throws {
        for row in try rows("previews") {
            let preview = ScorePreview(score: try XCTUnwrap(row["score"] as? Int), sensitivity: settings.sensitivity, emergencyThreshold: settings.emergencyThreshold,
                                       expected: try XCTUnwrap(ExpectedLevel.atDay(try XCTUnwrap(row["day"] as? Int))))
            XCTAssertEqual(preview.tone.rawValue, row["tone"] as? String, "\(row)")
            XCTAssertEqual(preview.band.rawValue, row["band"] as? String, "\(row)")
            XCTAssertEqual(preview.confettiOnSubmit, row["confetti"] as? Bool, "\(row)")
        }
    }

    func testSubmissions() throws {
        for row in try rows("submissions") {
            let day = try XCTUnwrap(row["day"] as? Int)
            let doc = try at(day)
            let target = try session(doc, day)
            let outcome = try submit(doc, target.id, row["score"] as? Int, date: target.scheduledDate)
            XCTAssertEqual(outcome.revisions.first { $0.id == target.id }?.score, row["storedScore"] as? Int, "\(row)")
            XCTAssertEqual(outcome.explanation?.actionType.rawValue, row["action"] as? String, "\(row)")
            XCTAssertEqual(outcome.explanation?.nextDate, row["nextDate"] as? String, "\(row)")
            XCTAssertEqual(outcome.revisions.contains { $0.isEmergencySession == true }, row["action"] as? String == "emergency", "\(row)")
        }
    }

    func testFirstSessionKeepsEveryDate() throws {
        let doc = try programme()
        let outcome = try submit(doc, try session(doc, 0).id, nil)
        XCTAssertEqual(outcome.revisions.filter { $0.status != .completed }.map(\.scheduledDate), doc.revisions.dropFirst().map(\.scheduledDate))
        XCTAssertEqual(outcome.toast?.title, "Première séance validée")
        XCTAssertEqual(outcome.revisions.first { $0.status == .completed }?.ungraded, true)
        XCTAssertEqual(StatsScreen(courses: doc.courses, revisions: outcome.revisions, subjects: doc.subjects, today: start).overallAvgLabel, "—")
    }

    /// J0 validé en retard : les dates restent, les séances passées sont dues.
    func testLateFirstSessionKeepsDates() throws {
        let doc = try programme()
        let outcome = try submit(doc, try session(doc, 0).id, nil, date: "2026-11-30")
        XCTAssertEqual(outcome.revisions.first { $0.stepLabel == "J1" }?.scheduledDate, "2026-11-24")
        XCTAssertEqual(outcome.toast?.message, "Première séance validée. La prochaine révision est déjà au programme.")
    }

    func testGradeIsRequiredAfterFirstSession() throws {
        for adaptive in [true, false] {
            let doc = try at(1, adaptive: adaptive)
            XCTAssertThrowsError(try submit(doc, try session(doc, 1).id, nil))
        }
    }

    func testLastSessionGetsCatchUpJudgedAgainstFifty() throws {
        var doc = try at(100)
        let target = try session(doc, 100)
        doc.revisions = try submit(doc, target.id, 69, date: target.scheduledDate).revisions
        let emergency = try XCTUnwrap(doc.revisions.first { $0.isEmergencySession == true })
        let after = try submit(doc, emergency.id, 50, date: emergency.scheduledDate)
        XCTAssertTrue(after.revisions.allSatisfy { $0.status == .completed })
    }

    func testFixedModeNeverMovesNorAddsSessions() throws {
        let doc = try at(7, adaptive: false)
        let target = try session(doc, 7)
        let outcome = try submit(doc, target.id, 0, date: target.scheduledDate)
        XCTAssertEqual(Set(outcome.revisions.map { $0.id + $0.scheduledDate }), Set(doc.revisions.map { $0.id + $0.scheduledDate }))
    }

    func testFormerDefaultRhythmIsReplacedButCustomIsKept() {
        var value = settings
        value.rhythm = .formerStandard
        XCTAssertEqual(RevisionProgrammes.selectedRhythm(value), .standard)
        var custom = RevisionRhythm.formerStandard
        custom.revision = 2
        value.rhythm = custom
        XCTAssertEqual(RevisionProgrammes.selectedRhythm(value), custom)
    }

    /// 75 partout : au-dessus de 50, mais sous le niveau attendu à J30 et J100.
    func testSubjectsAreWeakRelativeToExpectedLevels() throws {
        func stats(_ day: Int) throws -> StatsScreen {
            var doc = try programme()
            for index in doc.revisions.indices where doc.revisions[index].nominalOffsetDays == day {
                doc.revisions[index].status = .completed
                doc.revisions[index].score = 75
                doc.revisions[index].completedDate = start
            }
            return StatsScreen(courses: doc.courses, revisions: doc.revisions, subjects: doc.subjects, today: start)
        }
        XCTAssertTrue(try stats(3).weakSubjects.isEmpty)
        XCTAssertEqual(try stats(30).weakSubjects.map(\.subject.id), ["maths"])
        XCTAssertEqual(try stats(100).balanceLabel, "Sous l’équilibre")
    }
}
