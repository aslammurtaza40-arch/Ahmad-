package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "s_ai_prefs")

data class UserSettings(
    val darkTheme: Boolean = false,
    val contextLength: Int = 768,
    val autoSpeakTts: Boolean = false,
    val speechLocaleTag: String = "hi-IN",
    val activeModelFileName: String = "Qwen2.5-0.5B-Instruct-Q3_K_M.gguf",
    val ttsSpeechRate: Float = 0.95f,
    val ttsPitch: Float = 1.0f,
    val ttsVoiceName: String = "",
    val ttsGenderPreference: String = "female"
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val CONTEXT_LENGTH = intPreferencesKey("context_length")
        val AUTO_SPEAK_TTS = booleanPreferencesKey("auto_speak_tts")
        val SPEECH_LOCALE = stringPreferencesKey("speech_locale")
        val ACTIVE_MODEL_NAME = stringPreferencesKey("active_model_name")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val TTS_PITCH = floatPreferencesKey("tts_pitch")
        val TTS_VOICE_NAME = stringPreferencesKey("tts_voice_name")
        val TTS_GENDER_PREF = stringPreferencesKey("tts_gender_pref")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            darkTheme = prefs[Keys.DARK_THEME] ?: false,
            contextLength = (prefs[Keys.CONTEXT_LENGTH] ?: 768).coerceIn(512, 1024),
            autoSpeakTts = prefs[Keys.AUTO_SPEAK_TTS] ?: false,
            speechLocaleTag = prefs[Keys.SPEECH_LOCALE] ?: "hi-IN",
            activeModelFileName = prefs[Keys.ACTIVE_MODEL_NAME]
                ?: "Qwen2.5-0.5B-Instruct-Q3_K_M.gguf",
            ttsSpeechRate = (prefs[Keys.TTS_SPEECH_RATE] ?: 0.95f).coerceIn(0.75f, 1.25f),
            ttsPitch = (prefs[Keys.TTS_PITCH] ?: 1.0f).coerceIn(0.8f, 1.2f),
            ttsVoiceName = prefs[Keys.TTS_VOICE_NAME] ?: "",
            ttsGenderPreference = prefs[Keys.TTS_GENDER_PREF] ?: "female"
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setContextLength(tokens: Int) {
        context.dataStore.edit { it[Keys.CONTEXT_LENGTH] = tokens.coerceIn(512, 1024) }
    }

    suspend fun setAutoSpeakTts(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SPEAK_TTS] = enabled }
    }

    suspend fun setSpeechLocale(localeTag: String) {
        context.dataStore.edit { it[Keys.SPEECH_LOCALE] = localeTag }
    }

    suspend fun setActiveModelFileName(fileName: String) {
        context.dataStore.edit { it[Keys.ACTIVE_MODEL_NAME] = fileName }
    }

    suspend fun setTtsSpeechRate(rate: Float) {
        context.dataStore.edit { it[Keys.TTS_SPEECH_RATE] = rate.coerceIn(0.75f, 1.25f) }
    }

    suspend fun setTtsPitch(pitch: Float) {
        context.dataStore.edit { it[Keys.TTS_PITCH] = pitch.coerceIn(0.8f, 1.2f) }
    }

    suspend fun setTtsVoiceName(voiceName: String) {
        context.dataStore.edit { it[Keys.TTS_VOICE_NAME] = voiceName }
    }

    suspend fun setTtsGenderPreference(gender: String) {
        context.dataStore.edit { it[Keys.TTS_GENDER_PREF] = gender }
    }
}
