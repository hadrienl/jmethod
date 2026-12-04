"""Référence des règles de native/shared/school-directory.md : génère school-directory-vectors.json (données synthétiques)."""
import json, math, re, unicodedata
from pathlib import Path
from urllib.parse import quote

R_KM = 6371.0
SMALL = {"de", "du", "des", "la", "le", "les", "et", "en", "sur", "sous", "aux", "au", "à"}
ROMAN = re.compile(r"^(?:I|II|III|IV|V|VI|VII|VIII|IX|X|XI|XII|XIII|XIV|XV|XVI|XVII|XVIII|XIX|XX)$")
ACCENTED = {"college": "collège", "lycee": "lycée", "ecole": "école"}
PAGES = {"eleve.html", "parent.html", "mobile.eleve.html", "mobile.parent.html"}


def fold(text):
    return "".join(c for c in unicodedata.normalize("NFD", text) if unicodedata.category(c) != "Mn").lower()


def cap(segment):
    return segment[:1].upper() + segment[1:] if segment else segment


def display_name(raw):
    name = " ".join(raw.split())
    if any(c.islower() for c in name):
        return name
    words = []
    for index, word in enumerate(name.split(" ")):
        if ROMAN.match(word):
            words.append(word)
            continue
        lower = word.lower()
        if fold(lower) in ACCENTED:
            lower = ACCENTED[fold(lower)]
        if index > 0 and lower in SMALL:
            words.append(lower)
            continue
        # d' et l' restent en minuscules hors premier mot ; chaque segment séparé par - . ' ’ prend une majuscule.
        parts = re.split(r"([-.'’])", lower)
        out = []
        for i, part in enumerate(parts):
            if part in "-.'’" and part:
                out.append(part)
                continue
            is_elision = i + 1 < len(parts) and parts[i + 1] in ("'", "’") and part in ("d", "l")
            out.append(part if (is_elision and index > 0 and i == 0) else cap(part))
        words.append("".join(out))
    return " ".join(words)


def school_root(raw_url):
    """Racine `https://<hôte>/<chemin>` sans barre finale, ou None si l'adresse n'est pas prise en charge."""
    text = raw_url.strip()
    m = re.match(r"^(https?)://([^/?#]+)([^?#]*)", text, re.I)
    if not m:
        return None
    host = re.sub(r"\s+", "", m.group(2)).lower()
    if not re.match(r"^[a-z0-9-]+\.index-education\.net$", host):
        return None
    path = re.sub(r"\s+", "", m.group(3))
    last = path.rstrip("/").split("/")[-1].lower() if path.strip("/") else ""
    if last.endswith(".html"):
        if last not in PAGES:
            return None
        path = path.rstrip("/")[: -len(last)]
    path = path.rstrip("/")
    if not path:
        path = "/pronote"
    return "https://" + host + path


def distance_m(lat1, lon1, lat2, lon2):
    p = math.radians
    a = math.sin(p(lat2 - lat1) / 2) ** 2 + math.cos(p(lat1)) * math.cos(p(lat2)) * math.sin(p(lon2 - lon1) / 2) ** 2
    return 2 * R_KM * 1000 * math.asin(math.sqrt(a))


def distance_label(meters):
    km = meters / 1000
    if km < 1:
        return "< 1 km"
    tenths = "%.1f" % km
    if float(tenths) < 10:
        return tenths.replace(".", ",") + " km"
    return "%d km" % round(km)


def round2(value):
    # Arrondi au centième, moitié loin de zéro, toujours deux décimales et un point.
    q = math.floor(abs(value) * 100 + 0.5) / 100
    return ("-" if value < 0 and q != 0 else "") + "%.2f" % q


def geoloc_body(lat, lon):
    payload = '{"nomFonction":"geoLoc","lat":"%s","long":"%s"}' % (round2(lat), round2(lon))
    return "data=" + quote(payload, safe="")


def parse_geoloc(raw, lat, lon):
    data = json.loads(raw)
    if isinstance(data, dict) and not data:
        return []
    if not isinstance(data, list):
        raise ValueError("geoloc: tableau attendu")
    best = {}
    for item in data[:3000]:
        if not isinstance(item, dict):
            continue
        url, name = item.get("url"), item.get("nomEtab")
        try:
            la, lo = float(item.get("lat")), float(item.get("long"))
        except (TypeError, ValueError):
            continue
        if not isinstance(url, str) or not isinstance(name, str) or not name.strip():
            continue
        root = school_root(url)
        meters = distance_m(lat, lon, la, lo)
        entry = {
            "name": display_name(name),
            "postcode": str(item.get("cp") or "").strip(),
            "root": root,
            "supported": root is not None,
            "distanceMeters": round(meters),
            "distanceLabel": distance_label(meters),
        }
        key = root or ("unsupported:" + url.strip().lower())
        if key not in best or meters < best[key]["_m"]:
            entry["_m"] = meters
            best[key] = entry
    result = sorted(best.values(), key=lambda e: (e["_m"], fold(e["name"])))
    for e in result:
        del e["_m"]
    return result


def parse_cities(raw):
    data = json.loads(raw)
    cities = []
    for f in data.get("features", [])[:10]:
        props, geo = f.get("properties") or {}, f.get("geometry") or {}
        coords = geo.get("coordinates") or []
        if len(coords) < 2 or not props.get("name"):
            continue
        context = [part.strip() for part in str(props.get("context") or "").split(",")]
        cities.append({
            "name": props["name"],
            "postcode": str(props.get("postcode") or ""),
            "department": context[1] if len(context) > 1 else "",
            "lat": coords[1],
            "lon": coords[0],
        })
    return cities


def parse_info(raw):
    try:
        data = json.loads(raw)
    except ValueError:
        return None
    if not isinstance(data, dict):
        return None
    cas = data.get("CAS") if isinstance(data.get("CAS"), dict) else None
    spaces = data.get("espaces") if isinstance(data.get("espaces"), list) else None
    def has(page, kind):
        if spaces is None:
            return True
        return any(isinstance(s, dict) and (str(s.get("URL", "")).lower() == page or s.get("genreEspace") == kind) for s in spaces)
    token = cas.get("jetonCAS") if cas else None
    return {
        "name": display_name(data["nomEtab"]) if isinstance(data.get("nomEtab"), str) and data["nomEtab"].strip() else None,
        "ent": (cas.get("actif") is True) if cas and isinstance(cas.get("actif"), bool) else None,
        "casToken": token if isinstance(token, str) and token else None,
        "student": has("mobile.eleve.html", 6),
        "parent": has("mobile.parent.html", 7),
    }


def main():
    out = Path(__file__).with_name("school-directory-vectors.json")
    names = ["COLLEGE JEAN-BAPTISTE DE LA SALLE", "LYCEE D'ALEMBERT", "LYCÉE POLYVALENT LOUIS XIV", "COLLEGE J.B. CLEMENT",
             "Collège  des Exemples", "ECOLE ET COLLEGE SAINT-EXEMPLE", "LYCEE  GENERAL ET TECHNOLOGIQUE DU PARC"]
    origin = (48.8566, 2.3522)
    rows = [
        {"url": "https://9990001X.index-education.net/pronote", "nomEtab": "COLLEGE DES TILLEULS", "lat": "48.860000001", "long": "2.360000002", "cp": "75004"},
        {"url": "https://9990002Y.index-education.net/pronote/", "nomEtab": "LYCEE D'EXEMPLE", "lat": "48.900000000", "long": "2.300000000", "cp": "75017"},
        {"url": "https://9990003z-1.index-education.net/ProNote/", "nomEtab": "COLLEGE ANNE FRANK", "lat": "48.800000000", "long": "2.400000000", "cp": "94200"},
        {"url": "https://9990004a.index-education.net/9990004a/pronoteprimaire", "nomEtab": "ECOLE DU CENTRE", "lat": "48.856700000", "long": "2.352300000", "cp": "75001"},
        {"url": "https://9990005b.index-education.net/pronote/API/portail.html", "nomEtab": "LYCEE DU PORTAIL", "lat": "48.870000000", "long": "2.340000000", "cp": "75009"},
        {"url": "http://sco.lycee-exemple.ac-exemple.fr/pronote/", "nomEtab": "LYCEE ACADEMIQUE", "lat": "48.850000000", "long": "2.370000000", "cp": "75011"},  # NOSONAR : adresse refusée, cas de test
        {"url": "https://9990006 c.index-education.net/pronote", "nomEtab": "COLLEGE AVEC ESPACE", "lat": "48.880000000", "long": "2.330000000", "cp": "75018"},
        {"url": "http://9990007d.index-education.net/pronote", "nomEtab": "COLLEGE EN HTTP", "lat": "48.840000000", "long": "2.320000000", "cp": "75014"},  # NOSONAR : adresse refusée, cas de test
        {"url": "https://9990001x.index-education.net/pronote/eleve.html", "nomEtab": "COLLEGE DES TILLEULS", "lat": "48.990000000", "long": "2.390000000", "cp": "75004"},
        {"url": "https://9990008e.index-education.net/pronote", "nomEtab": "COLLEGE SANS POSITION", "lat": "", "long": "2.3", "cp": "75010"},
        {"url": "https://9990009f.index-education.net/pronote", "nomEtab": "COLLEGE AMPERE", "lat": "48.860000001", "long": "2.360000002", "cp": "75004"},
    ]
    raw = json.dumps(rows, ensure_ascii=False).replace("/", "\\/")
    vectors = {
        "comment": "Données synthétiques (aucun établissement réel). Règles : native/shared/school-directory.md. Distances en mètres, tolérance 1.",
        "displayNames": [{"input": n, "expected": display_name(n)} for n in names],
        "roots": [{"input": r["url"], "expected": school_root(r["url"])} for r in rows] + [
            {"input": "https://9990010g.index-education.net", "expected": school_root("https://9990010g.index-education.net")},
            {"input": "https://9990010g.index-education.net/pronote/mobile.parent.html?fd=1", "expected": school_root("https://9990010g.index-education.net/pronote/mobile.parent.html?fd=1")},
            {"input": "ftp://9990010g.index-education.net/pronote", "expected": None},  # NOSONAR : adresse refusée, cas de test
        ],
        "distanceLabels": [{"meters": m, "expected": distance_label(m)} for m in [0, 999, 1000, 1049, 1060, 9940, 9960, 12400, 19999]],
        "geolocRequest": [
            {"lat": la, "lon": lo, "body": geoloc_body(la, lo)} for la, lo in [(48.8566, 2.3522), (43.6045, 1.444), (-21.115141, 55.536384), (45.0051, -0.004)]
        ],
        "geolocResponses": [
            {"origin": {"lat": origin[0], "lon": origin[1]}, "raw": raw, "expected": parse_geoloc(raw, *origin)},
            {"origin": {"lat": origin[0], "lon": origin[1]}, "raw": "{}", "expected": []},
            {"origin": {"lat": origin[0], "lon": origin[1]}, "raw": "[]", "expected": []},
        ],
        "geolocInvalid": ["{\"Erreur\":1}", "\"texte\"", "<html></html>"],
    }
    cities_raw = json.dumps({"type": "FeatureCollection", "features": [
        {"type": "Feature", "geometry": {"type": "Point", "coordinates": [2.3522, 48.8566]}, "properties": {"label": "Exempleville", "name": "Exempleville", "postcode": "99001", "context": "99, Département d'Exemple, Région d'Exemple", "type": "municipality"}},
        {"type": "Feature", "geometry": {"type": "Point", "coordinates": [1.444, 43.6045]}, "properties": {"label": "Exempleville-sur-Mer", "name": "Exempleville-sur-Mer", "postcode": "99100", "context": "99, Département d'Exemple", "type": "municipality"}},
        {"type": "Feature", "geometry": {"type": "Point", "coordinates": []}, "properties": {"name": "Sans position", "postcode": "99200"}},
    ]}, ensure_ascii=False)
    vectors["cities"] = [{"raw": cities_raw, "expected": parse_cities(cities_raw)}]
    infos = [
        {"nomEtab": "COLLEGE DES TILLEULS", "version": [2026, 2, 9], "CAS": {"actif": True, "casURL": "https://cas.ent-exemple.invalid/cas", "jetonCAS": "SYNTHETIQUE0123456789ABCDEF"},
         "espaces": [{"nom": "Espace Parents", "URL": "mobile.parent.html", "genreEspace": 7}, {"nom": "Espace Élèves", "URL": "mobile.eleve.html", "genreEspace": 6, "protocole": "daCAS"}]},
        {"nomEtab": "SITE D'EXEMPLE", "version": [2026, 2, 9], "CAS": {"actif": False, "casURL": ""},
         "espaces": [{"nom": "Espace Élèves", "URL": "mobile.eleve.html", "genreEspace": 6}]},
        {"nomEtab": "LYCEE SANS ESPACES", "CAS": {"actif": True, "casURL": "https://cas.ent-exemple.invalid/cas"}},
        {"version": [2026, 2, 9]},
    ]
    vectors["instanceInfo"] = [{"raw": json.dumps(i, ensure_ascii=False), "expected": parse_info(json.dumps(i))} for i in infos] + [
        {"raw": "<html>maintenance</html>", "expected": None},
    ]
    out.write_text(json.dumps(vectors, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
