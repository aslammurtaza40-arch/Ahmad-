package com.example.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

sealed interface VoiceInputState {
    data object Idle : VoiceInputState
    data object Listening : VoiceInputState
    data class Partial(val text: String) : VoiceInputState
    data class Error(val message: String) : VoiceInputState
}

data class HindiVoiceOption(
    val name: String,
    val displayLabel: String,
    val quality: Int,
    val isOffline: Boolean,
    val genderHint: String
)

class VoiceManager(private val context: Context) {

    companion object {
        private const val TAG = "VoiceManager"
    }

    private val _voiceInputState = MutableStateFlow<VoiceInputState>(VoiceInputState.Idle)
    val voiceInputState: StateFlow<VoiceInputState> = _voiceInputState.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _speakingMessageId = MutableStateFlow<Long?>(null)
    val speakingMessageId: StateFlow<Long?> = _speakingMessageId.asStateFlow()

    private val _ttsReady = MutableStateFlow(false)
    val ttsReady: StateFlow<Boolean> = _ttsReady.asStateFlow()

    private val _offlineHindiTtsSupported = MutableStateFlow(false)
    val offlineHindiTtsSupported: StateFlow<Boolean> = _offlineHindiTtsSupported.asStateFlow()

    private val _availableHindiVoices = MutableStateFlow<List<HindiVoiceOption>>(emptyList())
    val availableHindiVoices: StateFlow<List<HindiVoiceOption>> = _availableHindiVoices.asStateFlow()

    private val _activeVoiceLabel = MutableStateFlow("डिफ़ॉल्ट हिंदी आवाज़")
    val activeVoiceLabel: StateFlow<String> = _activeVoiceLabel.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var preferredVoiceName: String = ""
    private var preferredGender: String = "female"
    private var currentSpeechRate: Float = 0.95f
    private var currentPitch: Float = 1.0f
    private var selectedVoiceIsOffline: Boolean = true

    init {
        initTts()
    }

    private fun initTts() {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val hindiLocale = Locale("hi", "IN")
                val langSupport = engine.isLanguageAvailable(hindiLocale)
                if (langSupport >= TextToSpeech.LANG_AVAILABLE) {
                    engine.language = hindiLocale
                }
                refreshAndSelectBestHindiVoice(engine)

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _isSpeaking.value = false
                        _speakingMessageId.value = null
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeaking.value = false
                        _speakingMessageId.value = null
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _isSpeaking.value = false
                        _speakingMessageId.value = null
                    }
                })
                _ttsReady.value = true
            } else {
                Log.w(TAG, "TextToSpeech init failed with status=$status")
                _ttsReady.value = false
            }
        }
    }

    fun updateVoicePreferences(
        voiceName: String,
        genderPreference: String,
        speechRate: Float,
        pitch: Float
    ) {
        preferredVoiceName = voiceName
        preferredGender = genderPreference
        currentSpeechRate = speechRate.coerceIn(0.75f, 1.25f)
        currentPitch = pitch.coerceIn(0.8f, 1.2f)
        tts?.let { engine ->
            if (_ttsReady.value) {
                refreshAndSelectBestHindiVoice(engine)
            }
        }
    }

    private fun refreshAndSelectBestHindiVoice(engine: TextToSpeech) {
        val allVoices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val hindiVoices = allVoices
            .filter { it.locale.language.equals("hi", ignoreCase = true) }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )

        val mappedOptions = hindiVoices.mapIndexed { idx, voice ->
            val gender = inferGenderHint(voice)
            val qualityTag = when {
                voice.quality >= Voice.QUALITY_VERY_HIGH -> "HD प्राकृतिक"
                voice.quality >= Voice.QUALITY_HIGH -> "उच्च गुणवत्ता"
                voice.quality >= Voice.QUALITY_NORMAL -> "सामान्य"
                else -> "बेसिक"
            }
            val netTag = if (voice.isNetworkConnectionRequired) "ऑनलाइन" else "ऑफलाइन"
            val genderLabel = when (gender) {
                "female" -> "महिला"
                "male" -> "पुरुष"
                else -> "आवाज़"
            }
            HindiVoiceOption(
                name = voice.name,
                displayLabel = "$genderLabel ${idx + 1} · $qualityTag ($netTag)",
                quality = voice.quality,
                isOffline = !voice.isNetworkConnectionRequired,
                genderHint = gender
            )
        }
        _availableHindiVoices.value = mappedOptions

        val offlineCount = hindiVoices.count { !it.isNetworkConnectionRequired }
        val langAvail = engine.isLanguageAvailable(Locale("hi", "IN"))
        _offlineHindiTtsSupported.value =
            offlineCount > 0 || langAvail >= TextToSpeech.LANG_COUNTRY_AVAILABLE

        val chosen: Voice? =
            hindiVoices.firstOrNull { it.name == preferredVoiceName }
                ?: hindiVoices.firstOrNull {
                    !it.isNetworkConnectionRequired &&
                        (preferredGender == "auto" || inferGenderHint(it) == preferredGender)
                }
                ?: hindiVoices.firstOrNull { !it.isNetworkConnectionRequired }
                ?: hindiVoices.firstOrNull()

        if (chosen != null) {
            runCatching { engine.voice = chosen }
            selectedVoiceIsOffline = !chosen.isNetworkConnectionRequired
            val matchedOption = mappedOptions.firstOrNull { it.name == chosen.name }
            _activeVoiceLabel.value = matchedOption?.displayLabel ?: chosen.name
        } else {
            selectedVoiceIsOffline = langAvail >= TextToSpeech.LANG_AVAILABLE
            _activeVoiceLabel.value = if (selectedVoiceIsOffline) {
                "डिफ़ॉल्ट हिंदी आवाज़"
            } else {
                "हिंदी आवाज़ उपलब्ध नहीं (TTS सेटिंग जांचें)"
            }
        }
    }

    private fun inferGenderHint(voice: Voice): String {
        val lower = voice.name.lowercase(Locale.ROOT)
        val featuresStr = runCatching { voice.features?.joinToString(",")?.lowercase(Locale.ROOT).orEmpty() }
            .getOrDefault("")
        return when {
            // Known Google Speech Services Hindi voice IDs:
            // hia, hic, hie, hif are female; hid, cfn, hif-male variants etc.
            lower.contains("female") ||
                lower.contains("-hia-") ||
                lower.contains("-hic-") ||
                lower.contains("-hie-") ||
                featuresStr.contains("female") -> "female"
            lower.contains("male") ||
                lower.contains("-hid-") ||
                lower.contains("-cfn-") ||
                featuresStr.contains("male") -> "male"
            else -> "neutral"
        }
    }

    fun isSpeechRecognitionAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context)
    }

    fun startOfflineListening(
        localeTag: String,
        onResult: (String) -> Unit
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _voiceInputState.value = VoiceInputState.Error(
                "इस फ़ोन पर ऑफलाइन स्पीच रिकग्निशन सेवा उपलब्ध नहीं है। कृपया टाइप करके संदेश भेजें।"
            )
            return
        }

        stopSpeaking()
        destroySpeechRecognizer()

        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _voiceInputState.value = VoiceInputState.Listening
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                val msg = when (error) {
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        "इस डिवाइस पर ऑफलाइन $localeTag स्पीच पैक उपलब्ध नहीं है। कृपया कीबोर्ड से टाइप करें।"
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "ऑफलाइन स्पीच मॉडल डिवाइस में इंस्टॉल नहीं है। कृपया टेक्स्ट इनपुट का उपयोग करें।"
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        "कोई आवाज़ स्पष्ट सुनाई नहीं दी। कृपया फिर से बोलें।"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "माइक्रोफ़ोन अनुमति आवश्यक है।"
                    else -> "वॉइस इनपुट त्रुटि (कोड $error)। कृपया टाइप करके प्रयास करें।"
                }
                _voiceInputState.value = VoiceInputState.Error(msg)
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spoken = matches?.firstOrNull()?.trim().orEmpty()
                _voiceInputState.value = VoiceInputState.Idle
                if (spoken.isNotBlank()) {
                    onResult(spoken)
                } else {
                    _voiceInputState.value = VoiceInputState.Error(
                        "कोई शब्द पहचाना नहीं जा सका। कृपया दोबारा बोलें।"
                    )
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!partial.isNullOrBlank()) {
                    _voiceInputState.value = VoiceInputState.Partial(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

        try {
            _voiceInputState.value = VoiceInputState.Listening
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SpeechRecognizer", e)
            _voiceInputState.value = VoiceInputState.Error(
                "ऑफलाइन वॉइस इनपुट शुरू नहीं हो सका: ${e.localizedMessage ?: "अज्ञात त्रुटि"}"
            )
        }
    }

    fun stopListening() {
        runCatching { speechRecognizer?.stopListening() }
        _voiceInputState.value = VoiceInputState.Idle
    }

    fun clearVoiceError() {
        if (_voiceInputState.value is VoiceInputState.Error) {
            _voiceInputState.value = VoiceInputState.Idle
        }
    }

    fun speakHindi(text: String, messageId: Long? = null): Boolean {
        val engine = tts ?: return false
        if (!_ttsReady.value || text.isBlank()) return false

        val cleanText = prepareTextForNaturalSpeech(text)
        if (cleanText.isBlank()) return false

        engine.setSpeechRate(currentSpeechRate)
        engine.setPitch(currentPitch)

        _speakingMessageId.value = messageId
        _isSpeaking.value = true

        val params = Bundle().apply {
            if (selectedVoiceIsOffline) {
                putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
            }
        }
        val utteranceId = UUID.randomUUID().toString()
        val result = engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (result == TextToSpeech.ERROR) {
            _isSpeaking.value = false
            _speakingMessageId.value = null
            return false
        }
        return true
    }

    fun previewHindiVoice(): Boolean {
        return speakHindi(
            "नमस्ते! मैं S AI Assistant हूँ। अब मैं आपसे साफ़ और सरल हिंदी में बात कर सकता हूँ।",
            messageId = -1L
        )
    }

    fun openSystemTtsSettings() {
        runCatching {
            val intent = Intent("com.android.settings.TTS_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            Log.w(TAG, "Could not open TTS settings", err)
        }
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
        _isSpeaking.value = false
        _speakingMessageId.value = null
    }

    private fun prepareTextForNaturalSpeech(raw: String): String {
        return raw
            .replace(Regex("<\\|[^|]*\\|>"), " ")
            .replace(Regex("[*#`~>|\\[\\]{}]"), " ")
            .replace(Regex("(?m)^\\s*[-•]\\s+"), "")
            .replace("।", ". ")
            .replace("\n", ". ")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun destroySpeechRecognizer() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    fun shutdown() {
        destroySpeechRecognizer()
        stopSpeaking()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
