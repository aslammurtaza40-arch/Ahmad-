package com.example.ai

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int
    ) : DownloadState

    data class Paused(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int
    ) : DownloadState

    data class Importing(val bytesCopied: Long, val totalBytes: Long) : DownloadState
    data class Completed(val file: File) : DownloadState
    data class Error(val message: String) : DownloadState
}

enum class NetworkType {
    UNMETERED_WIFI,
    METERED_MOBILE,
    OFFLINE
}

class ModelDownloadManager(private val context: Context) {

    companion object {
        const val MODEL_DISPLAY_NAME = "Qwen2.5-0.5B-Instruct (Q3_K_M)"
        const val MODEL_FILE_NAME = "Qwen2.5-0.5B-Instruct-Q3_K_M.gguf"
        const val MODEL_URL =
            "https://huggingface.co/second-state/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q3_K_M.gguf"
        const val EXPECTED_MODEL_BYTES = 355_466_560L // ~355 MB
        private const val MIN_VALID_GGUF_BYTES = 50L * 1024L * 1024L // 50 MB sanity floor

        const val URDU_TESSDATA_FILE_NAME = "urd.traineddata"
        const val URDU_TESSDATA_URL =
            "https://github.com/tesseract-ocr/tessdata_fast/raw/main/urd.traineddata"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    private val tessdataDir: File
        get() = File(context.filesDir, "tessdata").apply { if (!exists()) mkdirs() }

    private val _modelDownloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val modelDownloadState: StateFlow<DownloadState> = _modelDownloadState.asStateFlow()

    private val _urduOcrDownloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val urduOcrDownloadState: StateFlow<DownloadState> = _urduOcrDownloadState.asStateFlow()

    private var activeDownloadJob: Job? = null

    fun getTargetModelFile(fileName: String = MODEL_FILE_NAME): File =
        File(modelsDir, fileName)

    fun getPartialModelFile(fileName: String = MODEL_FILE_NAME): File =
        File(modelsDir, "$fileName.part")

    fun getUrduTessdataFile(): File = File(tessdataDir, URDU_TESSDATA_FILE_NAME)

    fun hasValidUrduTessdata(): Boolean {
        val file = getUrduTessdataFile()
        return file.exists() && file.length() > 100_000L
    }

    fun getPartialDownloadBytes(): Long {
        val part = getPartialModelFile()
        return if (part.exists()) part.length() else 0L
    }

    fun findExistingValidModel(preferredFileName: String = MODEL_FILE_NAME): File? {
        val preferred = getTargetModelFile(preferredFileName)
        if (isValidGgufFile(preferred)) return preferred
        val defaultFile = getTargetModelFile(MODEL_FILE_NAME)
        if (isValidGgufFile(defaultFile)) return defaultFile
        val anyValid = modelsDir.listFiles()?.firstOrNull { file ->
            file.isFile && file.name.endsWith(".gguf", ignoreCase = true) && isValidGgufFile(file)
        }
        return anyValid
    }

    fun isValidGgufFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < MIN_VALID_GGUF_BYTES) return false
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(4)
                val read = fis.read(header)
                read == 4 &&
                    header[0] == 'G'.code.toByte() &&
                    header[1] == 'G'.code.toByte() &&
                    header[2] == 'U'.code.toByte() &&
                    header[3] == 'F'.code.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun checkNetworkType(): NetworkType {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return NetworkType.OFFLINE
        val caps = cm.getNetworkCapabilities(network) ?: return NetworkType.OFFLINE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkType.OFFLINE
        }
        return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            NetworkType.UNMETERED_WIFI
        } else {
            NetworkType.METERED_MOBILE
        }
    }

    fun getDeviceMemorySummary(): Pair<Long, Long> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val availMb = info.availMem / (1024L * 1024L)
        val totalMb = info.totalMem / (1024L * 1024L)
        return availMb to totalMb
    }

    fun isDevice64BitSupported(): Boolean {
        return Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" }
    }

    suspend fun downloadModel(jobToTrack: Job? = null) = withContext(Dispatchers.IO) {
        activeDownloadJob = jobToTrack ?: currentCoroutineContext()[Job]
        val finalFile = getTargetModelFile(MODEL_FILE_NAME)
        val partFile = getPartialModelFile(MODEL_FILE_NAME)

        try {
            if (isValidGgufFile(finalFile)) {
                _modelDownloadState.value = DownloadState.Completed(finalFile)
                return@withContext
            }

            var existingBytes = if (partFile.exists()) partFile.length() else 0L
            val requestBuilder = Request.Builder().url(MODEL_URL)
            if (existingBytes > 0L) {
                requestBuilder.header("Range", "bytes=$existingBytes-")
            }

            val response = client.newCall(requestBuilder.build()).execute()
            response.use { resp ->
                if (resp.code == 416) {
                    // Range not satisfiable: reset partial file and retry from 0
                    partFile.delete()
                    existingBytes = 0L
                    throw IllegalStateException("डाउनलोड रेज्यूमे प्वाइंट अमान्य था, कृपया पुनः प्रयास करें।")
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("सर्वर त्रुटि (HTTP ${resp.code}): मॉडल डाउनलोड नहीं हो सका।")
                }

                val isResumed = resp.code == 206
                if (!isResumed && existingBytes > 0L) {
                    partFile.delete()
                    existingBytes = 0L
                }

                val body = resp.body ?: throw IllegalStateException("मॉडल प्रतिक्रिया खाली मिली।")
                val contentLength = body.contentLength()
                val totalBytes = when {
                    isResumed && contentLength > 0L -> existingBytes + contentLength
                    contentLength > 0L -> contentLength
                    else -> EXPECTED_MODEL_BYTES
                }

                // Ensure enough internal storage space before downloading
                val freeSpace = modelsDir.usableSpace
                val remainingNeeded = (totalBytes - existingBytes).coerceAtLeast(0L)
                if (freeSpace < remainingNeeded + 32L * 1024L * 1024L) {
                    throw IllegalStateException(
                        "फोन स्टोरेज कम है। कम से कम ${(remainingNeeded / (1024 * 1024)) + 32} MB खाली जगह आवश्यक है।"
                    )
                }

                var downloaded = existingBytes
                val buffer = ByteArray(32 * 1024)
                var lastUiUpdate = 0L

                RandomAccessFile(partFile, "rw").use { raf ->
                    raf.seek(existingBytes)
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            raf.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 200L || downloaded >= totalBytes) {
                                lastUiUpdate = now
                                val pct = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else 0
                                _modelDownloadState.value = DownloadState.Downloading(
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    progressPercent = pct
                                )
                            }
                        }
                    }
                }

                if (!isValidGgufFile(partFile)) {
                    partFile.delete()
                    throw IllegalStateException("डाउनलोड की गई फ़ाइल वैध GGUF मॉडल नहीं है। कृपया पुनः प्रयास करें।")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                _modelDownloadState.value = DownloadState.Completed(finalFile)
            }
        } catch (ce: CancellationException) {
            val currentBytes = if (partFile.exists()) partFile.length() else 0L
            val pct = ((currentBytes * 100L) / EXPECTED_MODEL_BYTES).toInt().coerceIn(0, 99)
            _modelDownloadState.value = DownloadState.Paused(
                bytesDownloaded = currentBytes,
                totalBytes = EXPECTED_MODEL_BYTES,
                progressPercent = pct
            )
            throw ce
        } catch (e: Exception) {
            _modelDownloadState.value = DownloadState.Error(
                e.localizedMessage ?: "मॉडल डाउनलोड करने में त्रुटि हुई।"
            )
        }
    }

    fun pauseDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    suspend fun importModelFromUri(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        try {
            val fileName = resolveDisplayName(uri) ?: "imported_model.gguf"
            if (!fileName.endsWith(".gguf", ignoreCase = true)) {
                return@withContext Result.failure(
                    IllegalArgumentException("कृपया एक मान्य .gguf मॉडल फ़ाइल चुनें।")
                )
            }

            // Validate GGUF header before copying 355MB
            context.contentResolver.openInputStream(uri)?.use { headerStream ->
                val magic = ByteArray(4)
                val read = headerStream.read(magic)
                val validMagic = read == 4 &&
                    magic[0] == 'G'.code.toByte() &&
                    magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() &&
                    magic[3] == 'F'.code.toByte()
                if (!validMagic) {
                    return@withContext Result.failure(
                        IllegalArgumentException("चुनी गई फ़ाइल मान्य GGUF प्रारूप में नहीं है।")
                    )
                }
            } ?: return@withContext Result.failure(
                IllegalStateException("चुनी गई फ़ाइल खोली नहीं जा सकी।")
            )

            val totalBytes = resolveFileSize(uri)
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val destFile = getTargetModelFile(safeName)
            val tempFile = File(modelsDir, "$safeName.import")

            var copied = 0L
            var lastUpdate = 0L
            val buffer = ByteArray(64 * 1024)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate >= 200L) {
                            lastUpdate = now
                            _modelDownloadState.value = DownloadState.Importing(copied, totalBytes)
                        }
                    }
                }
            }

            if (!isValidGgufFile(tempFile)) {
                tempFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("इम्पोर्ट की गई फ़ाइल अधूरी या अमान्य है।")
                )
            }

            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }

            _modelDownloadState.value = DownloadState.Completed(destFile)
            Result.success(destFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "मॉडल इम्पोर्ट करने में विफल रहा।"
            _modelDownloadState.value = DownloadState.Error(msg)
            Result.failure(e)
        }
    }

    suspend fun downloadUrduOcrData(): Result<File> = withContext(Dispatchers.IO) {
        val destFile = getUrduTessdataFile()
        val tempFile = File(tessdataDir, "$URDU_TESSDATA_FILE_NAME.part")
        try {
            if (hasValidUrduTessdata()) {
                _urduOcrDownloadState.value = DownloadState.Completed(destFile)
                return@withContext Result.success(destFile)
            }
            _urduOcrDownloadState.value = DownloadState.Downloading(0L, 1_400_000L, 0)
            val request = Request.Builder().url(URDU_TESSDATA_URL).build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}: उर्दू OCR डेटा डाउनलोड नहीं हो सका।")
                }
                val body = resp.body ?: throw IllegalStateException("खाली प्रतिक्रिया मिली।")
                val total = body.contentLength().takeIf { it > 0L } ?: 1_400_000L
                var downloaded = 0L
                val buf = ByteArray(16 * 1024)
                FileOutputStream(tempFile).use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val r = input.read(buf)
                            if (r == -1) break
                            out.write(buf, 0, r)
                            downloaded += r
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            _urduOcrDownloadState.value = DownloadState.Downloading(downloaded, total, pct)
                        }
                    }
                }
                if (tempFile.length() < 100_000L) {
                    tempFile.delete()
                    throw IllegalStateException("उर्दू OCR डेटा फ़ाइल अमान्य प्रतीत होती है।")
                }
                if (destFile.exists()) destFile.delete()
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                _urduOcrDownloadState.value = DownloadState.Completed(destFile)
                Result.success(destFile)
            }
        } catch (ce: CancellationException) {
            tempFile.delete()
            _urduOcrDownloadState.value = DownloadState.Idle
            throw ce
        } catch (e: Exception) {
            tempFile.delete()
            _urduOcrDownloadState.value = DownloadState.Error(
                e.localizedMessage ?: "उर्दू OCR डेटा डाउनलोड विफल रहा।"
            )
            Result.failure(e)
        }
    }

    fun deleteModelFiles() {
        modelsDir.listFiles()?.forEach { it.delete() }
        _modelDownloadState.value = DownloadState.Idle
    }

    fun deleteUrduTessdata() {
        getUrduTessdataFile().delete()
        _urduOcrDownloadState.value = DownloadState.Idle
    }

    fun resetDownloadError() {
        val partBytes = getPartialDownloadBytes()
        if (partBytes > 0L) {
            val pct = ((partBytes * 100L) / EXPECTED_MODEL_BYTES).toInt().coerceIn(0, 99)
            _modelDownloadState.value = DownloadState.Paused(partBytes, EXPECTED_MODEL_BYTES, pct)
        } else {
            _modelDownloadState.value = DownloadState.Idle
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx != -1 && cursor.moveToFirst()) {
                return cursor.getString(nameIdx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveFileSize(uri: Uri): Long {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIdx != -1 && cursor.moveToFirst()) {
                val value = cursor.getLong(sizeIdx)
                if (value > 0L) return value
            }
        }
        return EXPECTED_MODEL_BYTES
    }
}
