package com.example.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.data.local.MessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.nehuatl.llamacpp.LlamaAndroid
import java.io.File
import java.util.concurrent.atomic.AtomicReference

sealed interface ModelLoadState {
    data object NotLoaded : ModelLoadState
    data class Loading(val modelName: String, val contextLength: Int) : ModelLoadState
    data class Ready(val modelName: String, val contextLength: Int, val filePath: String) : ModelLoadState
    data class Error(val message: String) : ModelLoadState
}

sealed interface LlmStreamEvent {
    data class Token(val fullText: String) : LlmStreamEvent
    data class Done(val fullText: String) : LlmStreamEvent
    data class Error(val message: String) : LlmStreamEvent
}

class LocalLlmEngine(private val context: Context) {

    companion object {
        private const val TAG = "LocalLlmEngine"

        // Concise natural Hindi prompt tailored for Qwen2.5-0.5B-Instruct so it stays
        // coherent, polite, accurate, and avoids weird/mixed-language outputs.
        const val HINDI_SYSTEM_PROMPT =
            "आप S AI Assistant हैं, एक विनम्र और समझदार हिंदी AI सहायक। " +
                "हमेशा सरल, स्वाभाविक और स्पष्ट हिंदी में सीधा और सही उत्तर दें (जब तक यूज़र दूसरी भाषा न माँगे)। " +
                "हिंदी, उर्दू और अंग्रेज़ी तीनों समझें, पर जवाब सरल हिंदी में ही दें। " +
                "सवाल को बार-बार न दोहराएं और अनावश्यक या अजीब शब्द न लिखें। " +
                "आपके पास इंटरनेट नहीं है; यदि कोई बात पक्की न पता हो, तो साफ़ कह दें कि मुझे इसका सही उत्तर नहीं पता।"
    }

    private val llama by lazy { LlamaAndroid(context.contentResolver) }
    private val engineMutex = Mutex()
    private var activeContextId: Int? = null
    private var loadedModelPath: String? = null
    private var loadedContextLength: Int = 768

    private val activeTokenListener = AtomicReference<((String) -> Unit)?>(null)

    private val _loadState = MutableStateFlow<ModelLoadState>(ModelLoadState.NotLoaded)
    val loadState: StateFlow<ModelLoadState> = _loadState.asStateFlow()

    suspend fun loadModel(
        modelFile: File,
        contextLength: Int
    ): Result<Unit> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            try {
                if (!modelFile.exists() || !modelFile.isFile) {
                    val msg = "मॉडल फ़ाइल नहीं मिली: ${modelFile.name}"
                    _loadState.value = ModelLoadState.Error(msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }

                val hasSupportedAbi = Build.SUPPORTED_ABIS.any {
                    it == "arm64-v8a" || it == "x86_64"
                }
                if (!hasSupportedAbi) {
                    val abis = Build.SUPPORTED_ABIS.joinToString(", ")
                    val msg = "यह डिवाइस 64-बिट ARM64 नेटिव इंजन सपोर्ट नहीं करता ($abis)।"
                    _loadState.value = ModelLoadState.Error(msg)
                    return@withContext Result.failure(UnsupportedOperationException(msg))
                }

                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                val availMb = memInfo.availMem / (1024L * 1024L)
                if (availMb < 260L) {
                    val msg = "फ़ोन की उपलब्ध RAM बहुत कम है (${availMb} MB)। अन्य ऐप्स बंद करें या कॉन्टेक्स्ट लंबाई 512 करें।"
                    _loadState.value = ModelLoadState.Error(msg)
                    return@withContext Result.failure(OutOfMemoryError(msg))
                }

                if (activeContextId != null &&
                    loadedModelPath == modelFile.absolutePath &&
                    loadedContextLength == contextLength
                ) {
                    _loadState.value = ModelLoadState.Ready(
                        modelName = modelFile.name,
                        contextLength = contextLength,
                        filePath = modelFile.absolutePath
                    )
                    return@withContext Result.success(Unit)
                }

                activeContextId?.let { oldId ->
                    runCatching { llama.releaseContext(oldId) }
                    activeContextId = null
                    loadedModelPath = null
                }

                _loadState.value = ModelLoadState.Loading(modelFile.name, contextLength)

                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                val fileUri = Uri.fromFile(modelFile).toString()
                val pfd = ParcelFileDescriptor.open(modelFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val modelFd = pfd.detachFd()
                val params = mapOf(
                    "model" to fileUri,
                    "model_fd" to modelFd,
                    "n_ctx" to contextLength,
                    "n_batch" to 256,
                    "n_threads" to threads,
                    "n_gpu_layers" to 0,
                    "use_mmap" to true,
                    "use_mlock" to false
                )

                val result = llama.startEngine(params) { tokenChunk ->
                    activeTokenListener.get()?.invoke(tokenChunk)
                }

                val err = result?.get("error")?.toString()
                if (!err.isNullOrBlank()) {
                    val msg = "मॉडल लोड विफल: $err"
                    _loadState.value = ModelLoadState.Error(msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }

                val ctxId = (result?.get("contextId") as? Number)?.toInt()
                    ?: run {
                        val msg = "नेटिव मॉडल कॉन्टेक्स्ट ID नहीं मिला।"
                        _loadState.value = ModelLoadState.Error(msg)
                        return@withContext Result.failure(IllegalStateException(msg))
                    }

                activeContextId = ctxId
                loadedModelPath = modelFile.absolutePath
                loadedContextLength = contextLength
                _loadState.value = ModelLoadState.Ready(
                    modelName = modelFile.name,
                    contextLength = contextLength,
                    filePath = modelFile.absolutePath
                )
                Log.i(TAG, "Loaded GGUF model ${modelFile.name} with n_ctx=$contextLength, threads=$threads")
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (oom: OutOfMemoryError) {
                Log.e(TAG, "OOM loading model", oom)
                val msg = "RAM अपर्याप्त होने से मॉडल लोड नहीं हो सका। कॉन्टेक्स्ट लंबाई 512 करें और अन्य ऐप्स बंद करें।"
                _loadState.value = ModelLoadState.Error(msg)
                Result.failure(oom)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to load local GGUF model", e)
                val msg = e.localizedMessage ?: "ऑफलाइन मॉडल लोड करने में त्रुटि हुई।"
                _loadState.value = ModelLoadState.Error(msg)
                Result.failure(e)
            }
        }
    }

    fun generateReplyStream(
        historyMessages: List<MessageEntity>,
        contextLength: Int
    ): Flow<LlmStreamEvent> = callbackFlow {
        val ctxId = activeContextId
        if (ctxId == null) {
            trySend(LlmStreamEvent.Error("AI मॉडल अभी लोड नहीं हुआ है।"))
            close()
            return@callbackFlow
        }

        val trimmedHistory = trimHistoryToContextBudget(historyMessages, contextLength)
        val chatMessages = buildList {
            add(mapOf("role" to "system", "content" to HINDI_SYSTEM_PROMPT))
            trimmedHistory.forEach { msg ->
                val role = if (msg.role == "assistant") "assistant" else "user"
                if (msg.content.isNotBlank()) {
                    add(mapOf("role" to role, "content" to msg.content.trim()))
                }
            }
        }

        // Prefer GGUF's native ChatML only if it actually produces ChatML markers (<|im_start|>);
        // otherwise use canonical Qwen2.5 ChatML formatting directly so Qwen2.5-0.5B never drifts.
        var formattedFromEngine = ""
        runCatching {
            llama.getFormattedChat(ctxId, chatMessages, "").collect { formatted ->
                formattedFromEngine = formatted
            }
        }
        val formattedPrompt = if (formattedFromEngine.contains("<|im_start|>")) {
            formattedFromEngine
        } else {
            buildQwenChatMlFallback(chatMessages)
        }

        val maxPredict = (contextLength / 2).coerceIn(192, 512)
        val accumulated = StringBuilder()

        activeTokenListener.set { chunk ->
            if (chunk.isNotEmpty()) {
                accumulated.append(chunk)
                val cleaned = stripChatMlStopTokens(accumulated.toString())
                trySend(LlmStreamEvent.Token(cleaned))
            }
        }

        try {
            val result = engineMutex.withLock {
                // Focused low-temperature sampling tuned for 0.5B Q3_K_M coherent Hindi replies
                val completionParams = mapOf(
                    "prompt" to formattedPrompt,
                    "emit_partial_completion" to true,
                    "n_predict" to maxPredict,
                    "temperature" to 0.35,
                    "top_p" to 0.85,
                    "top_k" to 20,
                    "min_p" to 0.08,
                    "penalty_repeat" to 1.18,
                    "penalty_last_n" to 64,
                    "stop" to listOf(
                        "<|im_end|>",
                        "<|endoftext|>",
                        "<|im_start|>",
                        "\nUser:",
                        "\nAssistant:"
                    )
                )
                llama.launchCompletion(ctxId, completionParams)
            }

            val err = result?.get("error")?.toString()
            if (!err.isNullOrBlank()) {
                trySend(LlmStreamEvent.Error("जवाब बनाने में त्रुटि: $err"))
            } else {
                val rawText = result?.get("text")?.toString().orEmpty()
                val finalText = stripChatMlStopTokens(
                    rawText.ifBlank { accumulated.toString() }
                ).trim()
                if (finalText.isBlank()) {
                    trySend(LlmStreamEvent.Error("मॉडल से कोई उत्तर प्राप्त नहीं हुआ। कृपया पुनः प्रयास करें।"))
                } else {
                    trySend(LlmStreamEvent.Done(finalText))
                }
            }
        } catch (ce: CancellationException) {
            val partial = stripChatMlStopTokens(accumulated.toString()).trim()
            if (partial.isNotEmpty()) {
                trySend(LlmStreamEvent.Done(partial))
            }
            throw ce
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during completion", oom)
            trySend(
                LlmStreamEvent.Error(
                    "RAM कम होने के कारण जनरेशन रुक गई। सेटिंग्स में कॉन्टेक्स्ट लंबाई 512 करें।"
                )
            )
        } catch (e: Throwable) {
            Log.e(TAG, "Completion error", e)
            trySend(
                LlmStreamEvent.Error(e.localizedMessage ?: "ऑफलाइन उत्तर जनरेट करने में त्रुटि हुई।")
            )
        } finally {
            activeTokenListener.set(null)
            close()
        }

        awaitClose {
            activeTokenListener.set(null)
        }
    }.flowOn(Dispatchers.IO)

    suspend fun stopGeneration() = withContext(Dispatchers.IO) {
        activeContextId?.let { ctxId ->
            runCatching { llama.stopCompletion(ctxId) }
        }
    }

    fun unloadModel() {
        activeTokenListener.set(null)
        activeContextId?.let { ctxId ->
            runCatching { llama.releaseContext(ctxId) }
        }
        activeContextId = null
        loadedModelPath = null
        _loadState.value = ModelLoadState.NotLoaded
    }

    private fun trimHistoryToContextBudget(
        messages: List<MessageEntity>,
        contextLength: Int
    ): List<MessageEntity> {
        val maxHistoryChars = ((contextLength * 0.48f) * 3.0f).toInt().coerceAtLeast(360)
        val selected = mutableListOf<MessageEntity>()
        var charBudget = 0
        for (msg in messages.asReversed()) {
            val cost = msg.content.length + 24
            if (selected.isNotEmpty() && charBudget + cost > maxHistoryChars) break
            selected.add(msg)
            charBudget += cost
        }
        return selected.asReversed()
    }

    private fun buildQwenChatMlFallback(messages: List<Map<String, String>>): String {
        val sb = StringBuilder()
        for (m in messages) {
            val role = m["role"] ?: "user"
            val content = m["content"].orEmpty()
            sb.append("<|im_start|>").append(role).append('\n')
            sb.append(content).append("<|im_end|>\n")
        }
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }

    private fun stripChatMlStopTokens(text: String): String {
        return text
            .replace("<|im_end|>", "")
            .replace("<|endoftext|>", "")
            .replace("<|im_start|>assistant", "")
            .replace("<|im_start|>", "")
            .replace(Regex("<\\|[a-z_]*$"), "")
            .trimStart()
    }
}
