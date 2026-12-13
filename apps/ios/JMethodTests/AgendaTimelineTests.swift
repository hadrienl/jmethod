import XCTest
@testable import JMethod

final class AgendaTimelineTests: XCTestCase {
    private let today = "2026-12-07"

    func testGroupsByDueDateAndKeepsUnfinishedPastHomeworkLate() {
        XCTAssertEqual(AgendaTimeline.group(due: "2026-12-04", done: false, today: today), .late)
        XCTAssertEqual(AgendaTimeline.group(due: "2026-12-04", done: true, today: today), .past)
        XCTAssertEqual(AgendaTimeline.group(due: today, done: true, today: today), .today)
        XCTAssertEqual(AgendaTimeline.group(due: "2026-12-08", done: false, today: today), .tomorrow)
        XCTAssertEqual(AgendaTimeline.group(due: "2026-12-09", done: false, today: today), .later)
    }

    func testSubtitlesGiveTheDateOrABound() {
        XCTAssertEqual(AgendaTimeline.subtitle(.today, dues: [], today: today), "lundi 7 décembre 2026")
        XCTAssertEqual(AgendaTimeline.subtitle(.tomorrow, dues: [], today: today), "mardi 8 décembre 2026")
        XCTAssertEqual(AgendaTimeline.subtitle(.later, dues: [], today: today), "à partir du mercredi 9 décembre")
        XCTAssertEqual(AgendaTimeline.subtitle(.late, dues: ["2026-12-06", "2026-12-04"], today: today), "depuis le vendredi 4 décembre")
    }
}
