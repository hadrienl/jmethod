package fr.jmethod.app.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.jmethod.app.domain.TodayDashboard
import fr.jmethod.app.model.AppDocument
import fr.jmethod.app.model.SchoolGrades
import fr.jmethod.app.ui.components.SurfaceCard
import fr.jmethod.app.ui.components.subjectColor
import fr.jmethod.app.ui.theme.JColors
import fr.jmethod.app.ui.theme.JSpacing
import java.time.LocalDate
import java.util.Locale

private fun decimal(value: Double) = String.format(Locale.FRANCE, "%.2f", value)

@Composable
internal fun TodayDashboardCards(document: AppDocument, today: String) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var notes by rememberSaveable { mutableStateOf(false) }
    val summary = remember(document, today, days) { TodayDashboard.build(document, today, days) }
    Column(verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
        Text("Ton tableau de bord", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(7, 30).forEach { n -> FilterChip(selected = days == n, onClick = { days = n }, label = { Text("$n derniers jours") }) }
        }
        BoxWithConstraints {
            if (maxWidth >= 680.dp && LocalDensity.current.fontScale <= 1.3f) Row(horizontalArrangement = Arrangement.spacedBy(JSpacing.m)) {
                AcademicAverage(document.schoolGrades, Modifier.weight(1f)) { notes = true }
                MemoryAverage(summary, Modifier.weight(1f))
            } else Column(verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
                AcademicAverage(document.schoolGrades) { notes = true }
                MemoryAverage(summary)
            }
        }
        SurfaceCard {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Ton programme", style = MaterialTheme.typography.titleMedium)
                Text("${summary.completed} / ${summary.planned} séances", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(if (summary.planned == 0) "Aucune séance sur cette période." else "Séances terminées ou encore prévues sur les $days derniers jours.", color = JColors.Slate600)
                LinearProgressIndicator(progress = { if (summary.planned == 0) 0f else summary.completed.toFloat() / summary.planned },
                    modifier = Modifier.fillMaxWidth(), color = JColors.Violet700)
            }
        }
        if (summary.subjects.isNotEmpty()) SubjectsCard(summary.subjects, days, document.schoolGrades?.period)
    }
    if (notes) NotesDialog(document.schoolGrades) { notes = false }
}

@Composable
private fun AcademicAverage(grades: SchoolGrades?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    SurfaceCard(modifier.clickable(role = Role.Button, onClickLabel = "Voir les notes Pronote", onClick = onClick)) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Moyenne générale", style = MaterialTheme.typography.titleMedium)
            Text(grades?.average?.let { decimal(it) + " /20" } ?: "— /20", style = MaterialTheme.typography.headlineLarge, color = JColors.Violet700, fontWeight = FontWeight.Bold)
            Text(grades?.let { "Pronote · ${it.period}" } ?: "Notes non disponibles", color = JColors.Slate600, style = MaterialTheme.typography.bodyMedium)
            val points = grades?.history.orEmpty().map { TodayDashboard.Point(it.day, it.value) }
            if (points.isNotEmpty()) DashboardChart(points, 20.0) else Spacer(Modifier.height(40.dp))
            Text(when {
                grades == null -> "Connecte Pronote puis actualise pour récupérer tes notes."
                grades.average == null -> "Pronote ne publie pas de moyenne générale pour cette période."
                points.size < 2 -> "La courbe se construira au fil des synchronisations."
                else -> "Moyennes générales publiées par Pronote."
            }, color = JColors.Slate600, style = MaterialTheme.typography.bodySmall)
            Text("Voir mes notes", color = JColors.Violet700, fontWeight = FontWeight.SemiBold)
            if (grades != null) Text("Dernière lecture : ${runCatching { fr.jmethod.app.domain.FrenchDates.weekdayDayMonth(java.time.Instant.parse(grades.readAt).atZone(fr.jmethod.app.data.AppClock.ZONE).toLocalDate()) }.getOrElse { grades.readAt.take(10) }}", style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
        }
    }
}

@Composable
private fun MemoryAverage(summary: TodayDashboard.Summary, modifier: Modifier = Modifier) {
    SurfaceCard(modifier) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Mémorisation", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(116.dp).clearAndSetSemantics { contentDescription = summary.average?.let { "Rappel moyen : $it pour cent" } ?: "Aucun bilan noté" }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().padding(9.dp)) {
                        drawArc(Color(0xFFF0EAF8), -90f, 360f, false, style = Stroke(13.dp.toPx(), cap = StrokeCap.Round))
                        summary.average?.let { drawArc(Color(0xFFAB8AE7), -90f, it * 3.6f, false, style = Stroke(13.dp.toPx(), cap = StrokeCap.Round)) }
                    }
                    Text(summary.average?.let { "$it %" } ?: "—", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
                Text(if (summary.average == null) "Tes bilans de révision feront apparaître ton rappel moyen." else "La moyenne de tes bilans de révision.", color = JColors.Slate600, modifier = Modifier.weight(1f))
            }
            if (summary.points.size > 1) DashboardChart(summary.points, 100.0)
            Text("Les séances J0 ne comptent pas dans cette moyenne.", style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
        }
    }
}

@Composable
private fun DashboardChart(points: List<TodayDashboard.Point>, maximum: Double) {
    val values = points.filter { it.value.isFinite() && it.value >= 0.0 && runCatching { LocalDate.parse(it.day) }.isSuccess }.sortedBy { it.day }
    Canvas(Modifier.fillMaxWidth().height(78.dp).semantics {
        contentDescription = "Évolution : " + values.joinToString { "${it.day} : ${decimal(it.value)}" }
    }) {
        if (values.isNotEmpty()) {
            val upper = maxOf(maximum, values.maxOf { it.value })
            val first = LocalDate.parse(values.first().day).toEpochDay()
            val span = (LocalDate.parse(values.last().day).toEpochDay() - first).coerceAtLeast(1)
            fun point(p: TodayDashboard.Point) = Offset(if (values.size == 1) size.width / 2 else ((LocalDate.parse(p.day).toEpochDay() - first).toFloat() / span * (size.width - 12) + 6),
                ((1 - p.value / upper) * (size.height - 12) + 6).toFloat())
            val path = Path()
            values.forEachIndexed { index, p -> val xy = point(p); if (index == 0) path.moveTo(xy.x, xy.y) else path.lineTo(xy.x, xy.y) }
            if (values.size > 1) drawPath(path, JColors.Violet700, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(JColors.Violet700, 4.dp.toPx(), point(values.last()))
        }
    }
}

@Composable
private fun NotesDialog(grades: SchoolGrades?, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(grades?.let { "Notes · ${it.period}" } ?: "Notes Pronote") }, confirmButton = { TextButton(onClick = dismiss) { Text("Fermer") } }, text = {
        LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (grades == null) item { Text("Les notes n’ont pas encore été récupérées. Connecte Pronote et actualise depuis l’application.") }
            else {
                item { Text("Les moyennes sont celles publiées par l’établissement. Les notes non chiffrées, bonus et coefficients sont conservés sans recalcul approximatif.") }
                items(grades.subjects) { subject -> Text("${subject.subject} : ${subject.value?.let { decimal(it) + " /20" } ?: "Non publiée"}", fontWeight = FontWeight.SemiBold) }
                items(grades.marks, key = { it.id }) { mark ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(mark.subject, fontWeight = FontWeight.SemiBold)
                        if (mark.description.isNotBlank()) Text(mark.description)
                        Text(mark.value?.let { "${decimal(it)} / ${mark.outOf?.let(::decimal) ?: "—"}" } ?: "Note non chiffrée", color = JColors.Violet700)
                        Text(listOf(mark.date, mark.coefficient?.let { "Coefficient ${decimal(it)}" }.orEmpty(), if (mark.bonus) "Bonus" else "", if (mark.optional) "Facultative" else "").filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (grades.subjects.isEmpty() && grades.marks.isEmpty()) item { Text("Aucune note publiée pour cette période.") }
            }
        }
    })
}

private enum class SubjectsTab(val label: String) { NOTES("Notes"), REVISIONS("Révisions") }

/** « Un regard par matière » : un onglet pour les moyennes Pronote, un pour les bilans de révision. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectsCard(rows: List<TodayDashboard.Row>, days: Int, period: String?) {
    var tab by rememberSaveable { mutableStateOf(SubjectsTab.NOTES) }
    SurfaceCard {
        Column(
            Modifier.drawBehind { drawRect(Brush.radialGradient(listOf(Color(0xFFEFE6FC), Color.Transparent), center = Offset(size.width, 0f), radius = size.width * .55f)) }
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(end = 12.dp)) {
                    Text("Un regard par matière", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        if (tab == SubjectsTab.NOTES) "Ta moyenne Pronote par matière" + (period?.let { ", $it" } ?: "")
                        else "Ce que tu retiens de tes J, sur les $days derniers jours",
                        color = JColors.Slate600, style = MaterialTheme.typography.bodySmall,
                    )
                }
                GlassTabs(SubjectsTab.entries, tab, { it.label }) { tab = it }
            }
            rows.forEach { row ->
                val color = subjectColor(row.subject.color)
                val notes = tab == SubjectsTab.NOTES
                val fraction = if (notes) ((row.grade ?: 0.0) / 20).toFloat() else (row.average ?: 0) / 100f
                val value = if (notes) row.grade?.let { String.format(Locale.FRANCE, "%.1f", it) } else row.average?.let { "$it %" }
                val unit = if (notes) (if (row.grade == null) "pas de note" else "/20")
                    else if (row.average != null) "retenu" else if (row.completed > 0) "J0 seulement" else "pas de bilan"
                val plural = if (row.completed > 1) "s" else ""
                Row(
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                ) {
                    SubjectArtwork(row.subject, Modifier.size(44.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(row.subject.name, fontWeight = FontWeight.SemiBold)
                        Text(if (notes) "Pronote" else "${row.completed} séance$plural terminée$plural",
                            style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
                        val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(450), label = "barre")
                        Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(9.dp).clip(RoundedCornerShape(5.dp)).background(color.copy(alpha = .14f))) {
                            if (animated > 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(animated).clip(RoundedCornerShape(5.dp)).background(color))
                        }
                    }
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 64.dp)) {
                        Text(value ?: "—", fontWeight = FontWeight.Bold, color = if (value == null) JColors.Slate600 else Color.Unspecified)
                        Text(unit, style = MaterialTheme.typography.labelSmall, color = JColors.Slate600)
                    }
                }
            }
        }
    }
}

/** Onglets en pilule façon « verre » : fond translucide, reflet clair, bulle blanche qui glisse. */
@Composable
private fun <T> GlassTabs(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val index = items.indexOf(selected)
    val target = bounds[index]
    val left by animateFloatAsState(target?.first ?: 0f, spring(dampingRatio = .72f, stiffness = 500f), label = "gauche")
    val width by animateFloatAsState(target?.second ?: 0f, spring(dampingRatio = .72f, stiffness = 500f), label = "largeur")
    val pill = RoundedCornerShape(percent = 50)
    Box(
        Modifier.shadow(10.dp, pill, ambientColor = Color(0x2234234A), spotColor = Color(0x2234234A))
            .clip(pill)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .75f), Color(0xFFF0EAFA).copy(alpha = .8f))))
            .border(1.dp, Color.White.copy(alpha = .8f), pill)
            .padding(4.dp)
            .selectableGroup(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.drawBehind {
                if (target == null) return@drawBehind
                val radius = CornerRadius(size.height / 2)
                // Ombre douce violette, puis bulle blanche et reflet en haut.
                drawRoundRect(Color(0x1F7542CF), Offset(left, 2.dp.toPx()), Size(width, size.height), radius)
                drawRoundRect(Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = .82f))), Offset(left, 0f), Size(width, size.height), radius)
                drawRoundRect(Color.White, Offset(left, 0f), Size(width, size.height), radius, style = Stroke(1.dp.toPx()))
                drawRoundRect(Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), endY = size.height * .5f),
                    Offset(left + width * .12f, 1.dp.toPx()), Size(width * .76f, size.height * .45f), radius)
            },
        ) {
            items.forEachIndexed { i, item ->
                val on = i == index
                Text(
                    label(item), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge,
                    color = if (on) Color(0xFF3F2A5C) else Color(0xFF7D7090),
                    modifier = Modifier.onPlaced { bounds[i] = it.positionInParent().x to it.size.width.toFloat() }
                        .clip(pill)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(item) })
                        .heightIn(min = 36.dp).padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }
        }
    }
}
