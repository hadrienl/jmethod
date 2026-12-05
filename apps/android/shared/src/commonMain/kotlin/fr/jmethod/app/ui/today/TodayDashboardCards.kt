package fr.jmethod.app.ui.today

import androidx.compose.foundation.Canvas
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
        if (summary.subjects.isNotEmpty()) SurfaceCard {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Un regard par matière", style = MaterialTheme.typography.titleMedium)
                Text("Rappel moyen de tes bilans sur cette période", color = JColors.Slate600, style = MaterialTheme.typography.bodySmall)
                summary.subjects.forEach { row ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SubjectArtwork(row.subject, Modifier.size(44.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.subject.name, fontWeight = FontWeight.SemiBold)
                            Text("${row.completed} séance${if (row.completed > 1) "s" else ""} terminée${if (row.completed > 1) "s" else ""}", style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
                            LinearProgressIndicator(progress = { (row.average ?: 0) / 100f }, color = subjectColor(row.subject.color),
                                trackColor = subjectColor(row.subject.color).copy(alpha = .1f), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                        }
                        Text(row.average?.let { "$it %" } ?: "—", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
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
