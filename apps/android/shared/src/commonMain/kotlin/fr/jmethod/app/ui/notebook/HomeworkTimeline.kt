package fr.jmethod.app.ui.notebook

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.jmethod.app.domain.AgendaDueGroup
import fr.jmethod.app.ui.theme.JColors
import fr.jmethod.app.ui.theme.JShapes
import fr.jmethod.app.ui.theme.JSpacing

/** Largeur de contenu à partir de laquelle les titres de groupe passent dans une frise à gauche. */
internal val TimelineWideWidth = 760.dp
private val HeadWidth = 180.dp
private val RailWidth = 36.dp
private val SideWidth = 190.dp

private fun accent(group: AgendaDueGroup) = when (group) {
    AgendaDueGroup.LATE -> JColors.Rose700
    AgendaDueGroup.TODAY -> JColors.Violet700
    else -> JColors.Slate300
}

/**
 * Un groupe de la frise. Grand écran : titre et date à gauche, ligne verticale avec un point, cartes à droite.
 * Petit écran : titre et date en en-tête, cartes dessous.
 */
@Composable
internal fun HomeworkTimelineGroup(
    group: AgendaDueGroup,
    subtitle: String,
    wide: Boolean,
    last: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val titleColor = if (group == AgendaDueGroup.LATE) JColors.Rose700 else JColors.Slate700
    if (!wide) {
        Column(verticalArrangement = Arrangement.spacedBy(JSpacing.m)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(JSpacing.s),
                modifier = Modifier.padding(top = JSpacing.s).semantics(mergeDescendants = true) { heading() }) {
                Text(group.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = titleColor)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = JColors.Slate500,
                    modifier = Modifier.padding(bottom = 2.dp))
            }
            content()
        }
        return
    }
    val line = JColors.Slate200
    val dot = accent(group)
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = (HeadWidth + RailWidth / 2).toPx()
            val top = 15.dp.toPx()
            drawLine(line, Offset(x, if (last) 0f else 0f), Offset(x, if (last) top else size.height), 2.dp.toPx())
            drawCircle(Color.White, 6.dp.toPx(), Offset(x, top))
            drawCircle(dot, 6.dp.toPx(), Offset(x, top), style = Stroke(3.dp.toPx()))
        },
    ) {
        Column(Modifier.width(HeadWidth).semantics(mergeDescendants = true) { heading() }, horizontalAlignment = Alignment.End) {
            Text(group.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = titleColor, textAlign = TextAlign.End)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = JColors.Slate500, textAlign = TextAlign.End)
        }
        Spacer(Modifier.width(RailWidth))
        Column(Modifier.weight(1f).padding(bottom = JSpacing.xl), verticalArrangement = Arrangement.spacedBy(JSpacing.m), content = content)
    }
}

/**
 * Carte d’un devoir : matière et consigne d’un côté, échéance et suivi de l’autre (dessous sur petit écran).
 * La consigne est coupée à trois lignes ; toucher la carte l’ouvre en entier avec ses liens et pièces jointes.
 */
@Composable
internal fun HomeworkTimelineCard(
    key: String,
    subject: String,
    color: Color,
    description: String,
    dueLabel: String,
    late: Boolean,
    wide: Boolean,
    documents: Int,
    status: @Composable () -> Unit,
    details: @Composable ColumnScope.() -> Unit = {},
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    var open by rememberSaveable(key) { mutableStateOf(false) }
    val main: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier.clickable(onClickLabel = if (open) "Réduire la consigne" else "Lire toute la consigne", role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Consigne entière" else "Consigne résumée" }
                .padding(horizontal = JSpacing.l, vertical = JSpacing.m),
            verticalArrangement = Arrangement.spacedBy(JSpacing.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(JSpacing.s)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                Text(subject.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold,
                    letterSpacing = .6.sp, color = JColors.Slate900, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(description.ifEmpty { "Travail à faire" }, style = MaterialTheme.typography.bodyLarge, color = JColors.Slate700,
                maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            if (open) details()
            else if (documents > 0) Text("$documents document${if (documents > 1) "s" else ""} joint${if (documents > 1) "s" else ""}",
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = JColors.Violet800,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(JColors.Violet50).padding(horizontal = 10.dp, vertical = 4.dp))
            extra()
        }
    }
    val due: @Composable () -> Unit = {
        Column(horizontalAlignment = if (wide) Alignment.CenterHorizontally else Alignment.Start, modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Text("Pour le", style = MaterialTheme.typography.bodySmall, color = JColors.Slate500)
            Text(dueLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                color = if (late) JColors.Rose700 else JColors.Slate700, textAlign = if (wide) TextAlign.Center else TextAlign.Start)
        }
    }
    val shape = JShapes.card
    val card = Modifier.fillMaxWidth().clip(shape).background(Color.White).border(1.dp, JColors.Slate200, shape)
    if (wide) {
        Row(card.height(IntrinsicSize.Min)) {
            main(Modifier.weight(1f))
            Box(Modifier.width(1.dp).fillMaxHeight().background(JColors.Slate200))
            Column(Modifier.width(SideWidth).fillMaxHeight().padding(JSpacing.m),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(JSpacing.s, Alignment.CenterVertically)) {
                due()
                status()
            }
        }
    } else {
        Column(card) {
            main(Modifier.fillMaxWidth())
            Box(Modifier.fillMaxWidth().height(1.dp).background(JColors.Slate200))
            Row(Modifier.fillMaxWidth().padding(horizontal = JSpacing.l, vertical = JSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { due() }
                status()
            }
        }
    }
}

/** « Déclarer fait », ou la coche verte qui annule d’un toucher. Suivi gardé sur cet appareil. */
@Composable
internal fun DeclareDoneButton(done: Boolean, onChange: (Boolean) -> Unit) {
    if (done) {
        Row(
            Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50)).background(JColors.Emerald50)
                .clickable(onClickLabel = "Annuler : remettre à faire", role = Role.Button) { onChange(false) }
                .semantics { stateDescription = "Fait" }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = JColors.Emerald700, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Fait", fontWeight = FontWeight.Bold, color = JColors.Emerald700)
        }
    } else {
        OutlinedButton(
            onClick = { onChange(true) },
            border = BorderStroke(1.5.dp, JColors.Violet700),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = JColors.Violet800, containerColor = Color.White),
            modifier = Modifier.heightIn(min = 40.dp),
        ) { Text("Déclarer fait", fontWeight = FontWeight.SemiBold) }
    }
}

/** Devoir non suivi sur cet appareil : on montre seulement ce que Pronote en dit. */
@Composable
internal fun PronoteDoneStatus(remoteDone: Boolean?) {
    if (remoteDone == true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = JColors.Emerald700, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Fait sur Pronote", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = JColors.Emerald700)
        }
    } else {
        Text(if (remoteDone == false) "À faire" else "Statut inconnu", style = MaterialTheme.typography.bodySmall, color = JColors.Slate500)
    }
}
