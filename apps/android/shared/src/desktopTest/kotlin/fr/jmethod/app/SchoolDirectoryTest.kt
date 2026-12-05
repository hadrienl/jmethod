package fr.jmethod.app

import fr.jmethod.app.pronote.AccountType
import fr.jmethod.app.pronote.City
import fr.jmethod.app.pronote.HttpResult
import fr.jmethod.app.pronote.PronoteException
import fr.jmethod.app.pronote.PronotePolicy
import fr.jmethod.app.pronote.SchoolDirectory
import fr.jmethod.app.pronote.SchoolDirectoryClient
import fr.jmethod.app.pronote.SchoolInfo
import fr.jmethod.app.pronote.SchoolPicker
import fr.jmethod.app.pronote.SchoolStep
import fr.jmethod.app.pronote.ApproximatePosition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

/** Recherche d’établissement : vecteurs partagés (`native/shared/school-directory-vectors.json`), client et écran. */
class SchoolDirectoryTest {
    private val vectors by lazy {
        JSONObject(javaClass.classLoader!!.getResourceAsStream("school-directory-vectors.json")!!.bufferedReader().use { it.readText() })
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    private fun JSONObject.nullableString(name: String): String? = if (isNull(name)) null else getString(name)

    private fun cases(name: String): List<JSONObject> = vectors.getJSONArray(name).let { array -> (0 until array.length()).map { array.getJSONObject(it) } }

    @Test
    fun displayNamesFollowTheVectors() {
        cases("displayNames").forEach { case ->
            assertEquals(case.getString("input"), case.getString("expected"), SchoolDirectory.displayName(case.getString("input")))
        }
    }

    @Test
    fun rootsFollowTheVectors() {
        cases("roots").forEach { case ->
            assertEquals(case.getString("input"), case.nullableString("expected"), SchoolDirectory.schoolRoot(case.getString("input")))
        }
    }

    @Test
    fun distanceLabelsFollowTheVectors() {
        cases("distanceLabels").forEach { case ->
            assertEquals(case.getString("expected"), SchoolDirectory.distanceLabel(case.getDouble("meters")))
        }
    }

    @Test
    fun geolocRequestSendsOnlyTheRoundedPosition() {
        cases("geolocRequest").forEach { case ->
            assertEquals(case.getString("body"), SchoolDirectory.geolocBody(case.getDouble("lat"), case.getDouble("lon")))
        }
    }

    @Test
    fun geolocResponsesFollowTheVectors() {
        cases("geolocResponses").forEach { case ->
            val origin = case.getJSONObject("origin")
            val schools = SchoolDirectory.parseGeoloc(case.getString("raw"), origin.getDouble("lat"), origin.getDouble("lon"))
            val expected = case.getJSONArray("expected")
            assertEquals(expected.length(), schools.size)
            schools.forEachIndexed { index, school ->
                val want = expected.getJSONObject(index)
                assertEquals(want.getString("name"), school.name)
                assertEquals(want.getString("postcode"), school.postcode)
                assertEquals(want.nullableString("root"), school.root)
                assertEquals(want.getBoolean("supported"), school.supported)
                assertTrue(school.name, abs(want.getDouble("distanceMeters") - school.distanceMeters) <= 1.0)
                assertEquals(want.getString("distanceLabel"), school.distanceLabel)
            }
        }
    }

    @Test
    fun invalidGeolocResponsesAreErrors() {
        vectors.getJSONArray("geolocInvalid").let { array -> (0 until array.length()).map { array.getString(it) } }.forEach { raw ->
            try {
                SchoolDirectory.parseGeoloc(raw, 48.0, 2.0)
                fail(raw)
            } catch (error: PronoteException) {
                assertEquals(SchoolDirectory.SEARCH_FAILED, error.message)
            }
        }
    }

    @Test
    fun citiesFollowTheVectors() {
        cases("cities").forEach { case ->
            val cities = SchoolDirectory.parseCities(case.getString("raw"))
            val expected = case.getJSONArray("expected")
            assertEquals(expected.length(), cities.size)
            cities.forEachIndexed { index, city ->
                val want = expected.getJSONObject(index)
                assertEquals(City(want.getString("name"), want.getString("postcode"), want.getString("department"), want.getDouble("lat"), want.getDouble("lon")), city)
            }
        }
        assertEquals("Exempleville · 99001 · Département d'Exemple", City("Exempleville", "99001", "Département d'Exemple", 0.0, 0.0).label)
        assertEquals("Exempleville", City("Exempleville", "", "", 0.0, 0.0).label)
    }

    @Test
    fun instanceInfoFollowsTheVectors() {
        cases("instanceInfo").forEach { case ->
            val info = SchoolDirectory.parseInfo(case.getString("raw"))
            if (case.isNull("expected")) {
                assertNull(info)
                return@forEach
            }
            val want = case.getJSONObject("expected")
            assertEquals(want.nullableString("name"), info!!.name)
            assertEquals(if (want.isNull("ent")) null else want.getBoolean("ent"), info.ent)
            assertEquals(want.nullableString("casToken"), info.casToken)
            assertEquals(want.getBoolean("student"), info.student)
            assertEquals(want.getBoolean("parent"), info.parent)
            // Le jeton CAS n’apparaît jamais dans une trace.
            assertFalse(info.toString().contains("SYNTHETIQUE"))
        }
    }

    @Test
    fun localFilterMatchesEveryFoldedWord() {
        assertTrue(SchoolDirectory.matches("Collège Jean Moulin", "jean moulin"))
        assertTrue(SchoolDirectory.matches("Collège Jean Moulin", "  COLLEGE   moul "))
        assertFalse(SchoolDirectory.matches("Collège Jean Moulin", "jean ferry"))
        assertTrue(SchoolDirectory.matches("Lycée", ""))
    }

    /** Transport synthétique : requêtes enregistrées, réponses par préfixe d’adresse. */
    private class FakeDirectory(val responses: MutableMap<String, () -> HttpResult> = mutableMapOf()) {
        val requests = mutableListOf<Triple<String, String, String?>>()
        val limits = mutableListOf<Int>()
        val client = SchoolDirectoryClient { method, url, body, headers, maxBytes ->
            requests += Triple(method, url, body)
            limits += maxBytes
            assertFalse(headers.keys.any { it.equals("Cookie", true) })
            responses.entries.firstOrNull { url.startsWith(it.key) }?.value?.invoke() ?: HttpResult(404, emptyMap(), "")
        }
    }

    private fun ok(body: String) = { HttpResult(200, emptyMap(), body) }

    @Test
    fun clientSendsBoundedRequestsWithoutCookies() {
        val fake = FakeDirectory()
        fake.responses[SchoolDirectory.CITY_URL] = ok(cases("cities").first().getString("raw"))
        fake.responses[SchoolDirectory.GEOLOC_URL] = ok(cases("geolocResponses").first().getString("raw"))
        fake.responses["https://9990001x.index-education.net/pronote/infoMobileApp.json"] = ok(cases("instanceInfo").first().getString("raw"))
        assertEquals(emptyList<City>(), fake.client.cities(" a b "))
        assertTrue(fake.requests.isEmpty())
        assertEquals(2, fake.client.cities("Exemple ville").size)
        assertEquals("GET", fake.requests[0].first)
        assertEquals("${SchoolDirectory.CITY_URL}?q=Exemple%20ville&index=address&type=municipality&limit=10", fake.requests[0].second)
        assertEquals(9, fake.client.schoolsAround(48.8566, 2.3522).size)
        assertEquals("POST", fake.requests[1].first)
        assertEquals(cases("geolocRequest").first().getString("body"), fake.requests[1].third)
        val info = fake.client.info("https://9990001x.index-education.net/pronote")
        assertEquals(true, info.ent)
        assertEquals("https://9990001x.index-education.net/pronote/infoMobileApp.json?id=0D264427-EEFC-4810-A9E9-346942A862A4", fake.requests[2].second)
        assertEquals(listOf(512 * 1024, 2 * 1024 * 1024, 256 * 1024), fake.limits)
        // Seules les racines prises en charge sont interrogées.
        try {
            fake.client.info("https://sco.lycee-exemple.ac-exemple.fr/pronote")
            fail()
        } catch (_: PronoteException) {
        }
        // Statut inattendu ou page illisible : infos inconnues, l’établissement reste utilisable.
        assertEquals(SchoolInfo.UNKNOWN, fake.client.info("https://9990002y.index-education.net/pronote"))
        fake.responses["https://9990002y.index-education.net/"] = ok("<html>maintenance</html>")
        assertEquals(SchoolInfo.UNKNOWN, fake.client.info("https://9990002y.index-education.net/pronote"))
    }

    @Test
    fun directoryRootBecomesTheSchoolAddress() {
        assertEquals("https://9990004a.index-education.net/9990004a/pronoteprimaire/parent.html",
            PronotePolicy.schoolAddress("https://9990004a.index-education.net/9990004a/pronoteprimaire", AccountType.PARENT))
        assertEquals("https://abcd1234.index-education.net/pronote/eleve.html", PronotePolicy.schoolAddress("ABCD1234", AccountType.STUDENT))
        assertEquals("https://9990004a.index-education.net/9990004a/pronoteprimaire", SchoolPicker.rootOf("https://9990004a.index-education.net/9990004a/pronoteprimaire"))
        assertEquals("https://abcd1234.index-education.net/pronote", SchoolPicker.rootOf("abcd1234"))
        assertNull(SchoolPicker.rootOf("https://sco.lycee-exemple.ac-exemple.fr/pronote"))
    }

    @Test
    fun pickerSearchesFiltersAndChoosesASchool() {
        val fake = FakeDirectory()
        fake.responses[SchoolDirectory.CITY_URL] = ok(cases("cities").first().getString("raw"))
        fake.responses[SchoolDirectory.GEOLOC_URL] = ok(cases("geolocResponses").first().getString("raw"))
        fake.responses["https://9990002y.index-education.net/"] = ok(cases("instanceInfo")[1].getString("raw"))
        val chosen = mutableListOf<Triple<String, String, AccountType?>>()
        val picker = SchoolPicker(scope, Dispatchers.Unconfined, fake.client, { school, name, type -> chosen += Triple(school, name, type) }, debounceMillis = 0)
        picker.onQueryChange("Ex")
        assertTrue(picker.uiState.value.cities.isEmpty())
        assertTrue(fake.requests.isEmpty())
        picker.onQueryChange("Exem")
        val city = picker.uiState.value.cities.first()
        picker.chooseCity(city)
        val state = picker.uiState.value
        assertEquals("Établissements autour de Exempleville", state.placeLabel)
        assertEquals(9, state.schools.size)
        picker.onFilterChange("lycee")
        assertEquals(listOf("Lycée Academique", "Lycée du Portail", "Lycée d'Exemple"), picker.uiState.value.visibleSchools.map { it.name })
        // Établissement non pris en charge : il ne peut pas être choisi.
        picker.chooseSchool(picker.uiState.value.visibleSchools.first())
        assertEquals(SchoolStep.SEARCH, picker.uiState.value.step)
        assertTrue(chosen.isEmpty())
        val school = picker.uiState.value.visibleSchools.last()
        picker.chooseSchool(school)
        val after = picker.uiState.value
        assertEquals(SchoolStep.SCHOOL, after.step)
        assertEquals(false, after.info?.ent)
        // Nom lu dans infoMobileApp.json ; un seul espace (Élève) : type de compte imposé.
        assertEquals("Site d'Exemple", after.schoolName)
        assertEquals(Triple("https://9990002y.index-education.net/pronote", "Lycée d'Exemple", null as AccountType?), chosen.first())
        assertEquals(Triple("https://9990002y.index-education.net/pronote", "Site d'Exemple", AccountType.STUDENT), chosen.last())
        picker.changeSchool()
        assertEquals(SchoolStep.SEARCH, picker.uiState.value.step)
        assertEquals(9, picker.uiState.value.schools.size)
    }

    @Test
    fun pickerHandlesErrorsRefusalAndManualCode() {
        val fake = FakeDirectory()
        fake.responses[SchoolDirectory.CITY_URL] = { throw java.io.IOException("réseau") }
        fake.responses[SchoolDirectory.GEOLOC_URL] = ok("{}")
        val chosen = mutableListOf<String>()
        val picker = SchoolPicker(scope, Dispatchers.Unconfined, fake.client, { school, _, _ -> chosen += school }, debounceMillis = 0)
        picker.onQueryChange("Rennes")
        assertEquals(SchoolDirectory.SEARCH_FAILED, picker.uiState.value.error)
        picker.onLocating()
        picker.onPosition(null)
        assertEquals("Sans accès à ta position, cherche ta ville.", picker.uiState.value.error)
        picker.onPosition(ApproximatePosition(48.11, -1.68))
        assertEquals("Établissements autour de toi", picker.uiState.value.placeLabel)
        assertTrue(picker.uiState.value.noSchool)
        assertTrue(fake.requests.last().third!!.contains("%22-1.68%22"))
        picker.openManual()
        assertFalse(picker.submitManual("https://sco.lycee-exemple.ac-exemple.fr/pronote", AccountType.STUDENT))
        assertEquals(SchoolStep.MANUAL, picker.uiState.value.step)
        assertTrue(picker.submitManual(" abcd1234 ", AccountType.STUDENT))
        assertEquals(listOf("abcd1234"), chosen)
        // Infos injoignables : établissement utilisable, ENT inconnu.
        assertEquals(SchoolInfo.UNKNOWN, picker.uiState.value.info)
        assertEquals("ABCD1234", picker.uiState.value.schoolName)
    }

    @Test
    fun restoredSchoolReadsInfoOnlyWhenShown() {
        val fake = FakeDirectory()
        val picker = SchoolPicker(scope, Dispatchers.Unconfined, fake.client, { _, _, _ -> }, debounceMillis = 0)
        picker.restore("abcd1234", "Collège Mémorisé")
        assertEquals(SchoolStep.SCHOOL, picker.uiState.value.step)
        assertTrue(fake.requests.isEmpty())
        picker.loadInfo()
        assertEquals(1, fake.requests.size)
        picker.loadInfo()
        assertEquals(1, fake.requests.size)
        assertEquals("Collège Mémorisé", picker.uiState.value.schoolName)
    }
}
