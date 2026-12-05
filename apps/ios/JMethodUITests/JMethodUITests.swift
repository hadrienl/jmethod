import XCTest

/// Tests de fumée et captures d'écran : l'app est lancée en aperçu Debug hors ligne sur un document fictif
/// (`-JMethodPreviewFixture`), sans Pronote ni donnée de l'utilisateur.
///
/// Variables d'environnement facultatives du lanceur de tests (préfixe `TEST_RUNNER_` côté `xcodebuild`) :
/// - `JMETHOD_SCREENSHOT_DIR` : dossier où écrire aussi les captures en PNG ;
/// - `JMETHOD_SCREENSHOT_PREFIX` : préfixe des fichiers (par exemple `after`, `dark`) ;
/// - `JMETHOD_UI_TEXT_SIZE=xl` : toute la série en Dynamic Type « Accessibilité XL ».
/// Les captures sont toujours jointes au résultat (`XCTAttachment`, conservées).
@MainActor
final class JMethodUITests: XCTestCase {
    private var environment: [String: String] { ProcessInfo.processInfo.environment }
    private var prefix: String { environment["JMETHOD_SCREENSHOT_PREFIX"] ?? "shot" }
    private var forceXL: Bool { environment["JMETHOD_UI_TEXT_SIZE"] == "xl" }

    override func setUp() async throws {
        continueAfterFailure = true
    }

    // MARK: Parcours

    func testTodayDashboardNative() {
        let app = launch()
        let flame = app.buttons["today-usage-flame"]
        XCTAssertTrue(flame.waitForExistence(timeout: 15))
        capture(app, "39-today-top")
        flame.tap()
        let close = app.buttons["today-flame-close"]
        XCTAssertTrue(close.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["Une flamme qui vit avec toi."].exists)
        capture(app, "39-today-fire")
        close.tap()
        let dashboard = app.staticTexts["Ton tableau de bord"]
        scrollTo(dashboard, in: app); XCTAssertTrue(dashboard.exists)
        capture(app, "39-today-dashboard")
        let notes = app.buttons["Voir mes notes"]
        scrollTo(notes, in: app); XCTAssertTrue(notes.isHittable); notes.tap()
        XCTAssertTrue(app.staticTexts["Contrôle d’exemple"].waitForExistence(timeout: 5))
        capture(app, "39-today-notes")
        app.buttons["Fermer"].firstMatch.tap()
        captureScrolling(app, "39-today-bottom", maxPages: 4)
    }

    func testTabsScrollAndPlanningModes() {
        let app = launch()
        assertTabsExist(app)
        captureScrolling(app, "01-today", maxPages: 10)

        tapTab(app, "Planning")
        captureScrolling(app, "02-planning-week")
        app.buttons["Jour"].firstMatch.tap()
        captureScrolling(app, "03-planning-day")
        app.buttons["Mois"].firstMatch.tap()
        captureScrolling(app, "04-planning-month")

        tapTab(app, "Mes cours")
        captureScrolling(app, "05-courses")

        tapTab(app, "Mes progrès")
        captureScrolling(app, "06-stats")

        tapTab(app, "Réglages")
        captureScrolling(app, "07-settings", maxPages: 10)
    }

    /// Planning : une séance ouvre sa fiche, un cours Pronote son détail puis le formulaire prérempli, un en-tête le jour.
    func testPlanningTable() {
        let app = launch(["-JMethodPreviewTab", "planning"])
        let table = app.descendants(matching: .any)["planning-table"].firstMatch
        XCTAssertTrue(table.waitForExistence(timeout: 15), "tableau de la semaine absent")
        capture(app, "45-planning-table-week")

        let revisions = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "planning-revision-"))
        let revision = firstHittable(revisions)
        XCTAssertNotNil(revision, "aucune séance visible")
        revision?.tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@ OR label BEGINSWITH %@", "Faire le point", "Revoir")).firstMatch
            .waitForExistence(timeout: 10) || app.navigationBars["Réviser"].exists, "fiche de séance absente")
        capture(app, "45-planning-table-revision")
        app.terminate()

        let again = launch(["-JMethodPreviewTab", "planning"])
        let events = again.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND NOT (label ENDSWITH %@)", "planning-event-", "annulé"))
        XCTAssertTrue(events.firstMatch.waitForExistence(timeout: 15), "cours Pronote absents du tableau")
        scrollTo(events.firstMatch, in: again)
        let event = firstHittable(events)
        XCTAssertNotNil(event, "aucun cours visible")
        XCTAssertTrue(event?.label.hasPrefix("Cours, de ") ?? false, "libellé : \(event?.label ?? "")")
        event?.tap()
        let add = again.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Ajouter ce cours")).firstMatch
        XCTAssertTrue(add.waitForExistence(timeout: 5), "détail du cours absent")
        Thread.sleep(forTimeInterval: 0.6)
        capture(again, "45-planning-table-event")
        add.tap()
        XCTAssertTrue(again.navigationBars["Nouveau cours"].waitForExistence(timeout: 10), "formulaire absent")
        again.terminate()

        let last = launch(["-JMethodPreviewTab", "planning"])
        let today = last.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label ENDSWITH %@", "planning-day-", "aujourd’hui")).firstMatch
        XCTAssertTrue(today.waitForExistence(timeout: 15), "en-tête d’aujourd’hui absent")
        XCTAssertTrue(today.isHittable, "la semaine s’ouvre sur aujourd’hui")
        // Sur grand écran, toute la semaine tient : rien à faire défiler.
        if last.frame.width < 700 {
            // Glisse depuis l'en-tête vers le début (ou la fin, le lundi) de la semaine.
            let start = today.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            let monday = today.label.hasPrefix("lundi")
            for _ in 0..<2 {
                start.withOffset(CGVector(dx: monday ? 150 : 0, dy: 0))
                    .press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: monday ? -60 : 260, dy: 0)), withVelocity: .fast, thenHoldForDuration: 0)
            }
            Thread.sleep(forTimeInterval: 0.8)
            XCTAssertFalse(today.isHittable, "la semaine a défilé")
            last.navigationBars.buttons["Aujourd’hui"].firstMatch.tap()
            Thread.sleep(forTimeInterval: 0.8)
            XCTAssertTrue(today.isHittable, "« Aujourd’hui » recentre la colonne")
        }
        today.tap()
        XCTAssertTrue(last.buttons["Jour"].firstMatch.isSelected, "l’en-tête ouvre le jour")
        capture(last, "45-planning-table-day")
    }

    /// Planning : zoom par boutons et par pincement, changement de semaine en tirant la barre des jours.
    func testPlanningZoomAndDayBar() {
        let app = launch(["-JMethodPreviewTab", "planning"])
        let table = app.descendants(matching: .any)["planning-table"].firstMatch
        XCTAssertTrue(table.waitForExistence(timeout: 15), "tableau de la semaine absent")
        let reset = app.buttons["planning-zoom-reset"].firstMatch
        XCTAssertEqual(reset.label, "Zoom, 100 %, revenir à 100 %")
        for _ in 0..<3 { app.buttons["Zoom avant"].firstMatch.tap() }
        XCTAssertEqual(reset.label, "Zoom, 160 %, revenir à 100 %")
        Thread.sleep(forTimeInterval: 0.6)
        capture(app, "46-planning-zoom-160")
        for _ in 0..<4 { app.buttons["Zoom arrière"].firstMatch.tap() }
        XCTAssertEqual(reset.label, "Zoom, 80 %, revenir à 100 %")
        XCTAssertFalse(app.buttons["Zoom arrière"].firstMatch.isEnabled)
        Thread.sleep(forTimeInterval: 0.6)
        capture(app, "46-planning-zoom-80")
        reset.tap()
        XCTAssertEqual(reset.label, "Zoom, 100 %, revenir à 100 %")
        table.pinch(withScale: 1.6, velocity: 1.5)
        XCTAssertNotEqual(reset.label, "Zoom, 100 %, revenir à 100 %", "le pincement agrandit")
        XCTAssertFalse(app.buttons["Fermer la fiche de la séance"].exists, "le pincement n’ouvre pas de séance")
        Thread.sleep(forTimeInterval: 0.6)
        capture(app, "46-planning-zoom-pinch")
        reset.tap()

        // Pincement commencé sur la barre des jours : agrandit, sans changer de période.
        let periodText = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", " – ")).firstMatch
        let before = periodText.label
        let bar = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label ENDSWITH %@", "planning-day-", "aujourd’hui")).firstMatch
        bar.pinch(withScale: 2, velocity: 2)
        Thread.sleep(forTimeInterval: 0.8)
        XCTAssertNotEqual(reset.label, "Zoom, 100 %, revenir à 100 %", "le pincement sur la barre agrandit")
        XCTAssertEqual(periodText.label, before, "le pincement sur la barre ne change pas de période")
        XCTAssertTrue(app.buttons["Semaine"].firstMatch.isSelected, "le pincement sur la barre n’ouvre pas le jour")
        reset.tap()
        Thread.sleep(forTimeInterval: 0.4)

        // Barre des jours : jusqu'au bout, puis au-delà. Arrivée par le bord opposé.
        let period = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", " – ")).firstMatch
        let initial = period.label
        for _ in 0..<4 where period.label == initial { dragDayBar(app, table, by: -0.7) }
        let next = period.label
        XCTAssertNotEqual(next, initial, "tirer vers la gauche ouvre la semaine suivante")
        if app.frame.width < 700 {
            XCTAssertTrue(dayHeader(app, "lundi").isHittable, "arrivée en début de semaine")
            dragDayBar(app, table, by: 0.7)
            XCTAssertNotEqual(period.label, next, "tirer vers la droite ouvre la semaine précédente")
            XCTAssertTrue(dayHeader(app, "dimanche").isHittable, "arrivée en fin de semaine")
        }
        capture(app, "46-planning-day-bar")

        // En-tête collant : visible, touchable et toujours glissable après un défilement vertical.
        app.navigationBars.buttons["Aujourd’hui"].firstMatch.tap()
        Thread.sleep(forTimeInterval: 0.6)
        if app.frame.width >= 700 { for _ in 0..<2 { app.buttons["Zoom avant"].firstMatch.tap() } }
        let top = bar.frame.minY
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
        from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)))
        Thread.sleep(forTimeInterval: 0.8)
        capture(app, "46-planning-sticky")
        XCTAssertLessThan(bar.frame.minY, top, "la page a défilé")
        XCTAssertTrue(bar.isHittable, "l’en-tête reste visible")
        let scrolled = periodText.exists ? periodText.label : ""
        // Points fixes de l'écran : l'en-tête se déplace avec les colonnes.
        let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: app.frame.width * 0.15, dy: bar.frame.midY))
        for _ in 0..<5 where bar.exists {
            start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: app.frame.width * 0.6, dy: 0)), withVelocity: .default, thenHoldForDuration: 0.1)
            Thread.sleep(forTimeInterval: 0.8)
        }
        XCTAssertFalse(bar.exists, "l’en-tête collant change de semaine (\(scrolled))")
        app.swipeDown()
        app.swipeDown()
        app.navigationBars.buttons["Aujourd’hui"].firstMatch.tap()
        app.buttons["Mois"].firstMatch.tap()
        Thread.sleep(forTimeInterval: 0.6)
        XCTAssertEqual(app.buttons["planning-zoom-reset"].exists, app.frame.width >= 700, "pas de zoom sur le mois compact")
        if app.frame.width >= 700 {
            let month = app.descendants(matching: .any)["planning-month-table"].firstMatch
            app.buttons["planning-zoom-reset"].firstMatch.tap()
            Thread.sleep(forTimeInterval: 0.4)
            let cell = dayHeader(app, "mercredi")
            let width = cell.frame.width
            for _ in 0..<2 { app.buttons["Zoom avant"].firstMatch.tap() }
            Thread.sleep(forTimeInterval: 0.6)
            XCTAssertEqual(cell.frame.width / width, 1.4, accuracy: 0.05, "le mois élargit ses colonnes")
            month.swipeLeft()
            XCTAssertTrue(app.navigationBars.buttons["Aujourd’hui"].firstMatch.isEnabled)
            app.navigationBars.buttons["Aujourd’hui"].firstMatch.tap()
            Thread.sleep(forTimeInterval: 0.6)
            let todayCell = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label ENDSWITH %@", "planning-day-", "aujourd’hui")).firstMatch
            XCTAssertTrue(todayCell.isHittable, "« Aujourd’hui » recentre le mois agrandi")
            capture(app, "46-planning-month-140")
            let monthPeriod = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "^[A-ZÉ][a-zéû]+ 20[0-9]{2}$")).firstMatch
            let current = monthPeriod.label
            app.buttons["planning-zoom-reset"].firstMatch.tap()
            Thread.sleep(forTimeInterval: 0.4)
            dragDayBar(app, month, by: -0.6)
            XCTAssertNotEqual(monthPeriod.label, current, "la barre des jours change de mois")
        }
    }

    /// Glisse la barre des jours d'une fraction de la largeur du tableau.
    private func dragDayBar(_ app: XCUIApplication, _ table: XCUIElement, by fraction: CGFloat) {
        let header = table.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0)).withOffset(CGVector(dx: 0, dy: 28))
        let width = min(table.frame.width, app.frame.width - 32)
        header.withOffset(CGVector(dx: width * (fraction < 0 ? 0.9 : 0.1), dy: 0))
            .press(forDuration: 0.05, thenDragTo: header.withOffset(CGVector(dx: width * (fraction < 0 ? 0.9 + fraction : 0.1 + fraction), dy: 0)),
                   withVelocity: .default, thenHoldForDuration: 0.1)
        Thread.sleep(forTimeInterval: 0.8)
    }

    private func dayHeader(_ app: XCUIApplication, _ name: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label BEGINSWITH %@", "planning-day-", name)).firstMatch
    }

    /// Aujourd'hui : carte « Pour demain », emploi du temps de demain, puis « Dans ton programme » replié par défaut.
    func testTodayProgrammeCollapsible() {
        let app = launch()
        let toggle = app.buttons["today-programme-toggle"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: 15), "en-tête « Dans ton programme » absent")
        XCTAssertTrue(toggle.label.hasPrefix("Dans ton programme, "), "libellé : \(toggle.label)")
        XCTAssertEqual(toggle.value as? String, "replié")
        XCTAssertFalse(app.staticTexts["Tes petits progrès"].exists, "progrès visibles alors que la section est repliée")
        scrollTo(toggle, in: app)
        toggle.tap()
        XCTAssertEqual(app.buttons["today-programme-toggle"].firstMatch.value as? String, "déplié")
        XCTAssertTrue(app.staticTexts["Tes petits progrès"].firstMatch.waitForExistence(timeout: 5), "détail du programme absent")
        captureScrolling(app, "01b-today-programme", maxPages: 6)
    }

    func testSheets() {
        let sheets: [(String, String)] = [
            ("score:fixture-maths-1-rev-4", "10-sheet-score"),
            ("revision:fixture-pc-1-rev-3", "11-sheet-revision"),
            ("revision:fixture-maths-1-rev-4", "11b-sheet-revision-documents"),
            ("course:fixture-maths-1", "12-sheet-course"),
            ("addCourse", "13-sheet-add-course"),
            ("notebook", "14-sheet-notebook"),
        ]
        for (argument, name) in sheets {
            let app = launch(["-JMethodPreviewSheet", argument])
            XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: 10), "feuille \(name) absente")
            captureScrolling(app, name)
            app.terminate()
        }
    }

    func testAddCourseKeyboardAndValidation() {
        let app = launch(["-JMethodPreviewSheet", "addCourse"])
        let field = app.textFields["course-title"].firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText("Théorème de Pythagore")
        capture(app, "15-add-course-keyboard")
    }

    func testScoreValidationFlow() {
        let app = launch(["-JMethodPreviewSheet", "score:fixture-maths-1-rev-4"])
        let validate = app.buttons["Valider la révision"].firstMatch
        XCTAssertTrue(validate.waitForExistence(timeout: 10))
        XCTAssertFalse(validate.isEnabled, "aucune note choisie au départ")
        capture(app, "16-score-empty")
        app.buttons["75 sur 100, Presque tout"].firstMatch.tap()
        capture(app, "16-score-selected")
        scrollTo(validate, in: app)
        validate.tap()
        // §8.2 : le résultat reste dans la feuille, avec la séance suivante du programme du soir.
        let next = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Séance suivante")).firstMatch
        XCTAssertTrue(next.waitForExistence(timeout: 10), "« Séance suivante » absent après la validation")
        XCTAssertTrue(app.buttons["Revenir à Aujourd’hui"].firstMatch.exists)
        capture(app, "17-after-validation")
        next.tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Faire le point")).firstMatch.waitForExistence(timeout: 10),
                      "fiche de la séance suivante absente")
        capture(app, "18-next-session")
    }

    /// Fiche de séance (§8.1, §8.5) : cours sans document, documents proches de la même matière, « Joindre à ce cours ».
    func testRevisionSessionSheet() {
        let app = launch(["-JMethodPreviewSheet", "revision:fixture-maths-2-rev-1"])
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Faire le point")).firstMatch.waitForExistence(timeout: 10),
                      "« Faire le point » toujours visible")
        XCTAssertTrue(app.staticTexts["Aucun document pour ce cours."].firstMatch.exists)
        let attach = app.buttons["Joindre Fiche - Fonctions affines.md à ce cours"].firstMatch
        XCTAssertTrue(attach.waitForExistence(timeout: 5), "documents proches absents")
        scrollTo(attach, in: app)
        captureScrolling(app, "19-session-sheet")
        attach.tap()
        XCTAssertTrue(app.buttons["Revoir le cours"].firstMatch.waitForExistence(timeout: 5), "document joint absent du cours")
        app.buttons["Revoir le cours"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Ouvrir avec une autre app ou partager"].firstMatch.waitForExistence(timeout: 10), "visionneuse absente")
        capture(app, "20-session-document")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["Réviser"].waitForExistence(timeout: 5), "retour à la fiche")
    }

    /// « Revoir le cours » : la fiche s'ouvre directement sur le document principal.
    func testReviewOpensPrincipalDocument() {
        let app = launch(["-JMethodPreviewSheet", "review:fixture-maths-1-rev-4"])
        XCTAssertTrue(app.buttons["Ouvrir avec une autre app ou partager"].firstMatch.waitForExistence(timeout: 10), "document principal absent")
        XCTAssertTrue(app.staticTexts["Lecture graphique"].firstMatch.waitForExistence(timeout: 5))
        capture(app, "21-review-document")
    }

    /// Cahier de textes : « Créer un cours » sur une séance ouvre le formulaire prérempli (documents non téléchargeables
    /// dans l'aperçu : message affiché).
    func testNotebookCreateCourse() {
        let app = launch(["-JMethodPreviewSheet", "notebook"])
        let create = app.buttons["Créer un cours à partir de cette séance"].firstMatch
        XCTAssertTrue(create.waitForExistence(timeout: 10), "bouton « Créer un cours » absent")
        capture(app, "40-notebook-create-button")
        scrollTo(create, in: app)
        create.tap()
        XCTAssertTrue(app.navigationBars["Nouveau cours"].waitForExistence(timeout: 15), "formulaire prérempli absent")
        let title = app.textFields["course-title"].firstMatch
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        XCTAssertEqual(title.value as? String, "Fonctions affines")
        captureScrolling(app, "41-notebook-prefilled-form")
    }

    /// Fiche d'un cours issu du cahier de textes : section « Documents » (fichier présent, fichier à retélécharger),
    /// puis visionneuse intégrée (vue « Lecture » d'une fiche Markdown fictive).
    func testCourseDocuments() {
        let app = launch(["-JMethodPreviewSheet", "course:fixture-maths-1"])
        let fiche = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Fiche - Fonctions affines")).firstMatch
        XCTAssertTrue(fiche.waitForExistence(timeout: 10), "document de la fiche absent")
        scrollTo(fiche, in: app)
        XCTAssertTrue(app.staticTexts["À retélécharger"].firstMatch.exists, "document manquant non signalé")
        capture(app, "42-course-documents")
        fiche.tap()
        XCTAssertTrue(app.buttons["Ouvrir avec une autre app ou partager"].firstMatch.waitForExistence(timeout: 10), "visionneuse absente")
        XCTAssertTrue(app.staticTexts["Lecture graphique"].firstMatch.waitForExistence(timeout: 5), "texte de la fiche absent")
        capture(app, "43-document-viewer")
    }

    func testSignIn() {
        let app = launch(["-JMethodPreviewSignIn"])
        // « Ton établissement » : recherche par ville, sans requête tant que rien n'est tapé.
        XCTAssertTrue(app.textFields["school-city"].firstMatch.waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["Autour de moi"].firstMatch.exists)
        captureScrolling(app, "20-sign-in")
        app.buttons["En savoir plus"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["ENT, ÉduConnect ou identifiant Pronote ?"].firstMatch.waitForExistence(timeout: 5))
        captureScrolling(app, "21-sign-in-help", maxPages: 3)
        app.buttons["Fermer"].firstMatch.tapIfExists()
        // Saisie du code : champ actuel, sans validation tant que « Continuer » n'est pas touché.
        let code = app.buttons["Je connais le code de l’établissement"].firstMatch
        scrollTo(code, in: app)
        code.tap()
        XCTAssertTrue(app.textFields["school-code"].firstMatch.waitForExistence(timeout: 5))
        capture(app, "22-sign-in-code")
    }

    /// Fumée en très grande taille de texte, quel que soit le réglage de la série.
    func testAccessibilityXLSmoke() {
        let app = launch(textSizeXL: true)
        assertTabsExist(app)
        captureScrolling(app, "30-xl-today", maxPages: 4)
        tapTab(app, "Planning")
        captureScrolling(app, "31-xl-planning", maxPages: 3)
        tapTab(app, "Mes cours")
        captureScrolling(app, "32-xl-courses", maxPages: 3)
        tapTab(app, "Mes progrès")
        captureScrolling(app, "33-xl-stats", maxPages: 3)
        tapTab(app, "Réglages")
        captureScrolling(app, "34-xl-settings", maxPages: 3)
        app.terminate()
        let sheet = launch(["-JMethodPreviewSheet", "score:fixture-maths-1-rev-4"], textSizeXL: true)
        captureScrolling(sheet, "35-xl-score", maxPages: 3)
    }

    // MARK: Outils

    private func launch(_ arguments: [String] = [], textSizeXL: Bool? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-JMethodPreviewFixture", "-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR"] + arguments
        if textSizeXL ?? forceXL {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"]
        }
        app.launch()
        return app
    }

    private func assertTabsExist(_ app: XCUIApplication) {
        XCTAssertTrue(app.tabBars.firstMatch.waitForExistence(timeout: 15), "barre d'onglets absente")
        for label in ["Aujourd’hui", "Agenda", "Planning", "Mes cours"] {
            XCTAssertTrue(app.tabBars.buttons[label].exists, "onglet \(label) absent")
        }
        XCTAssertTrue(moreTab(app).exists, "onglet Plus absent")
    }

    private func moreTab(_ app: XCUIApplication) -> XCUIElement {
        app.tabBars.buttons.matching(NSPredicate(format: "label IN %@", ["Autre", "Plus", "More"])).firstMatch
    }

    private func tapTab(_ app: XCUIApplication, _ label: String) {
        let button = app.tabBars.buttons[label]
        if button.exists {
            button.tap()
            return
        }
        let more = moreTab(app)
        XCTAssertTrue(more.waitForExistence(timeout: 5), "onglet Plus absent")
        more.tap()
        if app.navigationBars.buttons.firstMatch.exists && !app.cells.firstMatch.exists {
            app.navigationBars.buttons.firstMatch.tap()
        }
        let titles = label == "Mes progrès" ? [label, "Progrès"] : [label]
        let row = app.staticTexts.matching(NSPredicate(format: "label IN %@", titles)).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 5), "onglet \(label) absent")
        row.tap()
    }

    private func firstHittable(_ query: XCUIElementQuery) -> XCUIElement? {
        guard query.firstMatch.waitForExistence(timeout: 10) else { return nil }
        return query.allElementsBoundByIndex.first { $0.isHittable }
    }

    private func scrollTo(_ element: XCUIElement, in app: XCUIApplication) {
        var attempts = 0
        while !element.isHittable && attempts < 8 {
            app.swipeUp()
            attempts += 1
        }
    }

    /// Capture l'écran puis fait défiler jusqu'en bas (arrêt quand l'image ne change plus).
    private func captureScrolling(_ app: XCUIApplication, _ name: String, maxPages: Int = 6) {
        // Laisse finir les animations d'apparition.
        _ = app.wait(for: .runningForeground, timeout: 5)
        Thread.sleep(forTimeInterval: 0.8)
        var previous = capture(app, "\(name)-0")
        guard app.scrollViews.firstMatch.exists else { return }
        for page in 1..<maxPages {
            app.scrollViews.firstMatch.swipeUp(velocity: .slow)
            Thread.sleep(forTimeInterval: 0.6)
            let shot = XCUIScreen.main.screenshot()
            if shot.pngRepresentation == previous { break }
            previous = store(shot, "\(name)-\(page)")
        }
    }

    @discardableResult
    private func capture(_ app: XCUIApplication, _ name: String) -> Data {
        store(XCUIScreen.main.screenshot(), name)
    }

    @discardableResult
    private func store(_ shot: XCUIScreenshot, _ name: String) -> Data {
        let file = "\(prefix)-\(name)"
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = file
        attachment.lifetime = .keepAlways
        add(attachment)
        let data = shot.pngRepresentation
        if let directory = environment["JMETHOD_SCREENSHOT_DIR"], !directory.isEmpty {
            let url = URL(fileURLWithPath: directory, isDirectory: true)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? data.write(to: url.appendingPathComponent("\(file).png"))
        }
        return data
    }
}

private extension XCUIElement {
    func tapIfExists() {
        if waitForExistence(timeout: 2) { tap() }
    }
}
