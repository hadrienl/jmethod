package fr.jmethod.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Quelques icônes Material (tracés 24 × 24) absentes du jeu d’icônes de base, sans dépendre des
 * icônes étendues. Toutes pleines, comme celles de la barre de navigation.
 */
object JIcons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

    /**
     * Monogramme Méthodolo J (calque avant de l’icône d’application, 108 × 108) : un « J » blanc au trait
     * arrondi et un point citron. Même tracé que `ic_launcher_foreground.xml`.
     */
    val Monogram: ImageVector = ImageVector.Builder("Monogram", 108.dp, 108.dp, 108f, 108f)
        .addPath(
            addPathNodes("M68,33L68,61A14,14 0,0 1,40 61"),
            stroke = SolidColor(Color.White), strokeLineWidth = 11f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        .addPath(addPathNodes("M35,40a8,8 0,1 1,16 0a8,8 0,1 1,-16 0z"), fill = SolidColor(Color(0xFFD9F99D)))
        .build()

    /** Flamme du journal des journées, silhouette statique. */
    val Flame = icon("Flame", "M13,2C14,7 8,8 10,12C7,11 6,9 6,7C2,12 3,17 6,20C9,23 15,23 18,20C23,15 19,8 13,2ZM12,20C9,20 8,18 9,16C10,14 12,14 13,11C14,14 17,17 15,19C14,20 13,20 12,20Z")

    /** Progrès : trois barres montantes. */
    val Stats = icon("Stats", "M4,13h4v7H4zM10,8h4v12h-4zM16,4h4v16h-4z")

    /** Cours : livre ouvert (« menu_book »). */
    val Book = icon(
        "Book",
        "M21,5c-1.11,-0.35 -2.33,-0.5 -3.5,-0.5c-1.95,0 -4.05,0.4 -5.5,1.5c-1.45,-1.1 -3.55,-1.5 -5.5,-1.5S2.45,4.9 1,6v14.65" +
            "c0,0.25 0.25,0.5 0.5,0.5c0.1,0 0.15,-0.05 0.25,-0.05C3.1,20.45 5.05,20 6.5,20c1.95,0 4.05,0.4 5.5,1.5c1.35,-0.85 3.8,-1.5 5.5,-1.5" +
            "c1.65,0 3.35,0.3 4.75,1.05c0.1,0.05 0.15,0.05 0.25,0.05c0.25,0 0.5,-0.25 0.5,-0.5V6C22.4,5.55 21.75,5.25 21,5zM21,18.5" +
            "c-1.1,-0.35 -2.3,-0.5 -3.5,-0.5c-1.7,0 -4.15,0.65 -5.5,1.5V8c1.35,-0.85 3.8,-1.5 5.5,-1.5c1.2,0 2.4,0.15 3.5,0.5V18.5z",
    )

    /** Cahier de textes : fiche de travail (« assignment »). */
    val Notebook = icon(
        "Notebook",
        "M19,3h-4.18C14.4,1.84 13.3,1 12,1c-1.3,0 -2.4,0.84 -2.82,2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5" +
            "c0,-1.1 -0.9,-2 -2,-2zM12,3c0.55,0 1,0.45 1,1s-0.45,1 -1,1 -1,-0.45 -1,-1 0.45,-1 1,-1zM14,17H7v-2h7v2zM17,13H7v-2h10v2z" +
            "M17,9H7V7h10v2z",
    )

    /** Pièce jointe (« attach_file »). */
    val Attachment = icon(
        "Attachment",
        "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5c0,0.55 -0.45,1 -1,1" +
            "s-1,-0.45 -1,-1V6H10v9.5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5" +
            "c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z",
    )

    /** Lien externe (« link »). */
    val Link = icon(
        "Link",
        "M3.9,12c0,-1.71 1.39,-3.1 3.1,-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1,-1.39 -3.1,-3.1zM8,13h8v-2H8" +
            "v2zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5,-2.24 5,-5s-2.24,-5 -5,-5z",
    )

    /** Établissement / premier cours (« school »). */
    val School = icon("School", "M5,13.18v4L12,21l7,-3.82v-4L12,17l-7,-3.82zM12,3L1,9l11,6 9,-4.91V17h2V9L12,3z")

    /** Document (« description »). */
    val Document = icon(
        "Document",
        "M14,2H6c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8l-6,-6zM16,18H8v-2h8v2zM16,14H8v-2h8v2z" +
            "M13,9V3.5L18.5,9H13z",
    )

    /** PDF (« picture_as_pdf »). */
    val Pdf = icon(
        "Pdf",
        "M20,2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM11.5,9.5c0,0.83 -0.67,1.5 -1.5,1.5" +
            "H9v2H7.5V7H10c0.83,0 1.5,0.67 1.5,1.5v1zM16.5,11.5c0,0.83 -0.67,1.5 -1.5,1.5h-2.5V7H15c0.83,0 1.5,0.67 1.5,1.5v3z" +
            "M20.5,8.5H19v1h1.5V11H19v2h-1.5V7h3v1.5zM9,9.5h1v-1H9v1zM4,6H2v14c0,1.1 0.9,2 2,2h14v-2H4V6zM14,11.5h1v-3h-1v3z",
    )

    /** Image (« image »). */
    val Image = icon(
        "Image",
        "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6" +
            "H5l3.5,-4.5z",
    )
}
