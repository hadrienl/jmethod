import Foundation

enum SchoolGradeRules {
    private static func unbox(_ value: Any?) -> Any? { if let object = value as? [String: Any], let v = object["V"] { return v }; return value }
    static func list(_ value: Any?) -> [[String: Any]] { (unbox(value) as? [Any] ?? []).compactMap { $0 as? [String: Any] } }
    static func number(_ value: Any?) -> Double? {
        guard let raw = unbox(value), !(raw is NSNull) else { return nil }
        if let n = raw as? NSNumber, CFGetTypeID(n) == CFBooleanGetTypeID() { return nil }
        guard let n = Double(String(describing: raw).replacingOccurrences(of: ",", with: ".").trimmingCharacters(in: .whitespaces)), n.isFinite, n >= 0 else { return nil }; return n
    }
    private static func date(_ value: Any?) -> String? { guard let raw = unbox(value) as? String else { return nil }; let parts = String(raw.prefix(10)).split(separator: "/"); guard parts.count == 3 else { return nil }; let day = "\(parts[2])-\(parts[1])-\(parts[0])"; return SchoolDay.isValid(day) ? day : nil }
    static func period(general: [String: Any], resource: [String: Any], today: String) -> [String: Any]? {
        let periods = list(general["ListePeriodes"])
        let tab = list(resource["listeOngletsPourPeriodes"]).first { ProtocolJSON.integer($0["G"]) == 198 }
        let preferred = (unbox(tab?["periodeParDefaut"]) as? [String: Any]).map { ProtocolJSON.string($0["N"]) }
        return periods.first { ProtocolJSON.string($0["N"]) == preferred }
            ?? periods.first { p in guard let start = date(p["dateDebut"]), let end = date(p["dateFin"]) else { return false }; return start <= today && end >= today }
            ?? periods.filter { date($0["dateDebut"]).map { $0 <= today } ?? false }.max { (date($0["dateDebut"]) ?? "") < (date($1["dateDebut"]) ?? "") }
    }
    static func parse(_ data: [String: Any], period: [String: Any], readAt: String) throws -> SchoolGrades {
        guard data["listeDevoirs"] != nil || data["listeServices"] != nil || data["moyGenerale"] != nil else { throw PronoteFailure.invalid("grades-unavailable", "Les notes ne sont pas disponibles pour ce compte.") }
        for key in ["listeDevoirs", "listeServices"] where data[key] != nil {
            guard unbox(data[key]) is [Any] else { throw PronoteFailure.invalid("grades-unavailable", "La réponse des notes est incomplète.") }
        }
        var seen = Set<String>()
        let marks: [SchoolMark] = list(data["listeDevoirs"]).compactMap { row in
            let id = ProtocolJSON.string(row["N"])
            let subject = (unbox(row["service"]) as? [String: Any]).map { ProtocolJSON.string($0["L"]) } ?? ""
            guard !id.isEmpty, !subject.isEmpty, seen.insert(id).inserted else { return nil }
            let out = number(row["bareme"]).flatMap { $0 > 0 ? $0 : nil }
            let value = number(row["note"]).flatMap { n in out.map { _ in n } }
            return SchoolMark(id: id, subject: subject, date: date(row["date"]) ?? "", value: value, outOf: out, coefficient: number(row["coefficient"]), description: ProtocolJSON.string(row["commentaire"]), bonus: row["estBonus"] as? Bool ?? false, optional: row["estFacultatif"] as? Bool ?? false)
        }
        let subjects: [SchoolSubjectAverage] = list(data["listeServices"]).compactMap { row in
            let name = ProtocolJSON.string(row["L"]); guard !name.isEmpty else { return nil }
            let denominator = number(row["baremeMoyEleve"]).flatMap { $0 > 0 ? $0 : nil }
            let value = number(row["moyEleve"]).flatMap { n in denominator.map { n * 20 / $0 } }
            return SchoolSubjectAverage(id: ProtocolJSON.string(row["N"]), subject: name, value: value)
        }
        return SchoolGrades(periodId: ProtocolJSON.string(period["N"]), period: ProtocolJSON.string(period["L"]), readAt: readAt, average: number(data["moyGenerale"]).map { value in number(data["baremeMoyGenerale"]).flatMap { $0 > 0 && $0 != 20 ? value * 20 / $0 : nil } ?? value }, marks: marks, subjects: subjects)
    }
}
