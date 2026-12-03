import XCTest
@testable import JMethod

/// Zoom du tableau et barre des jours.
final class PlanningZoomTests: XCTestCase {
    func testSteps() {
        var zoom = 1.0
        var labels: [String] = []
        for _ in 0..<6 { zoom = PlanningZoom.stepped(zoom, by: 1); labels.append(PlanningZoom.label(zoom)) }
        XCTAssertEqual(labels, ["120 %", "140 %", "160 %", "180 %", "200 %", "200 %"])
        labels = []
        for _ in 0..<7 { zoom = PlanningZoom.stepped(zoom, by: -1); labels.append(PlanningZoom.label(zoom)) }
        XCTAssertEqual(labels, ["180 %", "160 %", "140 %", "120 %", "100 %", "80 %", "80 %"])
        XCTAssertEqual(PlanningZoom.clamp(0.2), 0.8)
        XCTAssertEqual(PlanningZoom.clamp(5), 2)
        XCTAssertEqual(PlanningZoom.clamp(1.2345), 1.23)
    }

    func testPull() {
        // Tout tient.
        XCTAssertEqual(PlanningPull.direction(translation: 96, startOffset: 0, maxOffset: 0), 0)
        XCTAssertEqual(PlanningPull.direction(translation: 97, startOffset: 0, maxOffset: 0), -1)
        XCTAssertEqual(PlanningPull.direction(translation: -97, startOffset: 0, maxOffset: 0), 1)
        // Semaine plus large que l'écran : il faut dépasser le bord de plus de 96 points.
        XCTAssertEqual(PlanningPull.direction(translation: 300, startOffset: 250, maxOffset: 500), 0)
        XCTAssertEqual(PlanningPull.direction(translation: 350, startOffset: 250, maxOffset: 500), -1)
        XCTAssertEqual(PlanningPull.direction(translation: -340, startOffset: 250, maxOffset: 500), 0)
        XCTAssertEqual(PlanningPull.direction(translation: -350, startOffset: 250, maxOffset: 500), 1)
    }
}
