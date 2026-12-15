package fr.jmethod.app.ui.platform

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

@Composable
actual fun SystemBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

actual fun animationsEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled()

actual fun decodeImage(file: File, maxSide: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

actual fun openPdf(file: File): PdfPages? = runCatching {
    val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    object : PdfPages {
        override val pageCount: Int = renderer.pageCount

        private fun image(index: Int, width: Int, forOcr: Boolean = false): Bitmap =
            renderer.openPage(index).use { page ->
                val scale = width.toFloat() / page.width
                val factor = if (forOcr) minOf(scale, 2600f / page.height) else scale
                val actualWidth = if (forOcr) (page.width * factor).toInt().coerceAtLeast(1) else width
                val height = (page.height * factor).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(actualWidth, height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }

        override fun render(index: Int, width: Int): ImageBitmap? =
            runCatching { image(index, width).asImageBitmap() }.getOrNull()

        override fun writePng(index: Int, width: Int, file: File): Boolean = runCatching {
            val bitmap = image(index, width, forOcr = true)
            try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            finally { bitmap.recycle() }
        }.getOrDefault(false)

        override fun close() {
            runCatching { renderer.close() }
        }
    }
}.getOrNull()

@Composable
actual fun VerticalScrollbar(state: androidx.compose.foundation.ScrollState, modifier: androidx.compose.ui.Modifier) = Unit

@Composable
actual fun VerticalScrollbar(state: androidx.compose.foundation.lazy.LazyListState, modifier: androidx.compose.ui.Modifier) = Unit

@Composable
actual fun HorizontalScrollbar(state: androidx.compose.foundation.ScrollState, modifier: androidx.compose.ui.Modifier) = Unit

actual fun androidx.compose.ui.Modifier.escapeToBack(): androidx.compose.ui.Modifier = this
