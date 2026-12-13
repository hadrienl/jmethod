package fr.jmethod.app.ui.analysis

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.jmethod.app.AppContainer
import fr.jmethod.app.documents.DocType
import fr.jmethod.app.documents.DocumentAnalyzer
import fr.jmethod.app.model.*
import fr.jmethod.app.ui.components.ScreenHeader
import fr.jmethod.app.ui.components.SurfaceCard
import fr.jmethod.app.ui.components.screenPadding
import fr.jmethod.app.ui.platform.*
import fr.jmethod.app.ui.theme.JColors
import fr.jmethod.app.ui.theme.JIcons
import fr.jmethod.app.ui.theme.JShapes
import fr.jmethod.app.ui.theme.JSpacing
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LessonSummaryCard(document: AppDocument, day: String, onSave: (LessonSummary) -> Unit) {
    val lessons = document.pronoteEvents.filter { it.date == day && !it.isCancelled }
        .sortedBy { it.startTime }.filter { it.matchedSubjectId != null }
    var selected by rememberSaveable(day) { mutableStateOf<String?>(null) }
    val lesson = lessons.firstOrNull { it.id == selected }
    var choosing by rememberSaveable(day) { mutableStateOf(false) }
    val count = lessons.count { it.id in document.lessonSummaries }
    val weekend = parseDay(day)?.dayOfWeek in setOf(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY)
    SurfaceCard {
        Column(
            Modifier.fillMaxWidth().background(JColors.Violet50).padding(JSpacing.l),
            verticalArrangement = Arrangement.spacedBy(JSpacing.m),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(JSpacing.m)) {
                Box(Modifier.size(52.dp).clip(JShapes.control).background(JColors.Violet100), contentAlignment = Alignment.Center) {
                    Icon(JIcons.Notebook, contentDescription = null, tint = JColors.Violet700, modifier = Modifier.size(26.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Résume tes cours du jour", style = MaterialTheme.typography.titleLarge)
                    Text(
                        when {
                            lessons.isNotEmpty() -> "$count sur ${lessons.size} résumés"
                            weekend -> "C’est le week-end !"
                            else -> "Pas de cours aujourd’hui."
                        },
                        color = JColors.Slate600,
                    )
                }
            }
            if (lessons.isNotEmpty()) {
                Button(onClick = { choosing = true }, shape = androidx.compose.foundation.shape.CircleShape) {
                    Text(if (count == lessons.size) "Relire mes résumés" else "Rédiger un résumé")
                }
            }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Quel cours veux-tu résumer ?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    lessons.forEach {
                        TextButton(onClick = { choosing = false; selected = it.id }) {
                            Text("${it.startTime} · ${it.subjectName}" + if (it.id in document.lessonSummaries) " · Résumé saisi" else "")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("Fermer") } },
        )
    }
    if (lesson != null) {
        val existing = document.lessonSummaries[lesson.id]
        var notes by rememberSaveable(lesson.id) { mutableStateOf(existing?.notes.orEmpty()) }
        var hint by rememberSaveable(lesson.id) { mutableStateOf(existing?.assessmentHint.orEmpty()) }
        var date by rememberSaveable(lesson.id) { mutableStateOf(existing?.assessmentDate.orEmpty()) }
        val validDate = date.isBlank() || parseDay(date) != null
        var phase by rememberSaveable(lesson.id) { mutableStateOf(existing?.nextLessonPhase) }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(lesson.subjectName) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                    OutlinedTextField(notes, { notes = it }, label = { Text("Résumé du cours") })
                    OutlinedTextField(hint, { hint = it }, label = { Text("Indication du prof (facultatif)") })
                    OutlinedTextField(date, { date = it }, label = { Text("Date du contrôle (AAAA-MM-JJ)") }, isError = !validDate, singleLine = true)
                    PhaseChoice("Prochain cours", phase) { phase = it }
                }
            },
            confirmButton = {
                TextButton(enabled = notes.isNotBlank() && validDate, onClick = {
                    onSave(LessonSummary(lesson.id, day, requireNotNull(lesson.matchedSubjectId), lesson.teacher, notes.trim(), hint.trim(), date.trim().ifBlank { null }, phase))
                    selected = null
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Annuler") } },
        )
    }
}

private data class Priority(val score: Int, val reasons: List<String>)

private fun parseDay(value: String): LocalDate? = runCatching { LocalDate.parse(value.trim()) }.getOrNull()

private fun priority(summary: LessonSummary?, today: String, observations: List<Assessment>): Priority {
    if (summary == null) return Priority(0, emptyList())
    val days = summary.assessmentDate?.let(::parseDay)?.let { date ->
        parseDay(today)?.let { ChronoUnit.DAYS.between(it, date) }
    }
    if (days != null && days !in 0L..7L) return Priority(0, emptyList())
    val dated = when (days) {
        0L, 1L -> 45
        2L, 3L -> 30
        in 4L..7L -> 20
        else -> 0
    }
    val clue = summary.assessmentHint.isNotBlank()
    val repeated = repeatedFormats(observations).isNotEmpty()
    return Priority(dated + (if (clue) 35 else 0) + (if (repeated && (days != null || clue)) 20 else 0), buildList {
        if (days != null) add(if (days == 0L) "Contrôle aujourd’hui" else "Contrôle dans $days j")
        if (clue) add("Indication du professeur")
        if (repeated && (days != null || clue)) add("Formats relevés dans plusieurs contrôles")
    })
}

internal fun activeSummaries(document: AppDocument, today: String): Map<String, LessonSummary> {
    val now = parseDay(today) ?: return emptyMap()
    return document.lessonSummaries.values.filter {
        val date = it.assessmentDate?.let(::parseDay)
        val lessonDate = parseDay(it.date)
        lessonDate != null && !lessonDate.isAfter(now) &&
            (date?.let { !it.isBefore(now) } ?: !lessonDate.isBefore(now.minusDays(14))) &&
            (date != null || it.assessmentHint.isNotBlank())
    }.groupBy { it.subjectId }.mapValues { (_, rows) -> rows.maxWith(compareBy<LessonSummary> { it.date }.thenBy { it.lessonId }) }
}

private fun matchingCopies(document: AppDocument, subjectId: String, teacher: String?): List<Assessment> =
    document.assessments.filter { it.subjectId == subjectId && !teacher.isNullOrBlank() && it.teacher.equals(teacher.trim(), true) }

private fun repeatedFormats(copies: List<Assessment>): List<String> = copies
    .flatMap { copy -> copy.observations.map { it.format.trim().lowercase(java.util.Locale.FRANCE) }.filter(String::isNotBlank).distinct() }
    .groupingBy { it }.eachCount().filterValues { it >= 2 }
    .entries.sortedByDescending { it.value }.map { it.key }

internal fun lessonReminder(document: AppDocument, lesson: PronoteEvent, today: String): String? {
    val subject = lesson.matchedSubjectId ?: return null
    val teacher = lesson.teacher?.trim()?.takeIf(String::isNotBlank) ?: return null
    if (lesson.isCancelled) return null
    val summary = document.lessonSummaries.values.filter {
        it.subjectId == subject && it.teacher?.trim().equals(teacher, ignoreCase = true) && it.date <= today
    }.maxWithOrNull(compareBy<LessonSummary> { it.date }.thenBy { it.lessonId }) ?: return null
    if (summary.assessmentDate == lesson.date && summary.assessmentHint.isNotBlank()) {
        return "Contrôle annoncé · ${summary.assessmentHint}"
    }
    val phase = summary.nextLessonPhase ?: return null
    val following = document.pronoteEvents.filter {
        it.date > summary.date && !it.isCancelled && it.matchedSubjectId == subject &&
            it.teacher?.trim().equals(teacher, ignoreCase = true)
    }.minWithOrNull(compareBy<PronoteEvent> { it.date }.thenBy { it.startTime })
    if (following?.id != lesson.id) return null
    val examples = matchingCopies(document, subject, teacher).count { copy ->
        copy.observations.any { it.taughtPhase == phase }
    }
    return if (examples >= 2) {
        "${phase.label} · Sois attentif aux exercices. Tu as relevé des exercices d’évaluation issus de cette phase dans $examples contrôles."
    } else null
}

@Composable
fun AnalysisScreen(document: AppDocument, today: String, container: AppContainer, contentPadding: PaddingValues) {
    var page by rememberSaveable { mutableStateOf(0) }
    var subjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var copyId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var practiceId by rememberSaveable { mutableStateOf<String?>(null) }
    val subject = document.subjects.firstOrNull { it.id == subjectId } ?: document.subjects.firstOrNull()
    val active = remember(document.lessonSummaries, today) { activeSummaries(document, today) }
    val activePriorities = document.subjects.map { item ->
        val summary = active[item.id]
        item to priority(summary, today, matchingCopies(document, item.id, summary?.teacher))
    }
    val top = activePriorities.maxByOrNull { it.second.score }
    val selectedCopy = document.assessments.firstOrNull { it.id == copyId && it.subjectId == subject?.id }
        ?: document.assessments.filter { it.subjectId == subject?.id }.maxByOrNull { it.date }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
        item {
            ScreenHeader("Analyse")
            Column(verticalArrangement = Arrangement.spacedBy(JSpacing.xs)) {
                listOf("Prochains contrôles", "Carnet par matière", "Analyse par copie").forEachIndexed { index, label ->
                    FilterChip(page == index, onClick = { page = index }, label = { Text(label) })
                }
            }
        }
        when (page) {
            0 -> {
                item {
                    PriorityGauge(top?.second?.score ?: 0, top?.takeIf { it.second.score > 0 }?.let {
                        it.first.name + " · " + it.second.reasons.joinToString(" · ")
                    } ?: "Ajoute une date ou une indication dans le résumé d’un cours.")
                }
                activePriorities.sortedByDescending { it.second.score }.forEach { (item, assessmentPriority) ->
                    val summary = active[item.id]
                    item(key = item.id) {
                        SurfaceCard {
                            Column(Modifier.padding(JSpacing.l), verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                                Text(item.name, style = MaterialTheme.typography.titleLarge)
                                val chapter = document.courses.filter { it.subjectId == item.id }.maxByOrNull { it.date }?.chapter
                                if (!chapter.isNullOrBlank()) Text(chapter)
                                summary?.assessmentDate?.let { Text("Contrôle le $it") }
                                summary?.assessmentHint?.takeIf(String::isNotBlank)?.let { Text("Annonce du prof · $it") }
                                Text(if (assessmentPriority.score == 0) "Entraînement sur les notions du cours" else "Priorité · ${assessmentPriority.score}/100")
                                Button(onClick = { practiceId = item.id }, enabled = !chapter.isNullOrBlank() || summary != null) {
                                    Text("Générer un contrôle blanc")
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                        SubjectChoice(document.subjects, subject) { subjectId = it.id; copyId = null }
                        if (subject != null) Button(onClick = { adding = true }) { Text("Ajouter une copie") }
                    }
                }
                val copies = document.assessments.filter { it.subjectId == subject?.id }.sortedByDescending { it.date }
                item {
                    copies.forEach {
                        OutlinedButton(onClick = { copyId = it.id; page = 2 }) { Text("${it.title} · ${it.teacher}") }
                    }
                    if (copies.isEmpty()) Text("Aucune copie dans cette matière.")
                }
                if (page == 1) item {
                    Text("Erreurs relevées", style = MaterialTheme.typography.titleMedium)
                    val errors = copies.flatMap { it.observations }.groupingBy { it.error }.eachCount()
                    errors.entries.sortedByDescending { it.value }.take(8).forEach { Text("${it.key} · ${it.value} relevé(s)") }
                    if (errors.isEmpty()) Text("Ajoute des observations en consultant une copie corrigée.")
                    Text("Formats récurrents par professeur", style = MaterialTheme.typography.titleMedium)
                    val teachers = copies.groupBy { it.teacher }.mapValues { repeatedFormats(it.value) }.filterValues { it.isNotEmpty() }
                    if (teachers.isEmpty()) Text("Il faut retrouver un même format dans plusieurs contrôles du même professeur.")
                    teachers.forEach { (teacher, formats) -> Text("$teacher · ${formats.joinToString()}") }
                    subject?.let { active[it.id] }?.assessmentHint?.takeIf(String::isNotBlank)?.let {
                        Text("Indication du prof", style = MaterialTheme.typography.titleMedium)
                        Text(it)
                    }
                }
                if (page == 2 && selectedCopy != null) item(key = selectedCopy.id) {
                    AssessmentReview(selectedCopy, container)
                }
            }
        }
    }
    if (adding && subject != null) {
        ImportAssessment(subject, today, container, onDismiss = { adding = false }, onSaved = { copyId = it; adding = false; page = 2 })
    }
    document.subjects.firstOrNull { it.id == practiceId }?.let { item ->
        PracticeDialog(item, document, active[item.id]) { practiceId = null }
    }
}

@Composable
private fun PriorityGauge(value: Int, explanation: String) {
    SurfaceCard {
        Column(Modifier.padding(JSpacing.l), verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
            val label = when {
                value >= 75 -> "Élevée"
                value >= 40 -> "Modérée"
                value > 0 -> "Faible"
                else -> "À renseigner"
            }
            Text("Priorité de révision cette semaine", style = MaterialTheme.typography.titleLarge)
            Text("$value/100 · $label")
            Canvas(Modifier.fillMaxWidth().height(22.dp).semantics { contentDescription = "Priorité $label, $value sur 100" }) {
                val y = size.height / 2
                val radius = 8.dp.toPx()
                val left = radius
                val right = size.width - radius
                val point = left + (right - left) * value / 100f
                drawLine(JColors.Violet700.copy(alpha = .14f), Offset(left, y), Offset(right, y), strokeWidth = 9.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                if (value > 0) drawLine(JColors.Violet700.copy(alpha = .65f), Offset(left, y), Offset(point, y), strokeWidth = 9.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(androidx.compose.ui.graphics.Color.White, radius, Offset(point, y))
                drawCircle(JColors.Violet700, radius - 2.dp.toPx(), Offset(point, y))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Faible"); Text("Modérée"); Text("Élevée")
            }
            Text(explanation, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PhaseChoice(label: String, phase: LessonPhase?, select: (LessonPhase?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label : ${phase?.label ?: "à préciser"}") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("À préciser") }, onClick = { select(null); open = false })
            LessonPhase.entries.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = { select(option); open = false })
            }
        }
    }
}

@Composable
private fun SubjectChoice(subjects: List<Subject>, active: Subject?, onSelect: (Subject) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = subjects.isNotEmpty()) { Text(active?.name ?: "Matière") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            subjects.forEach { subject ->
                DropdownMenuItem(text = { Text(subject.name) }, onClick = { onSelect(subject); open = false })
            }
        }
    }
}

@Composable
private fun PracticeDialog(subject: Subject, document: AppDocument, summary: LessonSummary?, dismiss: () -> Unit) {
    var answer by rememberSaveable(subject.id) { mutableStateOf(false) }
    val recent = document.courses.filter { it.subjectId == subject.id }.maxByOrNull { it.date }
    val theme = recent?.chapter?.takeIf(String::isNotBlank) ?: recent?.title ?: subject.name
    val recurring = repeatedFormats(matchingCopies(document, subject.id, summary?.teacher))
    val isFractions = subject.name.contains("math", ignoreCase = true) &&
        (theme.contains("fraction", ignoreCase = true) || summary?.assessmentHint?.contains("fraction", ignoreCase = true) == true)
    val terms = remember(subject.id, theme) { (2..7).shuffled().take(2) }
    val a = terms[0]
    val b = terms[1]
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Contrôle blanc · $theme") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
                summary?.assessmentHint?.takeIf(String::isNotBlank)?.let { Text("Annonce du professeur · $it") }
                if (recurring.isNotEmpty()) Text("Formats déjà observés · ${recurring.joinToString()}")
                if (isFractions) {
                    Text("1. Calcule $a/8 + $b/12. Détaille les étapes.")
                    Text("2. Compare $a/8 et $b/12. Justifie.")
                    if (answer) {
                        Text("1. Dénominateur commun 24 : ${3 * a}/24 + ${2 * b}/24 = ${3 * a + 2 * b}/24.")
                        Text("2. Compare ${3 * a} à ${2 * b} car les fractions ont maintenant le même dénominateur.")
                    }
                } else {
                    Text("1. Présente trois notions du chapitre « $theme » et donne un exemple pour chacune.")
                    Text("2. Reprends un exercice corrigé du chapitre et explique la méthode étape par étape.")
                    if (summary?.assessmentHint?.isNotBlank() == true) Text("3. Prépare une réponse à la consigne annoncée en cours.")
                    if (answer) Text("Vérifie tes définitions et tes exemples dans le cours, puis compare les étapes de ta réponse à la correction.")
                }
            }
        },
        confirmButton = { TextButton(onClick = { answer = !answer }) { Text(if (answer) "Masquer le corrigé" else "Voir le corrigé") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Fermer") } },
    )
}

private data class AssessmentSource(val name: String, val source: FileSource)

private fun storeAssessmentSource(container: AppContainer, id: String, source: AssessmentSource): CourseDocument {
    val temporary = File.createTempFile("assessment-", ".tmp", container.cacheDir.apply { mkdirs() })
    try {
        source.source.open().use { input ->
            temporary.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 20L * 1024 * 1024) { "Le fichier dépasse 20 Mo." }
                    output.write(buffer, 0, count)
                }
                require(total > 0) { "Le fichier est vide." }
            }
        }
        val type = DocumentAnalyzer.detect(temporary, source.name)
        require(type == DocType.PDF || type.isImage) { "Choisis une image ou un PDF." }
        return container.courseFiles.store(id, temporary, source.name, type, null)
    } finally {
        if (!temporary.delete()) temporary.deleteOnExit()
    }
}

@Composable
private fun ImportAssessment(
    subject: Subject, today: String, container: AppContainer, onDismiss: () -> Unit, onSaved: (String) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var teacher by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(today) }
    var paper by remember { mutableStateOf<AssessmentSource?>(null) }
    var correction by remember { mutableStateOf<AssessmentSource?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val choosePaper = platform.rememberAssessmentFile { name, source -> paper = AssessmentSource(name, source) }
    val chooseCorrection = platform.rememberAssessmentFile { name, source -> correction = AssessmentSource(name, source) }
    val photoPaper = platform.rememberAssessmentCamera { name, source -> paper = AssessmentSource(name, source) }
    val photoCorrection = platform.rememberAssessmentCamera { name, source -> correction = AssessmentSource(name, source) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Ajouter une évaluation · ${subject.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                OutlinedTextField(title, { title = it }, label = { Text("Titre") }, enabled = !busy)
                OutlinedTextField(teacher, { teacher = it }, label = { Text("Professeur") }, enabled = !busy)
                OutlinedTextField(date, { date = it }, label = { Text("Date (AAAA-MM-JJ)") }, enabled = !busy, singleLine = true)
                ImportActions("Copie", paper?.name, choosePaper, photoPaper, busy)
                ImportActions("Correction", correction?.name, chooseCorrection, photoCorrection, busy)
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && title.isNotBlank() && teacher.isNotBlank() && parseDay(date) != null && paper != null && correction != null,
                onClick = {
                    val selectedPaper = paper ?: return@TextButton
                    val selectedCorrection = correction ?: return@TextButton
                    val id = "assessment-${UUID.randomUUID()}"
                    busy = true
                    scope.launch {
                        var saved = false
                        try {
                            val (copy, corrected) = withContext(Dispatchers.IO) {
                                storeAssessmentSource(container, id, selectedPaper) to storeAssessmentSource(container, id, selectedCorrection)
                            }
                            val assessment = Assessment(id, subject.id, teacher.trim(), title.trim(), date.trim(), copy, corrected)
                            container.repository.update { it.copy(assessments = it.assessments + assessment) }
                            saved = true
                            onSaved(id)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            message = error.localizedMessage ?: "Impossible d’ajouter ces documents."
                        } finally {
                            if (!saved) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                                container.courseFiles.deleteCourse(id)
                            }
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) "Import…" else "Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Annuler") } },
    )
}

@Composable
private fun ImportActions(label: String, name: String?, picker: (() -> Unit)?, camera: (() -> Unit)?, busy: Boolean) {
    Text(label + (name?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
    picker?.let { OutlinedButton(it, enabled = !busy) { Text("Choisir un fichier") } }
    camera?.let { OutlinedButton(it, enabled = !busy) { Text("Prendre en photo") } }
}

private val exerciseTitle = Regex("""(?i)^exercice\s+(\d+)\s*[:.\-]?.*$""")
private val numericAnswer = Regex("""(?i)^(?:réponse|reponse|résultat|resultat)\s*[:=]\s*([+-]?\d+(?:[.,]\d+)?)(?:\s*/\s*([+-]?\d+(?:[.,]\d+)?))?\s*[.]?$""")

private fun assessmentLines(container: AppContainer, document: CourseDocument, platform: PlatformServices): List<String> {
    val file = container.courseFiles.fileOf(document)?.takeIf(File::isFile) ?: return emptyList()
    return if (document.mime == "application/pdf") {
        DocumentAnalyzer.analyze(file, document.name).pdfLines.orEmpty().map { it.text }
    } else {
        platform.recognizeAssessmentImage(file)
    }
}

private fun explicitAnswers(lines: List<String>): Map<String, Pair<java.math.BigDecimal, java.math.BigDecimal>> {
    val answers = mutableMapOf<String, Pair<java.math.BigDecimal, java.math.BigDecimal>>()
    val ambiguous = mutableSetOf<String>()
    var exercise: String? = null
    lines.forEach { line ->
        val text = line.trim()
        val heading = exerciseTitle.matchEntire(text)?.groupValues?.get(1)
        if (heading != null) {
            exercise = heading
            return@forEach
        }
        val id = exercise ?: return@forEach
        val match = numericAnswer.matchEntire(text) ?: return@forEach
        val numerator = match.groupValues[1].replace(',', '.').toBigDecimalOrNull() ?: return@forEach
        val denominator = match.groupValues[2].ifBlank { "1" }.replace(',', '.').toBigDecimalOrNull() ?: return@forEach
        if (denominator.signum() != 0 && answers.put(id, numerator to denominator) != null) ambiguous.add(id)
    }
    return answers - ambiguous
}

internal fun numericDifferences(copyText: String, correctionText: String): List<String> {
    val paper = explicitAnswers(copyText.lines())
    val correction = explicitAnswers(correctionText.lines())
    return paper.keys.intersect(correction.keys).mapNotNull { id ->
        val (student, studentDenominator) = paper.getValue(id)
        val (expected, expectedDenominator) = correction.getValue(id)
        if ((student * expectedDenominator).compareTo(expected * studentDenominator) == 0) null
        else "Exercice $id · résultat numérique différent de la correction, à vérifier page 1."
    }
}

@Composable
private fun AssessmentReview(assessment: Assessment, container: AppContainer) {
    var paperPage by rememberSaveable(assessment.id) { mutableIntStateOf(1) }
    var correctionPage by rememberSaveable(assessment.id) { mutableIntStateOf(1) }
    var recording by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var comparison by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf("") }
    var copyText by remember(assessment.id) { mutableStateOf("") }
    var correctionText by remember(assessment.id) { mutableStateOf("") }
    var transcriptionOpen by remember(assessment.id) { mutableStateOf(false) }
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    SurfaceCard {
        Column(Modifier.padding(JSpacing.l), verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
            Text(assessment.title, style = MaterialTheme.typography.titleLarge)
            assessment.observations.forEach { observation ->
                TextButton(onClick = { paperPage = observation.copyPage; correctionPage = observation.correctionPage }) {
                    Text("${observation.exercise} · ${observation.error}")
                }
            }
            OutlinedButton(onClick = { recording = true }) { Text("Relever une erreur") }
            OutlinedButton(enabled = !comparing, onClick = {
                if (transcriptionOpen) {
                    transcriptionOpen = false
                } else {
                    comparing = true
                    scope.launch {
                        try {
                            val (paper, correction) = withContext(Dispatchers.IO) {
                                assessmentLines(container, assessment.copy, platform) to
                                    assessmentLines(container, assessment.correction, platform)
                            }
                            if (copyText.isEmpty()) copyText = paper.joinToString("\n")
                            if (correctionText.isEmpty()) correctionText = correction.joinToString("\n")
                            error = if (paper.isEmpty() || correction.isEmpty()) "Certains passages n’ont pas pu être lus. Tu peux les saisir." else ""
                        } catch (failure: CancellationException) { throw failure }
                        catch (_: Exception) { error = "Le texte des documents n’a pas pu être lu." }
                        finally { comparing = false; transcriptionOpen = true }
                    }
                }
            }) { Text(if (transcriptionOpen) "Masquer la transcription" else if (comparing) "Lecture…" else "Lire et comparer le texte") }
            if (transcriptionOpen) {
                Text("Vérifie le texte reconnu et corrige-le au besoin. La comparaison vérifie les résultats numériques après un en-tête comme « Exercice 1 » et une ligne « Réponse : 3/4 ».")
                OutlinedTextField(copyText, { copyText = it; comparison = null }, label = { Text("Texte de la copie") }, maxLines = 6, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(correctionText, { correctionText = it; comparison = null }, label = { Text("Texte de la correction") }, maxLines = 6, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = copyText.isNotBlank() && correctionText.isNotBlank(), onClick = {
                    comparison = numericDifferences(copyText, correctionText)
                }) { Text("Comparer les réponses numériques") }
                comparison?.let { differences ->
                    if (differences.isEmpty()) Text("Aucun écart vérifiable dans les réponses numériques repérées.")
                    differences.forEach { difference ->
                        TextButton(onClick = { paperPage = 1; correctionPage = 1 }) { Text(difference) }
                    }
                }
            }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(JSpacing.m)) {
                DocumentPreview("Copie", assessment.copy, container, paperPage, { paperPage = it }, Modifier.weight(1f))
                DocumentPreview("Correction", assessment.correction, container, correctionPage, { correctionPage = it }, Modifier.weight(1f))
            }
        }
    }
    if (recording) {
        var exercise by rememberSaveable { mutableStateOf("") }
        var note by rememberSaveable { mutableStateOf("") }
        var format by rememberSaveable { mutableStateOf("") }
        var phase by rememberSaveable { mutableStateOf<LessonPhase?>(null) }
        AlertDialog(
            onDismissRequest = { recording = false },
            title = { Text("Relever une erreur") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                    Text("Copie p. $paperPage · Correction p. $correctionPage")
                    OutlinedTextField(exercise, { exercise = it }, label = { Text("Exercice") })
                    OutlinedTextField(note, { note = it }, label = { Text("Erreur ou notion à revoir") })
                    OutlinedTextField(format, { format = it }, label = { Text("Format d’exercice (facultatif)") })
                    PhaseChoice("Exercice travaillé en", phase) { phase = it }
                }
            },
            confirmButton = {
                TextButton(enabled = exercise.isNotBlank() && note.isNotBlank(), onClick = {
                    val observation = AssessmentObservation(exercise.trim(), note.trim(), paperPage, correctionPage, format.trim(), phase)
                    recording = false
                    scope.launch {
                        try {
                            container.repository.update { document ->
                                document.copy(assessments = document.assessments.map {
                                    if (it.id == assessment.id) it.copy(observations = (it.observations + observation).distinct()) else it
                                })
                            }
                            error = ""
                        } catch (failure: CancellationException) { throw failure }
                        catch (_: Exception) { error = "L’erreur relevée n’a pas pu être enregistrée." }
                    }
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { recording = false }) { Text("Annuler") } },
        )
    }
}

private data class Preview(val image: ImageBitmap?, val pages: Int)

@Composable
private fun DocumentPreview(title: String, document: CourseDocument, container: AppContainer, page: Int, onPageChange: (Int) -> Unit, modifier: Modifier) {
    val preview by produceState<Preview?>(null, document, page) {
        value = withContext(Dispatchers.IO) {
            val file = container.courseFiles.fileOf(document)?.takeIf(File::isFile) ?: return@withContext Preview(null, 0)
            runCatching {
                if (document.mime == "application/pdf") {
                    openPdf(file)?.use { pdf -> Preview(pdf.render(page - 1, 850), pdf.pageCount) } ?: Preview(null, 0)
                } else Preview(decodeImage(file, 1200), 1)
            }.getOrElse { Preview(null, 0) }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(JSpacing.s)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        val current = preview
        if (current == null) CircularProgressIndicator(Modifier.size(20.dp))
        else {
            if (current.image != null) Image(current.image, contentDescription = "$title, page $page", modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp))
            else Text("Aperçu indisponible")
            if (current.pages > 1) {
                Row {
                    TextButton(onClick = { onPageChange(page - 1) }, enabled = page > 1) { Text("‹") }
                    TextButton(onClick = { onPageChange(page + 1) }, enabled = page < current.pages) { Text("›") }
                }
                Text("$page/${current.pages}")
            }
        }
    }
}
