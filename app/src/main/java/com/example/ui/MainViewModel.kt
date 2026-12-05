package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.DownloadState
import com.example.ai.HindiVoiceOption
import com.example.ai.LlmStreamEvent
import com.example.ai.LocalLlmEngine
import com.example.ai.ModelDownloadManager
import com.example.ai.ModelLoadState
import com.example.ai.NetworkType
import com.example.ai.OcrResult
import com.example.ai.OfflineOcrEngine
import com.example.ai.VoiceInputState
import com.example.ai.VoiceManager
import com.example.data.local.AppDatabase
import com.example.data.local.ChatRepository
import com.example.data.local.ConversationEntity
import com.example.data.local.MessageEntity
import com.example.data.prefs.AppPreferences
import com.example.data.prefs.UserSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class PendingOcrPreview(
    val extractedText: String,
    val detectedScripts: List<String>,
    val urduOcrAvailable: Boolean
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val chatRepository = ChatRepository(database.chatDao())
    private val preferences = AppPreferences(application)
    val downloadManager = ModelDownloadManager(application)
    private val llmEngine = LocalLlmEngine(application)
    private val ocrEngine = OfflineOcrEngine(application)
    val voiceManager = VoiceManager(application)

    val settings: StateFlow<UserSettings> = preferences.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = UserSettings()
    )

    val modelDownloadState: StateFlow<DownloadState> = downloadManager.modelDownloadState
    val urduOcrDownloadState: StateFlow<DownloadState> = downloadManager.urduOcrDownloadState
    val modelLoadState: StateFlow<ModelLoadState> = llmEngine.loadState
    val voiceInputState: StateFlow<VoiceInputState> = voiceManager.voiceInputState
    val isSpeaking: StateFlow<Boolean> = voiceManager.isSpeaking
    val speakingMessageId: StateFlow<Long?> = voiceManager.speakingMessageId
    val offlineHindiTtsSupported: StateFlow<Boolean> = voiceManager.offlineHindiTtsSupported
    val availableHindiVoices: StateFlow<List<HindiVoiceOption>> = voiceManager.availableHindiVoices
    val activeVoiceLabel: StateFlow<String> = voiceManager.activeVoiceLabel

    val conversations: StateFlow<List<ConversationEntity>> = chatRepository.conversations.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptyList()
    )

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    val activeConversationId: StateFlow<Long?> = _activeConversationId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else chatRepository.observeMessages(convId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    private val _isInitialSetupRequired = MutableStateFlow<Boolean?>(null)
    val isInitialSetupRequired: StateFlow<Boolean?> = _isInitialSetupRequired.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _isRunningOcr = MutableStateFlow(false)
    val isRunningOcr: StateFlow<Boolean> = _isRunningOcr.asStateFlow()

    private val _pendingOcrPreview = MutableStateFlow<PendingOcrPreview?>(null)
    val pendingOcrPreview: StateFlow<PendingOcrPreview?> = _pendingOcrPreview.asStateFlow()

    private val _showMobileDataDialog = MutableStateFlow(false)
    val showMobileDataDialog: StateFlow<Boolean> = _showMobileDataDialog.asStateFlow()

    private val _bannerError = MutableStateFlow<String?>(null)
    val bannerError: StateFlow<String?> = _bannerError.asStateFlow()

    private val _hasUrduOcrData = MutableStateFlow(downloadManager.hasValidUrduTessdata())
    val hasUrduOcrData: StateFlow<Boolean> = _hasUrduOcrData.asStateFlow()

    private var downloadJob: Job? = null
    private var generationJob: Job? = null

    init {
        viewModelScope.launch {
            settings.collect { s ->
                voiceManager.updateVoicePreferences(
                    voiceName = s.ttsVoiceName,
                    genderPreference = s.ttsGenderPreference,
                    speechRate = s.ttsSpeechRate,
                    pitch = s.ttsPitch
                )
            }
        }
        viewModelScope.launch {
            val prefs = preferences.settingsFlow.first()
            val conv = chatRepository.getOrCreateLatestConversation()
            _activeConversationId.value = conv.id

            val existingModel = downloadManager.findExistingValidModel(prefs.activeModelFileName)
            if (existingModel != null) {
                _isInitialSetupRequired.value = false
                llmEngine.loadModel(existingModel, prefs.contextLength)
            } else {
                _isInitialSetupRequired.value = true
                val partialBytes = downloadManager.getPartialDownloadBytes()
                if (partialBytes > 0L) {
                    downloadManager.resetDownloadError()
                }
            }
        }
    }

    fun startOrResumeModelDownload(allowMobileData: Boolean = false) {
        if (downloadJob?.isActive == true) return
        val net = downloadManager.checkNetworkType()
        if (net == NetworkType.OFFLINE) {
            _bannerError.value = "इंटरनेट कनेक्शन नहीं है। कृपया Wi-Fi या मोबाइल डेटा चालू करें या फ़ोन स्टोरेज से .gguf फ़ाइल चुनें।"
            return
        }
        if (net == NetworkType.METERED_MOBILE && !allowMobileData) {
            _showMobileDataDialog.value = true
            return
        }
        _showMobileDataDialog.value = false
        _bannerError.value = null

        downloadJob = viewModelScope.launch {
            try {
                downloadManager.downloadModel()
                val state = downloadManager.modelDownloadState.value
                if (state is DownloadState.Completed) {
                    preferences.setActiveModelFileName(state.file.name)
                    loadDownloadedModel(state.file)
                }
            } catch (_: CancellationException) {
                // Paused intentionally
            }
        }
    }

    fun dismissMobileDataDialog() {
        _showMobileDataDialog.value = false
    }

    fun pauseModelDownload() {
        downloadManager.pauseDownload()
        downloadJob?.cancel()
        downloadJob = null
    }

    fun importModelFromUri(uri: Uri) {
        viewModelScope.launch {
            _bannerError.value = null
            val result = downloadManager.importModelFromUri(uri)
            result.onSuccess { file ->
                preferences.setActiveModelFileName(file.name)
                loadDownloadedModel(file)
            }.onFailure { err ->
                _bannerError.value = err.localizedMessage ?: "मॉडल इम्पोर्ट नहीं हो सका।"
            }
        }
    }

    fun loadDownloadedModel(file: File? = null) {
        viewModelScope.launch {
            val target = file ?: downloadManager.findExistingValidModel(settings.value.activeModelFileName)
            if (target == null) {
                _isInitialSetupRequired.value = true
                _bannerError.value = "कोई वैध GGUF मॉडल फ़ाइल नहीं मिली।"
                return@launch
            }
            val result = llmEngine.loadModel(target, settings.value.contextLength)
            if (result.isSuccess) {
                _isInitialSetupRequired.value = false
            } else {
                _bannerError.value = result.exceptionOrNull()?.localizedMessage
                    ?: "मॉडल लोड करने में समस्या हुई।"
            }
        }
    }

    fun enterChatAfterSetup() {
        if (modelLoadState.value is ModelLoadState.Ready) {
            _isInitialSetupRequired.value = false
        }
    }

    fun downloadUrduOcrPack() {
        viewModelScope.launch {
            val net = downloadManager.checkNetworkType()
            if (net == NetworkType.OFFLINE) {
                _bannerError.value = "उर्दू OCR डेटा (~1.4 MB) डाउनलोड करने के लिए इंटरनेट आवश्यक है।"
                return@launch
            }
            val result = downloadManager.downloadUrduOcrData()
            _hasUrduOcrData.value = downloadManager.hasValidUrduTessdata()
            result.onFailure { err ->
                _bannerError.value = err.localizedMessage ?: "उर्दू OCR डेटा डाउनलोड विफल रहा।"
            }
        }
    }

    fun deleteUrduOcrPack() {
        downloadManager.deleteUrduTessdata()
        _hasUrduOcrData.value = false
    }

    fun deleteModelAndReset() {
        viewModelScope.launch {
            stopGeneration()
            llmEngine.unloadModel()
            downloadManager.deleteModelFiles()
            _isInitialSetupRequired.value = true
        }
    }

    fun sendMessage(rawText: String, ocrSourceText: String? = null) {
        val text = rawText.trim()
        if (text.isBlank()) return
        if (_isGenerating.value) return

        val loadState = modelLoadState.value
        if (loadState !is ModelLoadState.Ready) {
            _bannerError.value = "कृपया पहले ऑफलाइन AI मॉडल डाउनलोड और लोड होने दें।"
            return
        }

        val convId = _activeConversationId.value ?: return
        _bannerError.value = null

        generationJob = viewModelScope.launch {
            try {
                chatRepository.addMessage(
                    conversationId = convId,
                    role = "user",
                    content = text,
                    ocrSourceText = ocrSourceText,
                    updateTitleIfFirstUserMsg = true
                )
                runInferenceForConversation(convId)
            } catch (_: CancellationException) {
                // Handled gracefully
            }
        }
    }

    fun retryMessage(assistantMessage: MessageEntity) {
        if (_isGenerating.value) return
        if (modelLoadState.value !is ModelLoadState.Ready) {
            _bannerError.value = "AI मॉडल लोड नहीं है।"
            return
        }
        val convId = assistantMessage.conversationId
        generationJob = viewModelScope.launch {
            try {
                chatRepository.deleteMessage(assistantMessage.id)
                runInferenceForConversation(convId)
            } catch (_: CancellationException) {
                // Handled gracefully
            }
        }
    }

    private suspend fun runInferenceForConversation(convId: Long) {
        _isGenerating.value = true
        _streamingReply.value = ""
        val history = chatRepository.getMessagesOnce(convId)

        var finalReply = ""
        var errorMsg: String? = null

        try {
            llmEngine.generateReplyStream(history, settings.value.contextLength).collect { event ->
                when (event) {
                    is LlmStreamEvent.Token -> {
                        _streamingReply.value = event.fullText
                    }
                    is LlmStreamEvent.Done -> {
                        finalReply = event.fullText
                        _streamingReply.value = event.fullText
                    }
                    is LlmStreamEvent.Error -> {
                        errorMsg = event.message
                    }
                }
            }
        } catch (ce: CancellationException) {
            val partial = _streamingReply.value.trim()
            if (partial.isNotBlank()) {
                val msgId = chatRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = partial
                )
                if (settings.value.autoSpeakTts) {
                    voiceManager.speakHindi(partial, msgId)
                }
            }
            _streamingReply.value = ""
            _isGenerating.value = false
            throw ce
        }

        if (finalReply.isNotBlank()) {
            val msgId = chatRepository.addMessage(
                conversationId = convId,
                role = "assistant",
                content = finalReply
            )
            if (settings.value.autoSpeakTts) {
                voiceManager.speakHindi(finalReply, msgId)
            }
        } else if (!errorMsg.isNullOrBlank()) {
            _bannerError.value = errorMsg
        }

        _streamingReply.value = ""
        _isGenerating.value = false
    }

    fun stopGeneration() {
        viewModelScope.launch {
            llmEngine.stopGeneration()
            generationJob?.cancel()
            generationJob = null
        }
    }

    fun processImageForOcr(imageUri: Uri) {
        if (_isRunningOcr.value) return
        viewModelScope.launch {
            _isRunningOcr.value = true
            _bannerError.value = null
            val result = ocrEngine.extractTextFromUri(imageUri)
            _isRunningOcr.value = false

            result.onSuccess { ocr ->
                if (ocr.extractedText.isBlank()) {
                    _bannerError.value = if (ocr.urduOcrAvailable) {
                        "इस इमेज में कोई स्पष्ट टेक्स्ट नहीं मिला।"
                    } else {
                        "इमेज में हिंदी/अंग्रेज़ी टेक्स्ट नहीं मिला। यदि यह उर्दू टेक्स्ट है, तो सेटिंग्स से उर्दू OCR डेटा डाउनलोड करें।"
                    }
                } else {
                    _pendingOcrPreview.value = PendingOcrPreview(
                        extractedText = ocr.extractedText,
                        detectedScripts = ocr.detectedScripts,
                        urduOcrAvailable = ocr.urduOcrAvailable
                    )
                }
            }.onFailure { err ->
                _bannerError.value = err.localizedMessage ?: "इमेज से टेक्स्ट पढ़ने में त्रुटि हुई।"
            }
        }
    }

    fun updatePendingOcrText(newText: String) {
        _pendingOcrPreview.value = _pendingOcrPreview.value?.copy(extractedText = newText)
    }

    fun dismissOcrPreview() {
        _pendingOcrPreview.value = null
    }

    fun sendOcrTextToAi(extractedText: String, askToTranslate: Boolean = false) {
        _pendingOcrPreview.value = null
        val trimmed = extractedText.trim()
        if (trimmed.isBlank()) return
        val prompt = if (askToTranslate) {
            "कृपया इमेज से निकाले गए इस टेक्स्ट का सरल हिंदी में अनुवाद करें और मुख्य बातें समझाएं:\n\n$trimmed"
        } else {
            "कृपया इमेज से निकाले गए इस टेक्स्ट को सरल हिंदी में समझाएं:\n\n$trimmed"
        }
        sendMessage(prompt, ocrSourceText = trimmed)
    }

    fun startVoiceInput(onTranscriptReady: (String) -> Unit) {
        voiceManager.startOfflineListening(
            localeTag = settings.value.speechLocaleTag,
            onResult = onTranscriptReady
        )
    }

    fun stopVoiceInput() {
        voiceManager.stopListening()
    }

    fun clearVoiceError() {
        voiceManager.clearVoiceError()
    }

    fun speakMessage(message: MessageEntity) {
        val ok = voiceManager.speakHindi(message.content, message.id)
        if (!ok) {
            _bannerError.value = "इस डिवाइस पर हिंदी Text-to-Speech आवाज़ उपलब्ध नहीं है।"
        }
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
    }

    fun startNewChat() {
        if (_isGenerating.value) stopGeneration()
        voiceManager.stopSpeaking()
        viewModelScope.launch {
            val conv = chatRepository.createConversation()
            _activeConversationId.value = conv.id
        }
    }

    fun selectConversation(conversationId: Long) {
        if (_isGenerating.value) stopGeneration()
        voiceManager.stopSpeaking()
        _activeConversationId.value = conversationId
    }

    fun clearCurrentConversation() {
        val convId = _activeConversationId.value ?: return
        if (_isGenerating.value) stopGeneration()
        voiceManager.stopSpeaking()
        viewModelScope.launch {
            chatRepository.clearConversation(convId)
        }
    }

    fun deleteConversation(conversationId: Long) {
        if (_isGenerating.value && _activeConversationId.value == conversationId) {
            stopGeneration()
        }
        viewModelScope.launch {
            chatRepository.deleteConversation(conversationId)
            if (_activeConversationId.value == conversationId) {
                val next = chatRepository.getOrCreateLatestConversation()
                _activeConversationId.value = next.id
            }
        }
    }

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { preferences.setDarkTheme(enabled) }
    }

    fun setAutoSpeakTts(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoSpeakTts(enabled) }
    }

    fun setSpeechLocale(localeTag: String) {
        viewModelScope.launch { preferences.setSpeechLocale(localeTag) }
    }

    fun setTtsSpeechRate(rate: Float) {
        viewModelScope.launch { preferences.setTtsSpeechRate(rate) }
    }

    fun setTtsPitch(pitch: Float) {
        viewModelScope.launch { preferences.setTtsPitch(pitch) }
    }

    fun setTtsVoiceName(voiceName: String) {
        viewModelScope.launch { preferences.setTtsVoiceName(voiceName) }
    }

    fun setTtsGenderPreference(gender: String) {
        viewModelScope.launch {
            preferences.setTtsVoiceName("")
            preferences.setTtsGenderPreference(gender)
        }
    }

    fun previewHindiVoice() {
        val ok = voiceManager.previewHindiVoice()
        if (!ok) {
            _bannerError.value = "डिवाइस पर हिंदी TTS आवाज़ तैयार नहीं है। कृपया Android TTS सेटिंग्स में हिंदी भाषा डाउनलोड करें।"
        }
    }

    fun openSystemTtsSettings() {
        voiceManager.openSystemTtsSettings()
    }

    fun setContextLength(tokens: Int) {
        viewModelScope.launch {
            preferences.setContextLength(tokens)
            val existing = downloadManager.findExistingValidModel(settings.value.activeModelFileName)
            if (existing != null && !_isGenerating.value) {
                llmEngine.loadModel(existing, tokens)
            }
        }
    }

    fun dismissBannerError() {
        _bannerError.value = null
    }

    fun getMemorySummary(): Pair<Long, Long> = downloadManager.getDeviceMemorySummary()
    fun isDevice64Bit(): Boolean = downloadManager.isDevice64BitSupported()

    override fun onCleared() {
        super.onCleared()
        ocrEngine.close()
        voiceManager.shutdown()
        llmEngine.unloadModel()
    }
}
