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

    /// Depuis un pincement, les boutons tombent sur les crans de 20 % (comme Android).
    func testStepsLandOnNotches() {
        for (from, up, down) in [(1.07, 1.2, 1.0), (1.2, 1.4, 1.0), (1.19, 1.2, 1.0), (1.21, 1.4, 1.2), (0.83, 1.0, 0.8), (1.95, 2.0, 1.8),
                                 (0.8, 1.0, 0.8), (2.0, 2.0, 1.8)] {
            XCTAssertEqual(PlanningZoom.stepped(from, by: 1), up, "\(from) +")
            XCTAssertEqual(PlanningZoom.stepped(from, by: -1), down, "\(from) −")
        }
    }

    func testColumnWidth() {
        func width(_ available: CGFloat, days: Int = 7, compact: Bool = false, _ zoom: Double) -> CGFloat {
            PlanningZoom.columnWidth(available: available, days: days, minimum: 104, compact: compact, zoom: zoom)
        }
        // Tout tient à 100 % ; agrandir élargit aussitôt, réduire ne laisse pas de vide.
        XCTAssertEqual(width(1400, 1), 200)
        XCTAssertEqual(width(1400, 1.4), 280, accuracy: 0.001)
        XCTAssertEqual(width(1400, 0.8), 200)
        // Trop étroit : 104 points au moins à 100 %, jamais moins que l'ajustement.
        XCTAssertEqual(width(700, 1), 104)
        XCTAssertEqual(width(700, 2), 208)
        XCTAssertEqual(width(700, 0.8), 100)
        // iPhone : une colonne entamée.
        XCTAssertEqual(width(330, compact: true, 1), 120)
        XCTAssertEqual(width(330, compact: true, 1.5), 180)
        // Un jour seul reste à l'écran.
        for zoom in [0.8, 1, 2] { XCTAssertEqual(width(600, days: 1, zoom), 600) }
    }

    /// Un pincement commencé pendant le geste, même terminé avant lui, ne change pas de période.
    func testPinchBlocksPull() {
        var gesture = PlanningPullGesture()
        gesture.touchesBegan()
        gesture.panBegan(inHeader: true, offset: 0)
        XCTAssertEqual(gesture.end(translation: -200, maxOffset: 0), 1)
        gesture.touchesBegan()
        gesture.panBegan(inHeader: true, offset: 0)
        gesture.pinch()
        XCTAssertEqual(gesture.end(translation: -200, maxOffset: 0), 0)
        // Le défilement reconnu après le pincement, dans le même geste.
        gesture.panBegan(inHeader: true, offset: 0)
        XCTAssertEqual(gesture.end(translation: -200, maxOffset: 0), 0)
        // Geste suivant.
        gesture.touchesBegan()
        gesture.panBegan(inHeader: true, offset: 0)
        XCTAssertEqual(gesture.end(translation: 200, maxOffset: 0), -1)
        gesture.touchesBegan()
        gesture.panBegan(inHeader: false, offset: 0)
        XCTAssertEqual(gesture.end(translation: 200, maxOffset: 0), 0)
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
