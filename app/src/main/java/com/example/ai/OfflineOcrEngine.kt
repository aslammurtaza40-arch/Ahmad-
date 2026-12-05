package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrResult(
    val extractedText: String,
    val detectedScripts: List<String>,
    val urduOcrAvailable: Boolean
)

class OfflineOcrEngine(private val context: Context) {

    companion object {
        private const val TAG = "OfflineOcrEngine"
        private const val MAX_IMAGE_DIM = 1280
    }

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    suspend fun extractTextFromUri(imageUri: Uri): Result<OcrResult> = withContext(Dispatchers.IO) {
        var bitmap: Bitmap? = null
        try {
            bitmap = decodeDownscaledBitmap(imageUri)
                ?: return@withContext Result.failure(
                    IllegalStateException("चुनी गई इमेज लोड नहीं हो सकी।")
                )

            val inputImage = InputImage.fromBitmap(bitmap, 0)

            // 1. Offline bundled Devanagari (Hindi) + Latin (English) via ML Kit
            val devanagariText = runCatching { recognizeWithMlKit(devanagariRecognizer, inputImage) }
                .onFailure { Log.w(TAG, "Devanagari OCR warning", it) }
                .getOrDefault("")

            val latinText = runCatching { recognizeWithMlKit(latinRecognizer, inputImage) }
                .onFailure { Log.w(TAG, "Latin OCR warning", it) }
                .getOrDefault("")

            // 2. Offline Urdu via Tesseract4Android if urd.traineddata was downloaded
            val urduFile = File(File(context.filesDir, "tessdata"), ModelDownloadManager.URDU_TESSDATA_FILE_NAME)
            val urduAvailable = urduFile.exists() && urduFile.length() > 100_000L
            val urduText = if (urduAvailable) {
                runCatching { recognizeUrduWithTesseract(bitmap) }
                    .onFailure { Log.w(TAG, "Tesseract Urdu OCR warning", it) }
                    .getOrDefault("")
            } else ""

            val scripts = mutableListOf<String>()
            val hasDevanagariChars = devanagariText.any { it in '\u0900'..'\u097F' }
            val hasUrduChars = urduText.any { it in '\u0600'..'\u06FF' }
            val hasLatinChars = latinText.any { it in 'A'..'Z' || it in 'a'..'z' }

            val combinedText = buildString {
                if (hasDevanagariChars && devanagariText.isNotBlank()) {
                    scripts.add("Hindi (Devanagari)")
                    append(devanagariText.trim())
                }
                if (hasUrduChars && urduText.isNotBlank()) {
                    scripts.add("Urdu")
                    if (isNotEmpty()) append("\n\n")
                    append(urduText.trim())
                }
                if (!hasDevanagariChars && latinText.isNotBlank()) {
                    scripts.add("English")
                    if (isNotEmpty()) append("\n\n")
                    append(latinText.trim())
                } else if (hasDevanagariChars && hasLatinChars && latinText.isNotBlank()) {
                    // Devanagari ML Kit recognizer already reads Latin, only append if Latin found substantially more
                    if (latinText.length > devanagariText.length + 20) {
                        scripts.add("English")
                        if (isNotEmpty()) append("\n\n")
                        append(latinText.trim())
                    } else {
                        scripts.add("English")
                    }
                }
                if (isBlank()) {
                    val fallback = devanagariText.ifBlank { latinText }.ifBlank { urduText }.trim()
                    if (fallback.isNotBlank()) append(fallback)
                }
            }.trim()

            Result.success(
                OcrResult(
                    extractedText = combinedText,
                    detectedScripts = scripts.distinct(),
                    urduOcrAvailable = urduAvailable
                )
            )
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM during OCR", e)
            Result.failure(IllegalStateException("इमेज बहुत बड़ी है और RAM कम है। कृपया छोटी इमेज चुनें।"))
        } catch (e: Exception) {
            Log.e(TAG, "OCR failed", e)
            Result.failure(e)
        } finally {
            bitmap?.recycle()
        }
    }

    private suspend fun recognizeWithMlKit(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                if (cont.isActive) cont.resume(visionText.text.orEmpty())
            }
            .addOnFailureListener { exc ->
                if (cont.isActive) cont.resumeWithException(exc)
            }
    }

    private fun recognizeUrduWithTesseract(bitmap: Bitmap): String {
        val tess = TessBaseAPI()
        return try {
            val dataPath = context.filesDir.absolutePath + "/"
            val initialized = tess.init(dataPath, "urd")
            if (!initialized) return ""
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            tess.setImage(bitmap)
            tess.utF8Text.orEmpty()
        } finally {
            runCatching { tess.recycle() }
        }
    }

    private fun decodeDownscaledBitmap(uri: Uri): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while (rawW / sampleSize > MAX_IMAGE_DIM || rawH / sampleSize > MAX_IMAGE_DIM) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }

    fun close() {
        runCatching { latinRecognizer.close() }
        runCatching { devanagariRecognizer.close() }
    }
}
