package fr.jmethod.app.ui.today

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import fr.jmethod.app.model.Subject
import fr.jmethod.app.model.DEFAULT_SUBJECTS
import fr.jmethod.app.domain.SubjectMatcher
import fr.jmethod.app.resources.*
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SubjectArtwork(subject: Subject?, modifier: Modifier = Modifier) {
    val key = subject?.let { SubjectMatcher.match(it.name, DEFAULT_SUBJECTS)?.id ?: it.id }
    val resource = when (key) {
        "maths" -> Res.drawable.subject_maths
        "francais" -> Res.drawable.subject_francais
        "physique-chimie" -> Res.drawable.subject_physique_chimie
        "histoire-geo" -> Res.drawable.subject_histoire_geo
        "espagnol" -> Res.drawable.subject_espagnol
        "anglais" -> Res.drawable.subject_anglais
        "svt" -> Res.drawable.subject_svt
        "musique" -> Res.drawable.subject_musique
        "techno" -> Res.drawable.subject_techno
        "arts-plastiques" -> Res.drawable.subject_arts_plastiques
        else -> Res.drawable.subject_generic
    }
    Image(painterResource(resource), contentDescription = null, modifier = modifier)
}
