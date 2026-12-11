import CryptoKit
import Foundation

// Schéma identique à `src/types/index.ts` : les clés JSON et les champs optionnels
// suivent le web pour que le document reste échangeable avec son export.

enum Phase: String, Codable, Sendable, CaseIterable {
    case encodage, consolidation, recuperation
}

struct Subject: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var name: String
    var color: String
    var description: String?
    var isCustom: Bool?
}

struct Course: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var subjectId: String
    var chapter: String
    var courseNumber: Int
    var title: String
    /// YYYY-MM-DD, date du cours (J0).
    var date: String
    var description: String?
    var createdAt: String
    /// Cours créé depuis une séance du cahier de textes (`notebook-to-course.md`) ; absent pour un cours saisi.
    var source: CourseSource? = nil
    /// Documents joints, copiés dans le stockage privé de l'app (métadonnées seulement dans le JSON).
    var documents: [CourseDocument]? = nil
    var reference: String? = nil
    var sources: [CourseSource]? = nil
    var displayReference: String { reference.flatMap { $0.isEmpty ? nil : $0 } ?? "C\(courseNumber)" }
}

/// Origine d'un cours créé depuis le cahier de textes.
struct CourseSource: Codable, Hashable, Sendable {
    static let notebookKind = "pronote-notebook"
    var kind: String
    /// Clé de dédoublonnage stable entre sessions Pronote : `pn1:<date>|<matière normalisée>|<rang>`.
    var sessionKey: String
    /// Matière telle que Pronote l'écrit.
    var subjectLabel: String
    /// `yyyy-MM-dd`, date de la séance.
    var date: String
    /// Rang de la séance parmi celles de même date et même matière (absent des données créées avant la clé `pn1:`).
    var ordinal: Int? = nil
}

/// Document d'un cours : fichier local `file` (relatif au dossier Application Support), jamais d'URL Pronote.
struct CourseDocument: Codable, Hashable, Sendable, Identifiable {
    var id: String
    var name: String
    var mime: String
    var size: Int
    /// `documents/<courseId>/<docId>.<ext>`
    var file: String
    var extractedTitle: String?
    /// Séance Pronote de ce fichier : deux séances peuvent employer le même nom.
    var sourceSessionKey: String? = nil
}

/// Suivi des séances du cahier de textes déjà transformées en cours (ou refusées) : jamais recréées automatiquement.
struct NotebookImport: Codable, Hashable, Sendable {
    enum Status: String, Codable, Sendable { case created, dismissed }
    var status: Status
    var courseId: String?
    /// Instant ISO 8601.
    var at: String
}

enum RevisionStatus: String, Codable, Sendable {
    case pending, completed, overdue
}

struct Revision: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var courseId: String
    var stepIndex: Int
    var stepLabel: String
    var scheduledDate: String
    var completedDate: String?
    var score: Int?
    var status: RevisionStatus
    var phase: Phase
    var adjustedIntervalDays: Int?
    var isEmergencySession: Bool?
    var programmeId: String? = nil
    var courseIds: [String]? = nil
    var rhythmStepId: String? = nil
    var nominalOffsetDays: Int? = nil
    var originRevisionId: String? = nil
    func applies(to id: String) -> Bool { (courseIds ?? [courseId]).contains(id) }
}

struct PronoteEvent: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var subjectName: String
    var matchedSubjectId: String?
    var date: String
    var startTime: String
    var endTime: String
    var room: String?
    var teacher: String?
    var isCancelled: Bool
    var isCourseCreated: Bool?
}

struct AppSettings: Codable, Hashable, Sendable {
    var intervals: [Int]
    var sensitivity: Double
    var emergencyThreshold: Double
    var pronoteIcalUrl: String
    var lastPronoteSync: String?
    var soundEnabled: Bool
    var userName: String
    var userGrade: String
    /// « Créer les cours automatiquement » depuis le cahier de textes (absent = désactivé).
    var notebookAutoCreate: Bool?
    /// `yyyy-MM-dd` : jour d'activation de la création automatique (séances éligibles à partir de ce jour).
    var notebookAutoCreateSince: String?
    var rhythm: RevisionRhythm? = nil
    var adaptiveEnabled: Bool = true

    var autoCreatesCourses: Bool { notebookAutoCreate == true }

    init(intervals: [Int], sensitivity: Double, emergencyThreshold: Double, pronoteIcalUrl: String,
         lastPronoteSync: String? = nil, soundEnabled: Bool, userName: String, userGrade: String,
         notebookAutoCreate: Bool? = nil, notebookAutoCreateSince: String? = nil) {
        self.intervals = intervals
        self.sensitivity = sensitivity
        self.emergencyThreshold = emergencyThreshold
        self.pronoteIcalUrl = pronoteIcalUrl
        self.lastPronoteSync = lastPronoteSync
        self.soundEnabled = soundEnabled
        self.userName = userName
        self.userGrade = userGrade
        self.notebookAutoCreate = notebookAutoCreate
        self.notebookAutoCreateSince = notebookAutoCreateSince
    }

    /// Comme `loadSettings` du web (`{ ...DEFAULT_SETTINGS, ...saved }`) : chaque clé absente reprend la valeur par défaut.
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let defaults = Constants.defaultSettings
        intervals = try container.decodeIfPresent([Int].self, forKey: .intervals) ?? defaults.intervals
        sensitivity = try container.decodeIfPresent(Double.self, forKey: .sensitivity) ?? defaults.sensitivity
        emergencyThreshold = try container.decodeIfPresent(Double.self, forKey: .emergencyThreshold) ?? defaults.emergencyThreshold
        pronoteIcalUrl = try container.decodeIfPresent(String.self, forKey: .pronoteIcalUrl) ?? defaults.pronoteIcalUrl
        lastPronoteSync = try container.decodeIfPresent(String.self, forKey: .lastPronoteSync)
        soundEnabled = try container.decodeIfPresent(Bool.self, forKey: .soundEnabled) ?? defaults.soundEnabled
        userName = try container.decodeIfPresent(String.self, forKey: .userName) ?? defaults.userName
        userGrade = try container.decodeIfPresent(String.self, forKey: .userGrade) ?? defaults.userGrade
        notebookAutoCreate = try container.decodeIfPresent(Bool.self, forKey: .notebookAutoCreate)
        notebookAutoCreateSince = try container.decodeIfPresent(String.self, forKey: .notebookAutoCreateSince)
        rhythm = try container.decodeIfPresent(RevisionRhythm.self, forKey: .rhythm)
        adaptiveEnabled = try container.decodeIfPresent(Bool.self, forKey: .adaptiveEnabled) ?? true
    }
}

/// Document unique de l'app. Un export JSON du web (`exportAllData`) se décode aussi :
/// ses clés `version` et `exportDate` sont ignorées, les clés absentes reprennent les valeurs du web.
struct PersonalHomework: Codable, Equatable, Identifiable, Sendable {
    var id: String
    var subjectId: String
    var description: String
    var due: String
    var done = false
    /// Pièces jointes locales : métadonnées seulement, fichiers dans `PersonalAttachmentStore` (jamais exportés).
    var attachments: [PersonalAttachment] = []

    /// Clé de l'élément dans `AgendaFollowUp.sheetLinks`.
    var linkKey: String { AgendaFollowUp.personalLinkKey(id) }
}

/// Fichier joint par l'élève à un devoir personnel. `fileName` est le nom du fichier dans le stockage privé
/// (`<id>.<ext>`), `name` le nom affiché ; un document lu sans fichier sur l'appareil est présenté comme absent.
struct PersonalAttachment: Codable, Equatable, Hashable, Identifiable, Sendable {
    var id: String
    var name: String
    var fileName: String
}

extension PersonalHomework {
    /// Anciens documents sans `done` ni `attachments` : valeurs par défaut.
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        subjectId = try container.decode(String.self, forKey: .subjectId)
        description = try container.decode(String.self, forKey: .description)
        due = try container.decode(String.self, forKey: .due)
        done = try container.decodeIfPresent(Bool.self, forKey: .done) ?? false
        attachments = try container.decodeIfPresent([PersonalAttachment].self, forKey: .attachments) ?? []
    }
}

struct AgendaFollowUp: Codable, Equatable, Sendable {
    var personal: [PersonalHomework] = []
    var localChecks: [String: Bool] = [:]
    var cached: [String: CachedHomework] = [:]
    var coverage: [String: AgendaCoverage]?
    /// Feuilles C associées à un élément de l'Agenda : clé de l'élément (`pn1:` d'une séance, `agendaKey` d'un devoir
    /// Pronote, `personal:<id>` d'un devoir personnel) → identifiants de cours. Simple lien : aucune feuille modifiée.
    var sheetLinks: [String: [String]] = [:]

    static let personalLinkPrefix = "personal:"
    static func personalLinkKey(_ id: String) -> String { personalLinkPrefix + id }

    /// Identifiants des feuilles encore présentes associées à `key`, dans l'ordre d'association.
    func linkedCourseIds(_ key: String, existing: Set<String>) -> [String] {
        (sheetLinks[key] ?? []).filter(existing.contains)
    }

    /// Remplace les feuilles associées à `key` (doublons retirés, ordre gardé) ; une liste vide retire la clé.
    mutating func setLinks(_ key: String, courseIds: [String]) {
        var seen = Set<String>()
        let unique = courseIds.filter { seen.insert($0).inserted }
        sheetLinks[key] = unique.isEmpty ? nil : unique
    }

    /// Retire les liens vers des cours supprimés ; une clé sans feuille disparaît.
    func pruningLinks(existing: Set<String>) -> AgendaFollowUp {
        var copy = self
        copy.sheetLinks = sheetLinks.compactMapValues { ids in
            let kept = ids.filter(existing.contains)
            return kept.isEmpty ? nil : kept
        }
        return copy
    }
}

extension AgendaFollowUp {
    init(personal: [PersonalHomework]) { self.personal = personal }

    /// Champs ajoutés au fil des versions (`coverage`, `sheetLinks`) ou omis par un autre client : tous facultatifs.
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        personal = try container.decodeIfPresent([PersonalHomework].self, forKey: .personal) ?? []
        localChecks = try container.decodeIfPresent([String: Bool].self, forKey: .localChecks) ?? [:]
        cached = try container.decodeIfPresent([String: CachedHomework].self, forKey: .cached) ?? [:]
        coverage = try container.decodeIfPresent([String: AgendaCoverage].self, forKey: .coverage)
        sheetLinks = try container.decodeIfPresent([String: [String]].self, forKey: .sheetLinks) ?? [:]
    }
}

struct AgendaCoverage: Codable, Equatable, Sendable {
    var from: String
    var to: String
    var observedAt: String

    /// Cherche la première période manquante autour de la fenêtre habituelle de 28 jours.
    static func adjacentAnchor(today: String, coverage: [Self], previous: Bool) -> String? {
        let ranges = coverage.filter { SchoolDay.isValid($0.from) && SchoolDay.isValid($0.to) }
        guard ranges.contains(where: { $0.from <= today && today <= $0.to }) else { return nil }
        var start = today
        var end = today
        if previous {
            for range in ranges.sorted(by: { $0.to > $1.to }) {
                if let adjacent = SchoolDay.adding(-1, to: start), range.from < start && range.to >= adjacent { start = range.from }
            }
            return SchoolDay.adding(-14, to: start)
        }
        for range in ranges.sorted(by: { $0.from < $1.from }) {
            if let adjacent = SchoolDay.adding(1, to: end), range.to > end && range.from <= adjacent { end = range.to }
        }
        return SchoolDay.adding(15, to: end)
    }
}

struct CachedHomework: Codable, Equatable, Identifiable, Sendable {
    var key: String
    var due: String
    var subject: String
    var description: String
    var remoteDone: Bool?
    var observedAt: String
    var documentNames: [String]
    var unavailable = false
    var sourceTag: String? = nil
    var id: String { key }
}

func agendaFingerprint(_ parts: [String]) -> String {
    let input = parts.map { "\($0.utf16.count):\($0)" }.joined()
    return SHA256.hash(data: Data(input.utf8)).map { String(format: "%02x", $0) }.joined()
}

struct AppDocument: Codable, Equatable, Sendable {
    var settings: AppSettings
    var subjects: [Subject]
    var courses: [Course]
    var revisions: [Revision]
    var pronoteEvents: [PronoteEvent]
    var initialized: Bool
    /// Séances du cahier de textes déjà importées ou refusées, par `sessionKey`.
    var notebookImports: [String: NotebookImport] = [:]
    var programmes: [RevisionProgramme] = []
    var schemaVersion: Int = 1
    var streakState: StreakState? = nil
    var todayWidgetVisit: TodayWidgetVisit? = nil
    var agendaFollowUp: [String: AgendaFollowUp] = [:]

    private enum CodingKeys: String, CodingKey {
        case settings, subjects, courses, revisions, pronoteEvents, initialized, notebookImports, programmes, schemaVersion, streakState, todayWidgetVisit, agendaFollowUp
    }

    init(settings: AppSettings, subjects: [Subject], courses: [Course], revisions: [Revision], pronoteEvents: [PronoteEvent], initialized: Bool,
         notebookImports: [String: NotebookImport] = [:]) {
        self.settings = settings
        self.subjects = subjects
        self.courses = courses
        self.revisions = revisions
        self.pronoteEvents = pronoteEvents
        self.initialized = initialized
        self.notebookImports = notebookImports
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        settings = try container.decodeIfPresent(AppSettings.self, forKey: .settings) ?? Constants.defaultSettings
        subjects = try container.decodeIfPresent([Subject].self, forKey: .subjects) ?? Constants.defaultSubjects
        courses = try container.decodeIfPresent([Course].self, forKey: .courses) ?? []
        revisions = try container.decodeIfPresent([Revision].self, forKey: .revisions) ?? []
        pronoteEvents = try container.decodeIfPresent([PronoteEvent].self, forKey: .pronoteEvents) ?? []
        // Un fichier existant contient des données : il est considéré comme initialisé.
        initialized = try container.decodeIfPresent(Bool.self, forKey: .initialized) ?? true
        notebookImports = (try? container.decodeIfPresent([String: NotebookImport].self, forKey: .notebookImports)) ?? [:]
        programmes = try container.decodeIfPresent([RevisionProgramme].self, forKey: .programmes) ?? []
        // Un journal illisible ou incohérent ne doit pas coûter tout le document : un nouveau suivi démarre à la prochaine ouverture.
        streakState = (try? container.decodeIfPresent(StreakState.self, forKey: .streakState)) ?? nil
        if let streakState, (try? RevisionStreak.validate(streakState)) == nil { self.streakState = nil }
        todayWidgetVisit = try? container.decodeIfPresent(TodayWidgetVisit.self, forKey: .todayWidgetVisit)
        agendaFollowUp = (try? container.decodeIfPresent([String: AgendaFollowUp].self, forKey: .agendaFollowUp)) ?? [:]
        schemaVersion = try container.decodeIfPresent(Int.self, forKey: .schemaVersion) ?? 1
        guard (1...3).contains(schemaVersion) else { throw DecodingError.dataCorruptedError(forKey: .schemaVersion, in: container, debugDescription: "Cette sauvegarde nécessite une version plus récente de J-Method.") }
    }

    /// `notebookImports` n'est écrit que s'il contient des séances (fichier identique à celui du web sinon).
    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(settings, forKey: .settings)
        try container.encode(subjects, forKey: .subjects)
        try container.encode(courses, forKey: .courses)
        try container.encode(revisions, forKey: .revisions)
        try container.encode(pronoteEvents, forKey: .pronoteEvents)
        try container.encode(initialized, forKey: .initialized)
        if !notebookImports.isEmpty { try container.encode(notebookImports, forKey: .notebookImports) }
        if !programmes.isEmpty { try container.encode(programmes, forKey: .programmes) }
        if schemaVersion > 1 { try container.encode(schemaVersion, forKey: .schemaVersion) }
        try container.encodeIfPresent(streakState, forKey: .streakState)
        try container.encodeIfPresent(todayWidgetVisit, forKey: .todayWidgetVisit)
        if !agendaFollowUp.isEmpty { try container.encode(agendaFollowUp, forKey: .agendaFollowUp) }
    }
}
