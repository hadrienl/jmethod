package fr.jmethod.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.AtomicFile
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/** Lecture locale des copies. Modèle français tessdata_fast 4.1.0, livré avec l’application. */
internal object AndroidAssessmentOcr {
    private const val MODEL = "fra.traineddata"

    fun recognize(context: Context, file: File): List<String> = runCatching {
        val root = installedModel(context)
        val image = decode(file) ?: return emptyList()
        try {
            val engine = TessBaseAPI()
            try {
                if (!engine.init(root.absolutePath, "fra")) return emptyList()
                engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                engine.setImage(image)
                engine.getUTF8Text().orEmpty().lineSequence().map(String::trim).filter(String::isNotBlank).take(500).toList()
            } finally {
                engine.recycle()
            }
        } finally {
            image.recycle()
        }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun installedModel(context: Context): File {
        val root = File(context.noBackupFilesDir, "assessment-ocr-4.1.0")
        val dir = File(root, "tessdata").apply { mkdirs() }
        val model = File(dir, MODEL)
        if (!model.isFile || model.length() == 0L) {
            val destination = AtomicFile(model)
            val output = destination.startWrite()
            try {
                context.assets.open("tessdata/$MODEL").use { it.copyTo(output) }
                destination.finishWrite(output)
            } catch (error: Exception) {
                destination.failWrite(output)
                throw error
            }
        }
        return root
    }

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth < 1 || bounds.outHeight < 1) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 3000) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val orientation = runCatching {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val transform = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { transform.setRotate(90f); transform.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { transform.setRotate(-90f); transform.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        } catch (error: Exception) {
            bitmap.recycle()
            throw error
        }
    }
}
