package fr.jmethod.app.pronote

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets.UTF_8
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Commune trouvée par le géocodage IGN (`school-directory.md`, « Ville »). */
data class City(val name: String, val postcode: String, val department: String, val lat: Double, val lon: Double) {
    /** `Nom · code postal · département`, parties vides omises. */
    val label: String get() = listOf(name, postcode, department).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Établissement de l’annuaire Index Education ; [root] est `null` si l’adresse n’est pas prise en charge. */
data class School(
    val name: String,
    val postcode: String,
    val root: String?,
    val distanceMeters: Double,
    val distanceLabel: String,
) {
    val supported: Boolean get() = root != null
    /** Ligne secondaire : « 75012 · 1,2 km ». */
    val detail: String get() = listOf(postcode, distanceLabel).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Infos de l’instance (`infoMobileApp.json`) ; `ent == null` : inconnu. [casToken] n’est jamais enregistré ni journalisé. */
data class SchoolInfo(
    val name: String?,
    val ent: Boolean?,
    val casToken: String?,
    val student: Boolean,
    val parent: Boolean,
) {
    override fun toString(): String = "SchoolInfo(name=$name, ent=$ent, casToken=<masqué>, student=$student, parent=$parent)"

    companion object {
        /** Réponse illisible ou injoignable : établissement utilisable, ENT inconnu, deux espaces. */
        val UNKNOWN = SchoolInfo(null, null, null, student = true, parent = true)
    }
}

/**
 * Règles de la recherche d’établissement (`native/shared/school-directory.md`), sans réseau :
 * nom affiché, racine Pronote, distance, corps de `geoloc.php` et lecture des réponses.
 * Rejouées par `school-directory-vectors.json`.
 */
object SchoolDirectory {
    const val CITY_URL = "https://data.geopf.fr/geocodage/search"
    const val GEOLOC_URL = "https://www.index-education.com/swie/geoloc.php"
    /** Identifiant de l’application officielle, attendu par `infoMobileApp.json`. */
    const val INFO_ID = "0D264427-EEFC-4810-A9E9-346942A862A4"
    const val MAX_CITY_BYTES = 512 * 1024
    const val MAX_GEOLOC_BYTES = 2 * 1024 * 1024
    const val MAX_INFO_BYTES = 256 * 1024
    const val MAX_ENTRIES = 3000
    const val MAX_CITIES = 10
    const val TIMEOUT_MILLIS = 15_000
    /** Délai après la dernière frappe et longueur minimale (espaces ignorés). */
    const val DEBOUNCE_MILLIS = 350L
    const val MIN_QUERY = 3

    private const val EARTH_RADIUS_KM = 6371.0
    private val small = setOf("de", "du", "des", "la", "le", "les", "et", "en", "sur", "sous", "aux", "au", "à")
    private val roman = Regex("^(?:I|II|III|IV|V|VI|VII|VIII|IX|X|XI|XII|XIII|XIV|XV|XVI|XVII|XVIII|XIX|XX)$")
    private val accented = mapOf("college" to "collège", "lycee" to "lycée", "ecole" to "école")
    private val pages = setOf("eleve.html", "parent.html", "mobile.eleve.html", "mobile.parent.html")
    private val separators = setOf("-", ".", "'", "’")
    private val hostPattern = Regex("^[a-z0-9-]+\\.index-education\\.net$")
    private val urlPattern = Regex("^(https?)://([^/?#]+)([^?#]*)", RegexOption.IGNORE_CASE)

    /** Minuscules sans accents (tri, filtre). */
    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase()

    private fun cap(segment: String) = if (segment.isEmpty()) segment else segment.substring(0, 1).uppercase() + segment.substring(1)

    /** Nom en casse de phrase (« COLLEGE JEAN MOULIN » → « Collège Jean Moulin »), inchangé s’il a des minuscules. */
    fun displayName(raw: String): String {
        val name = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (name.any { it.isLowerCase() }) return name
        return name.split(" ").mapIndexed { index, word ->
            if (roman.matches(word)) return@mapIndexed word
            var lower = word.lowercase()
            accented[fold(lower)]?.let { lower = it }
            if (index > 0 && lower in small) return@mapIndexed lower
            val parts = splitKeeping(lower)
            parts.mapIndexed { i, part ->
                when {
                    part in separators -> part
                    index > 0 && i == 0 && part in setOf("d", "l") && parts.getOrNull(1).let { it == "'" || it == "’" } -> part
                    else -> cap(part)
                }
            }.joinToString("")
        }.joinToString(" ")
    }

    /** Découpe sur `- . ' ’` en gardant les séparateurs (comme `re.split` avec groupe). */
    private fun splitKeeping(text: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (c in text) {
            if (c.toString() in separators) {
                out += current.toString()
                current.clear()
                out += c.toString()
            } else {
                current.append(c)
            }
        }
        out += current.toString()
        return out
    }

    /** Racine `https://<hôte>/<chemin>` sans barre finale, ou `null` si l’adresse n’est pas prise en charge. */
    fun schoolRoot(rawUrl: String): String? {
        val match = urlPattern.find(rawUrl.trim()) ?: return null
        val host = match.groupValues[2].filterNot { it.isWhitespace() }.lowercase()
        if (!hostPattern.matches(host)) return null
        var path = match.groupValues[3].filterNot { it.isWhitespace() }
        val trimmed = path.trimEnd('/')
        val last = if (path.trim('/').isEmpty()) "" else trimmed.substringAfterLast('/').lowercase()
        if (last.endsWith(".html")) {
            if (last !in pages) return null
            path = trimmed.dropLast(last.length)
        }
        path = path.trimEnd('/')
        if (path.isEmpty()) path = "/pronote"
        return "https://$host$path"
    }

    /** Distance haversine en mètres (rayon terrestre 6 371 km). */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        fun rad(value: Double) = Math.toRadians(value)
        val a = sin(rad(lat2 - lat1) / 2).let { it * it } + cos(rad(lat1)) * cos(rad(lat2)) * sin(rad(lon2 - lon1) / 2).let { it * it }
        return 2 * EARTH_RADIUS_KM * 1000 * asin(sqrt(a))
    }

    /** `< 1 km`, `1,1 km` … `9,9 km`, puis kilomètres entiers. */
    fun distanceLabel(meters: Double): String {
        val km = meters / 1000
        if (km < 1) return "< 1 km"
        val tenths = BigDecimal(km).setScale(1, RoundingMode.HALF_EVEN)
        if (tenths < BigDecimal.TEN) return tenths.toPlainString().replace('.', ',') + " km"
        return BigDecimal(km).setScale(0, RoundingMode.HALF_EVEN).toPlainString() + " km"
    }

    /** Coordonnée arrondie au centième (moitié loin de zéro), deux décimales et un point. */
    fun rounded(value: Double): String {
        val q = floor(abs(value) * 100 + 0.5) / 100
        val text = BigDecimal(q).setScale(2, RoundingMode.HALF_EVEN).toPlainString()
        return if (value < 0 && q != 0.0) "-$text" else text
    }

    /** Encodage en composant d’URL : tout sauf lettres, chiffres et `-_.~`. */
    fun percentEncode(text: String): String = buildString {
        for (byte in text.toByteArray(UTF_8)) {
            val c = byte.toInt() and 0xFF
            val unreserved = c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c in "-_.~".map { it.code }
            if (unreserved) append(c.toChar()) else append('%').append("%02X".format(c))
        }
    }

    /** Corps de `geoloc.php` : seule la position arrondie quitte l’appareil. */
    fun geolocBody(lat: Double, lon: Double): String =
        "data=" + percentEncode("{\"nomFonction\":\"geoLoc\",\"lat\":\"${rounded(lat)}\",\"long\":\"${rounded(lon)}\"}")

    fun cityUrl(query: String): String =
        "$CITY_URL?q=${percentEncode(query.trim())}&index=address&type=municipality&limit=$MAX_CITIES"

    fun infoUrl(root: String): String = "$root/infoMobileApp.json?id=$INFO_ID"

    /** Requête assez longue pour lancer la recherche de ville. */
    fun isSearchable(query: String): Boolean = query.count { !it.isWhitespace() } >= MIN_QUERY

    private fun number(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
        else -> null
    }?.takeIf { it.isFinite() }

    private fun parseJson(raw: String): Any? = try {
        JSONTokener(raw).nextValue()
    } catch (_: Exception) {
        null
    }

    /** Établissements triés par distance puis par nom ; erreur si la réponse n’est ni `{}` ni un tableau. */
    fun parseGeoloc(raw: String, lat: Double, lon: Double): List<School> {
        val data = parseJson(raw)
        if (data is JSONObject && data.length() == 0) return emptyList()
        if (data !is JSONArray) throw PronoteException("directory", SEARCH_FAILED)
        val best = LinkedHashMap<String, School>()
        for (i in 0 until minOf(data.length(), MAX_ENTRIES)) {
            val item = data.opt(i) as? JSONObject ?: continue
            val url = item.opt("url") as? String ?: continue
            val name = item.opt("nomEtab") as? String ?: continue
            if (name.isBlank()) continue
            val schoolLat = number(item.opt("lat")) ?: continue
            val schoolLon = number(item.opt("long")) ?: continue
            val root = schoolRoot(url)
            val meters = distanceMeters(lat, lon, schoolLat, schoolLon)
            val postcode = item.opt("cp").let { if (it == null || it == JSONObject.NULL || it == "" || it == false) "" else it.toString().trim() }
            val entry = School(displayName(name), postcode, root, meters, distanceLabel(meters))
            val key = root ?: ("unsupported:" + url.trim().lowercase())
            val previous = best[key]
            if (previous == null || meters < previous.distanceMeters) best[key] = entry
        }
        return best.values.sortedWith(compareBy<School> { it.distanceMeters }.thenBy { fold(it.name) })
    }

    /** Communes (10 au plus) ; une entrée sans nom ou sans position est ignorée. */
    fun parseCities(raw: String): List<City> {
        val data = parseJson(raw) as? JSONObject ?: throw PronoteException("directory", SEARCH_FAILED)
        val features = data.optJSONArray("features") ?: return emptyList()
        val cities = mutableListOf<City>()
        for (i in 0 until minOf(features.length(), MAX_CITIES)) {
            val feature = features.opt(i) as? JSONObject ?: continue
            val props = feature.optJSONObject("properties") ?: JSONObject()
            val coords = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: JSONArray()
            val name = props.opt("name") as? String
            if (coords.length() < 2 || name.isNullOrEmpty()) continue
            val lon = number(coords.opt(0)) ?: continue
            val lat = number(coords.opt(1)) ?: continue
            val context = props.opt("context").let { if (it == null || it == JSONObject.NULL) "" else it.toString() }.split(",").map { it.trim() }
            val postcode = props.opt("postcode").let { if (it == null || it == JSONObject.NULL || it == "") "" else it.toString() }
            cities += City(name, postcode, context.getOrNull(1).orEmpty(), lat, lon)
        }
        return cities
    }

    /** Infos de l’instance, ou `null` si la réponse est illisible (HTML de maintenance…). */
    fun parseInfo(raw: String): SchoolInfo? {
        val data = parseJson(raw) as? JSONObject ?: return null
        val cas = data.opt("CAS") as? JSONObject
        val spaces = data.opt("espaces") as? JSONArray
        fun has(page: String, kind: Int): Boolean {
            if (spaces == null) return true
            return (0 until spaces.length()).any { i ->
                val space = spaces.opt(i) as? JSONObject ?: return@any false
                val url = space.opt("URL").let { if (it == null || it == JSONObject.NULL) "" else it.toString() }
                url.lowercase() == page || (space.opt("genreEspace") as? Number)?.toDouble() == kind.toDouble()
            }
        }
        val name = (data.opt("nomEtab") as? String)?.takeIf { it.isNotBlank() }?.let(::displayName)
        val token = (cas?.opt("jetonCAS") as? String)?.takeIf { it.isNotEmpty() }
        return SchoolInfo(
            name = name,
            ent = cas?.opt("actif") as? Boolean,
            casToken = token,
            student = has("mobile.eleve.html", 6),
            parent = has("mobile.parent.html", 7),
        )
    }

    /** Filtre local : chaque mot tapé, replié, apparaît dans le nom affiché replié. */
    fun matches(name: String, filter: String): Boolean {
        val words = fold(filter).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val folded = fold(name)
        return words.all { it in folded }
    }

    const val SEARCH_FAILED = "La recherche n’a pas abouti. Vérifie ta connexion et réessaie."
}

/** Requêtes de l’annuaire, bornées en taille ; jamais de cookie ni de journalisation. */
fun interface DirectoryTransport {
    fun request(method: String, url: String, body: String?, headers: Map<String, String>, maxBytes: Int): HttpResult
}

/** HTTPS natif sans redirection ni cookie, 15 s au plus par requête, réponse lue dans la limite. */
class NativeDirectoryTransport : DirectoryTransport {
    override fun request(method: String, url: String, body: String?, headers: Map<String, String>, maxBytes: Int): HttpResult {
        if (!url.startsWith("https://")) throw IOException("https")
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            throw IOException("url")
        }
        val deadline = System.nanoTime() + SchoolDirectory.TIMEOUT_MILLIS * 1_000_000L
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = method
            connection.connectTimeout = SchoolDirectory.TIMEOUT_MILLIS
            connection.readTimeout = SchoolDirectory.TIMEOUT_MILLIS
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(UTF_8)) }
            }
            val status = connection.responseCode
            if (status !in 200..299) return HttpResult(status, emptyMap(), "")
            val text = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (out.size() + read > maxBytes) throw PronoteException("size", SchoolDirectory.SEARCH_FAILED)
                    if (System.nanoTime() > deadline) throw IOException("timeout")
                    out.write(buffer, 0, read)
                }
                out.toString("UTF-8")
            }
            return HttpResult(status, emptyMap(), text)
        } catch (error: PronoteException) {
            throw error
        } catch (_: Exception) {
            // Aucun détail : le message d’une exception réseau peut contenir l’adresse ou la position.
            throw IOException("directory")
        } finally {
            connection.disconnect()
        }
    }
}

/** Accès réseau de l’annuaire : géocodage IGN, `geoloc.php`, `infoMobileApp.json`. Appels bloquants. */
class SchoolDirectoryClient(private val transport: DirectoryTransport = NativeDirectoryTransport()) {
    private fun body(result: HttpResult): String {
        if (result.status !in 200..299) throw PronoteException("directory", SchoolDirectory.SEARCH_FAILED)
        return result.body
    }

    fun cities(query: String): List<City> {
        if (!SchoolDirectory.isSearchable(query)) return emptyList()
        val result = transport.request("GET", SchoolDirectory.cityUrl(query), null, mapOf("Accept" to "application/json"), SchoolDirectory.MAX_CITY_BYTES)
        return SchoolDirectory.parseCities(body(result))
    }

    /** Établissements autour de la position (non arrondie pour les distances, arrondie dans la requête). */
    fun schoolsAround(lat: Double, lon: Double): List<School> {
        val result = transport.request(
            "POST", SchoolDirectory.GEOLOC_URL, SchoolDirectory.geolocBody(lat, lon),
            mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"), SchoolDirectory.MAX_GEOLOC_BYTES,
        )
        return SchoolDirectory.parseGeoloc(body(result), lat, lon)
    }

    /**
     * Infos de l’établissement de racine [root] (validée : https, `*.index-education.net`).
     * Réponse illisible : [SchoolInfo.UNKNOWN] ; erreur réseau : exception.
     */
    fun info(root: String): SchoolInfo {
        if (SchoolDirectory.schoolRoot(root) != root) throw PronoteException("url", "Adresse d’établissement non prise en charge.")
        val result = transport.request("GET", SchoolDirectory.infoUrl(root), null, mapOf("Accept" to "application/json"), SchoolDirectory.MAX_INFO_BYTES)
        if (result.status !in 200..299) return SchoolInfo.UNKNOWN
        return SchoolDirectory.parseInfo(result.body) ?: SchoolInfo.UNKNOWN
    }
}
