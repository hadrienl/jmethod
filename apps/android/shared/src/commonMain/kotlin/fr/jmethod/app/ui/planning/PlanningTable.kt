package fr.jmethod.app.ui.planning

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.jmethod.app.domain.FrenchDates
import fr.jmethod.app.domain.PlanningModel
import fr.jmethod.app.domain.sentenceCase
import fr.jmethod.app.ui.components.AdaptiveSheet
import fr.jmethod.app.ui.components.Pill
import fr.jmethod.app.ui.components.SheetMode
import fr.jmethod.app.ui.components.SubjectDot
import fr.jmethod.app.ui.components.SubjectStripe
import fr.jmethod.app.ui.components.subjectColor
import fr.jmethod.app.ui.platform.HorizontalScrollbar
import fr.jmethod.app.ui.theme.JColors
import fr.jmethod.app.ui.theme.JShapes
import fr.jmethod.app.ui.theme.JSpacing
import fr.jmethod.app.ui.theme.tabular
import java.time.LocalDate

/**
 * Mesures communes à l’en-tête et au corps du tableau, pour que les colonnes restent alignées.
 * En dp de [density], qui porte le zoom : cases et textes grandissent ensemble.
 */
internal class PlanningTableMetrics(
    val density: Density,
    val columnPx: Int,
    private val spare: Int,
    val row: Dp,
    /** Hauteur à toucher, jamais réduite par le zoom : cours Pronote et boutons du mois. */
    val touch: Dp,
    /** Seuils de la barre des jours en pixels, indépendants du zoom. */
    val pullThreshold: Float,
    val mouseSlop: Float,
) {
    /** Les pixels restants vont aux premières colonnes : le tableau remplit exactement la largeur, sans défiler. */
    fun column(index: Int): Dp = with(density) { (columnPx + if (index < spare) 1 else 0).toDp() }

    val total: Dp get() = with(density) { (columnPx * 7 + spare).toDp() }
}

internal val PlanningColumnMin = 104.dp

/** Au moins quatre lignes : un vrai tableau, même avec peu de J. */
private const val MinRows = 4

@Composable
internal fun planningTableMetrics(width: Dp, days: Int, zoom: Float = 1f): PlanningTableMetrics {
    val density = LocalDensity.current
    val scale = density.fontScale.coerceAtLeast(1f)
    val zoomed = Density(density.density * zoom, density.fontScale)
    // Le bord de 1 dp est arrondi de chaque côté, à la densité du tableau : sans cela, un pixel de trop ferait défiler.
    val available = with(density) { width.roundToPx() } - 2 * with(zoomed) { 1.dp.roundToPx() }
    val fit = available / days
    val base = maxOf(fit, with(density) { PlanningColumnMin.roundToPx() })
    // Jamais plus étroit que l’écran : en dézoomant, seules la hauteur et le texte diminuent. Un seul jour reste à l’écran.
    val column = if (days == 1) fit else maxOf(fit, (base * zoom).toInt())
    return PlanningTableMetrics(
        zoomed, column, if (column == fit) available - fit * days else 0, 88.dp * scale, 48.dp * scale / zoom.coerceAtMost(1f),
        pullThreshold = with(density) { 96.dp.toPx() }, mouseSlop = with(density) { 6.dp.toPx() },
    )
}

private val Line = JColors.Slate200

private fun tint(hex: String?, alpha: Float): Color = (hex?.let(::subjectColor) ?: JColors.Slate400).copy(alpha = alpha).compositeOver(Color.White)

/** Ton foncé de la matière, lisible sur son fond teinté même si la couleur choisie est très claire. */
private fun ink(hex: String): Color = lerp(subjectColor(hex), JColors.Slate900, 0.65f)

/** Cadres anguleux, comme un calendrier de bureau. */
private val Corner = RoundedCornerShape(2.dp)

/** Bord gauche droit : le liseré garde la même épaisseur sur toute la hauteur. */
private val BlockShape = RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)
private val TableCorner = 3.dp

/** Titre accessible d’un jour : « Lundi 30 mars, 2 séances ». */
private fun spokenDay(day: PlanningModel.Day) = "${day.accessibilityHeading.sentenceCase()}, ${day.countLabel.replace(" · Aujourd’hui", ", aujourd’hui")}"

/** En-tête des jours, qui reste visible pendant le défilement. */
@Composable
internal fun PlanningTableHeader(
    days: List<PlanningModel.Day>,
    metrics: PlanningTableMetrics,
    horizontal: ScrollState,
    pull: MutableFloatState,
    onMove: (Int) -> Unit,
    onOpenDay: ((String) -> Unit)?,
) {
    val shape = RoundedCornerShape(topStart = TableCorner, topEnd = TableCorner)
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).clip(shape).background(Color.White).border(1.dp, Line, shape).padding(1.dp)) {
        Row(Modifier.weight(1f).dragDays(metrics, horizontal, pull, onMove).followPull(metrics, pull).horizontalScroll(horizontal, enabled = false)) {
            days.forEachIndexed { index, day ->
                val date = LocalDate.parse(day.date)
                Column(
                    Modifier.width(metrics.column(index))
                        .let { if (onOpenDay != null) it.clickable(onClickLabel = "Voir ce jour") { onOpenDay(day.date) } else it }
                        .heightIn(min = 56.dp)
                        .clearAndSetSemantics {
                            contentDescription = spokenDay(day)
                            heading()
                            if (onOpenDay != null) {
                                role = Role.Button
                                onClick("Voir ce jour") { onOpenDay(day.date); true }
                            }
                        }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (days.size == 1) {
                        Text(day.heading.sentenceCase(), style = MaterialTheme.typography.titleMedium, color = if (day.isToday) JColors.Violet800 else JColors.Slate900, textAlign = TextAlign.Center)
                        Text(day.countLabel, style = MaterialTheme.typography.bodySmall, color = JColors.Slate600)
                        return@Column
                    }
                    Text(FrenchDates.weekdayShortDay(date).substringBefore(' ').sentenceCase(), style = MaterialTheme.typography.labelMedium, color = JColors.Slate600)
                    Text(
                        "${date.dayOfMonth}", style = MaterialTheme.typography.titleMedium.tabular(), fontWeight = FontWeight.Bold,
                        color = if (day.isToday) Color.White else JColors.Slate900, textAlign = TextAlign.Center,
                        modifier = Modifier.clip(CircleShape).background(if (day.isToday) JColors.Violet700 else Color.Transparent).padding(horizontal = 8.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/**
 * Une case par J (aucune heure pour un J), ou, dans l’onglet Emploi du temps, les seuls cours Pronote du jour.
 */
@Composable
internal fun PlanningTableBody(
    days: List<PlanningModel.Day>,
    metrics: PlanningTableMetrics,
    horizontal: ScrollState,
    pull: MutableFloatState,
    onOpenRevision: (String) -> Unit,
    onOpenEvent: (PlanningModel.EventLine) -> Unit,
    timetable: Boolean = false,
    /** Hauteur visible sous l’en-tête (px), que les lignes se partagent pour remplir l’écran. */
    fillHeightPx: Int? = null,
) {
    val rows = if (timetable) 0 else maxOf(MinRows, days.maxOf { it.tiles.size })
    val lessons = if (timetable) days.maxOf { it.events.size } else 0
    // Les cours s’étirent pour remplir l’écran, sans jamais passer sous la hauteur tactile.
    val lessonHeight = fillHeightPx?.takeIf { lessons > 0 }?.let { px ->
        with(LocalDensity.current) { maxOf(metrics.touch, (px.toDp() - 8.dp) / lessons) }
    } ?: metrics.touch
    // Les lignes de J s’étirent elles aussi jusqu’en bas de l’écran.
    val rowHeight = fillHeightPx?.takeIf { rows > 0 }?.let { px ->
        with(LocalDensity.current) { maxOf(metrics.row, (px.toDp() - 4.dp) / rows) }
    } ?: metrics.row
    val shape = RoundedCornerShape(bottomStart = TableCorner, bottomEnd = TableCorner)
    Column(Modifier.fillMaxWidth().clip(shape).background(Color.White).border(1.dp, Line, shape).padding(1.dp)) {
        Row(Modifier.followPull(metrics, pull).horizontalScroll(horizontal)) {
            days.forEachIndexed { index, day ->
                val weekend = LocalDate.parse(day.date).dayOfWeek.value >= 6
                Column(
                    Modifier.width(metrics.column(index)).semantics { isTraversalGroup = true }
                        .background(if (day.isToday) JColors.Violet50 else if (weekend) JColors.Slate50 else Color.White)
                        .drawBehind {
                            if (index > 0) drawLine(Line, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx())
                            for (row in 1..if (lessons > 0 || rows == 0) rows else rows - 1) {
                                val y = (rowHeight * row).toPx()
                                drawLine(Line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                            }
                        },
                ) {
                    if (rows > 0) Column(Modifier.fillMaxWidth().height(rowHeight * rows)) {
                        if (days.size == 1 && day.tiles.isEmpty() && day.empty != null) {
                            Text(day.empty, style = MaterialTheme.typography.bodyMedium, color = JColors.Slate600, modifier = Modifier.padding(JSpacing.l))
                        }
                        day.tiles.forEach { RevisionCard(it, day, Modifier.fillMaxWidth().height(rowHeight).padding(2.dp), onOpenRevision) }
                    }
                    if (timetable) {
                        Column(Modifier.fillMaxWidth().height(lessonHeight * maxOf(lessons, 1) + 4.dp).padding(top = 2.dp)) {
                            day.events.forEach { EventLineRow(it, day, Modifier.fillMaxWidth().height(lessonHeight).padding(horizontal = 2.dp, vertical = 1.dp), onOpenEvent, tall = lessonHeight >= 72.dp) }
                        }
                    }
                }
            }
        }
        if (timetable && lessons == 0) Text("Aucun cours Pronote cette semaine.", style = MaterialTheme.typography.bodyMedium,
            color = JColors.Slate600, modifier = Modifier.padding(JSpacing.l))
        if (horizontal.maxValue in 1 until Int.MAX_VALUE) HorizontalScrollbar(horizontal, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RevisionCard(tile: PlanningModel.Tile, day: PlanningModel.Day, modifier: Modifier, onOpen: (String) -> Unit) {
    Row(
        modifier.clip(BlockShape).background(tint(tile.subject.color, if (tile.done) 0.08f else 0.22f))
            .clickable(onClickLabel = "Ouvrir la séance") { onOpen(tile.revisionId) }
            .clearAndSetSemantics {
                contentDescription = "${day.accessibilityHeading}, ${tile.accessibilityLabel}"
                role = Role.Button
                onClick("Ouvrir la séance") { onOpen(tile.revisionId); true }
            },
    ) {
        SubjectStripe(tile.subject.color)
        Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 6.dp, vertical = 3.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tile.done) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = JColors.Emerald700, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                }
                Text("${tile.stepLabel} · ${tile.subjectName}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = if (tile.done) JColors.Slate600 else ink(tile.subject.color), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(tile.title, style = MaterialTheme.typography.labelMedium, color = if (tile.done) JColors.Slate600 else JColors.Slate900, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(tile.phaseLine, style = MaterialTheme.typography.labelSmall, color = if (tile.done) JColors.Slate600 else ink(tile.subject.color), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun spokenEvent(line: PlanningModel.EventLine): String = with(line.event) {
    listOfNotNull(
        subjectName, if (endTime.isBlank()) startTime.takeIf { it.isNotBlank() } else "de $startTime à $endTime",
        room?.takeIf { it.isNotBlank() }?.let { "salle $it" }, if (isCancelled) "annulé" else null,
    ).joinToString(", ")
}

@Composable
private fun EventLineRow(line: PlanningModel.EventLine, day: PlanningModel.Day, modifier: Modifier, onOpen: (PlanningModel.EventLine) -> Unit, tall: Boolean = false) {
    val cancelled = line.event.isCancelled
    Row(
        modifier.clip(Corner).background(Color.White).border(1.dp, Line, Corner)
            .clickable(onClickLabel = "Voir le cours") { onOpen(line) }
            .clearAndSetSemantics {
                contentDescription = "${day.accessibilityHeading}, cours, ${spokenEvent(line)}"
                role = Role.Button
                onClick("Voir le cours") { onOpen(line); true }
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubjectDot(line.subjectColor, 7.dp)
        Spacer(Modifier.width(5.dp))
        Column {
            Text(line.event.subjectName, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (cancelled) JColors.Slate600 else JColors.Slate900, textDecoration = if (cancelled) TextDecoration.LineThrough else null)
            val time = if (tall && line.event.endTime.isNotBlank()) "${line.event.startTime} – ${line.event.endTime}" else line.event.startTime
            Text(if (cancelled) "$time · Annulé" else time, style = MaterialTheme.typography.labelSmall.tabular(),
                color = if (cancelled) JColors.Rose800 else JColors.Slate600, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val room = line.event.room
            if (tall && !room.isNullOrBlank()) Text("Salle $room", style = MaterialTheme.typography.labelSmall, color = JColors.Slate500, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Détail d’un cours de l’emploi du temps. */
@Composable
internal fun EventSheet(line: PlanningModel.EventLine, onAdd: () -> Unit, onDismiss: () -> Unit) {
    val event = line.event
    AdaptiveSheet(onDismissRequest = onDismiss, wideMode = SheetMode.DIALOG) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = JSpacing.xl).padding(top = JSpacing.s, bottom = JSpacing.xl), verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SubjectDot(line.subjectColor)
                Spacer(Modifier.width(JSpacing.s))
                Text(event.subjectName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() },
                    textDecoration = if (event.isCancelled) TextDecoration.LineThrough else null)
                if (event.isCancelled) Pill("Annulé", JColors.Rose50, JColors.Rose800)
            }
            HorizontalDivider(color = Line)
            Detail("Date", FrenchDates.format(event.date, FrenchDates::weekdayDayMonth).sentenceCase())
            Detail("Horaire", if (event.endTime.isBlank()) event.startTime else "${event.startTime} – ${event.endTime}")
            Detail("Salle", event.room)
            Detail("Professeur", event.teacher)
            if (line.canAddCourse) {
                Button(onClick = onAdd, shape = JShapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(JSpacing.s))
                    Text("Ajouter ce cours", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = JColors.Slate600, modifier = Modifier.width(96.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = JColors.Slate900)
    }
}

/** Mois en grand tableau : les J dans leur case, « +n » ouvre le jour. */
@Composable
internal fun PlanningMonthTable(
    days: List<PlanningModel.Day>,
    metrics: PlanningTableMetrics,
    horizontal: ScrollState,
    pull: MutableFloatState,
    onMove: (Int) -> Unit,
    /** Écran tactile : jours, J et « +n » assez hauts pour le doigt. */
    touch: Boolean,
    onOpenDay: (String) -> Unit,
    onOpenRevision: (String) -> Unit,
    /** Hauteur visible (px) : les semaines s’étirent pour remplir l’écran et montrent alors plus de J. */
    fillHeightPx: Int? = null,
) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    var headerPx by remember { mutableIntStateOf(0) }
    val weeks = (days.size + 6) / 7
    val weekTarget = fillHeightPx?.let { px -> with(LocalDensity.current) { (px - headerPx).toDp() - 4.dp - 1.dp * weeks } / weeks }
    val dayHeight = if (touch) metrics.touch else 28.dp * scale
    val chipHeight = if (touch) metrics.touch else 34.dp * scale
    val shape = RoundedCornerShape(TableCorner)
    Column(Modifier.fillMaxWidth().clip(shape).background(Color.White).border(1.dp, Line, shape).padding(1.dp)) {
        Row(Modifier.fillMaxWidth().dragDays(metrics, horizontal, pull, onMove).followPull(metrics, pull).horizontalScroll(horizontal, enabled = false).clearAndSetSemantics {}
            .onSizeChanged { headerPx = it.height }) {
            days.take(7).forEachIndexed { index, day ->
                Text(FrenchDates.weekdayShortDay(LocalDate.parse(day.date)).substringBefore(' ').sentenceCase(), style = MaterialTheme.typography.labelMedium, color = JColors.Slate600,
                    textAlign = TextAlign.Center, modifier = Modifier.width(metrics.column(index)).padding(vertical = JSpacing.s))
            }
        }
        Column(Modifier.followPull(metrics, pull).horizontalScroll(horizontal)) {
            days.chunked(7).forEach { week ->
                HorizontalDivider(Modifier.width(metrics.total), color = Line)
                val natural = dayHeight * (if (week.any { it.tiles.size > 3 }) 2 else 1) + (chipHeight + 2.dp) * 3 + 14.dp
                val weekHeight = weekTarget?.let { maxOf(natural, it) } ?: natural
                // Semaine étirée : autant de J que la case en contient, la ligne « +n » restant réservée.
                val fit = if (weekHeight > natural) maxOf(3, ((weekHeight - 14.dp - dayHeight * 2) / (chipHeight + 2.dp)).toInt()) else 3
                Row {
                    week.forEachIndexed { index, day ->
                        val outside = day.outsideMonth == true
                        Column(
                            Modifier.width(metrics.column(index)).height(weekHeight)
                                .background(if (day.isToday) JColors.Violet50 else if (outside) JColors.Slate50 else Color.White)
                                .drawBehind { drawLine(Line, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx()) }
                                .padding(3.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().height(dayHeight).clip(JShapes.badge).clickable(onClickLabel = "Voir ce jour") { onOpenDay(day.date) }
                                    .clearAndSetSemantics {
                                        contentDescription = spokenDay(day)
                                        role = Role.Button
                                        onClick("Voir ce jour") { onOpenDay(day.date); true }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${LocalDate.parse(day.date).dayOfMonth}", style = MaterialTheme.typography.labelLarge.tabular(), fontWeight = FontWeight.Bold,
                                    color = if (day.isToday) Color.White else if (outside) JColors.Slate500 else JColors.Slate900,
                                    modifier = Modifier.clip(CircleShape).background(if (day.isToday) JColors.Violet700 else Color.Transparent).padding(horizontal = 7.dp, vertical = 1.dp),
                                )
                            }
                            day.tiles.take(fit).forEach { tile -> MonthChip(tile, day, Modifier.fillMaxWidth().height(chipHeight), onOpenRevision) }
                            if (day.tiles.size > fit) {
                                Text(
                                    "+${day.tiles.size - fit}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = JColors.Violet800, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().height(dayHeight).clip(JShapes.badge).clickable { onOpenDay(day.date) }
                                        .clearAndSetSemantics {
                                            val more = day.tiles.size - fit
                                            contentDescription = "${if (more == 1) "1 autre séance" else "$more autres séances"}, ${day.accessibilityHeading}"
                                            role = Role.Button
                                            onClick("Voir ce jour") { onOpenDay(day.date); true }
                                        }.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (horizontal.maxValue in 1 until Int.MAX_VALUE) HorizontalScrollbar(horizontal, Modifier.fillMaxWidth())
    }
}

@Composable
private fun MonthChip(tile: PlanningModel.Tile, day: PlanningModel.Day, modifier: Modifier, onOpen: (String) -> Unit) {
    Row(
        modifier.clip(BlockShape).background(tint(tile.subject.color, if (tile.done) 0.08f else 0.22f))
            .clickable(onClickLabel = "Ouvrir la séance") { onOpen(tile.revisionId) }
            .clearAndSetSemantics {
                contentDescription = "${day.accessibilityHeading}, ${tile.accessibilityLabel}"
                role = Role.Button
                onClick("Ouvrir la séance") { onOpen(tile.revisionId); true }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubjectStripe(tile.subject.color)
        Spacer(Modifier.width(5.dp))
        if (tile.done) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = JColors.Emerald700, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text("${tile.stepLabel} · ${tile.subjectName}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
            color = if (tile.done) JColors.Slate600 else ink(tile.subject.color), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LunchMarker(modifier: Modifier) {
    Box(
        modifier.clip(JShapes.badge).background(JColors.Slate200)
            .semantics { contentDescription = "Pause déjeuner" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(40.dp)) {
            val u = size.minDimension / 48f
            val outline = Path().apply {
                moveTo(11 * u, 9 * u)
                lineTo(11 * u, 18 * u)
                cubicTo(11 * u, 24.7f * u, 23 * u, 24.7f * u, 23 * u, 18 * u)
                lineTo(23 * u, 9 * u)
                moveTo(17 * u, 9 * u)
                lineTo(17 * u, 40 * u)
                moveTo(35 * u, 40 * u)
                lineTo(35 * u, 9 * u)
                cubicTo(31 * u, 11 * u, 29 * u, 17 * u, 29 * u, 23 * u)
                lineTo(29 * u, 26 * u)
                lineTo(35 * u, 26 * u)
            }
            drawPath(outline, JColors.Slate700, style = Stroke(width = 2.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
