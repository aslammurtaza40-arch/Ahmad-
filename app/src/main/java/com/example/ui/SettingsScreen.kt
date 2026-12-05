package com.example.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.SettingsVoice
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.ModelLoadState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onOpenModelSetup: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val loadState by viewModel.modelLoadState.collectAsStateWithLifecycle()
    val hasUrduOcr by viewModel.hasUrduOcrData.collectAsStateWithLifecycle()
    val offlineHindiTts by viewModel.offlineHindiTtsSupported.collectAsStateWithLifecycle()
    val availableVoices by viewModel.availableHindiVoices.collectAsStateWithLifecycle()
    val activeVoiceLabel by viewModel.activeVoiceLabel.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val (availMb, totalMb) = viewModel.getMemorySummary()

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "वापस"
                        )
                    }
                },
                title = { Text(stringResource(R.string.settings_title)) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Appearance
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("डार्क थीम (Dark Mode)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "डिफ़ॉल्ट लाइट थीम से डार्क थीम पर स्विच करें",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.darkTheme,
                            onCheckedChange = { viewModel.setDarkTheme(it) },
                            modifier = Modifier.testTag("dark_theme_switch")
                        )
                    }
                }

                // Memory & Context Window
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 1.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("कॉन्टेक्स्ट लंबाई (2 GB RAM अनुकूलन)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "यदि फ़ोन धीमा चले या RAM कम पड़े, तो 512 टोकन चुनें। वर्तमान RAM: $availMb MB खाली / $totalMb MB कुल।",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf(512, 768, 1024).forEach { ctx ->
                                FilterChip(
                                    selected = settings.contextLength == ctx,
                                    onClick = { viewModel.setContextLength(ctx) },
                                    label = { Text("$ctx टोकन") }
                                )
                            }
                        }
                    }
                }

                // Voice & TTS Settings
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 1.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("वॉइस इनपुट और हिंदी TTS", style = MaterialTheme.typography.titleMedium)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("जवाब अपने आप हिंदी में बोलें", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (offlineHindiTts) "सक्रिय आवाज़: $activeVoiceLabel"
                                    else "डिवाइस पर हिंदी TTS पैक की जांच करें",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.autoSpeakTts,
                                onCheckedChange = { viewModel.setAutoSpeakTts(it) },
                                modifier = Modifier.testTag("auto_speak_switch")
                            )
                        }

                        if (!offlineHindiTts || availableVoices.none { it.isOffline }) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = "साफ़ और प्राकृतिक हिंदी आवाज़ के लिए फ़ोन की TTS सेटिंग्स में Google Speech Services से हिंदी (भारत) ऑफलाइन वॉइस डेटा इंस्टॉल करें।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        HorizontalDivider()

                        Text(
                            text = stringResource(R.string.voice_style_label),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "female" to "महिला (ChatGPT शैली)",
                                "male" to "पुरुष",
                                "auto" to "ऑटो सर्वश्रेष्ठ"
                            ).forEach { (genderKey, label) ->
                                FilterChip(
                                    selected = settings.ttsGenderPreference == genderKey &&
                                        settings.ttsVoiceName.isBlank(),
                                    onClick = { viewModel.setTtsGenderPreference(genderKey) },
                                    label = { Text(label) }
                                )
                            }
                        }

                        if (availableVoices.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.voice_available_list_label),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                availableVoices.forEach { option ->
                                    FilterChip(
                                        selected = settings.ttsVoiceName == option.name,
                                        onClick = { viewModel.setTtsVoiceName(option.name) },
                                        label = { Text(option.displayLabel) }
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.voice_speed_label),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2fx", settings.ttsSpeechRate),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = settings.ttsSpeechRate,
                                onValueChange = { viewModel.setTtsSpeechRate(it) },
                                valueRange = 0.75f..1.25f,
                                modifier = Modifier.testTag("tts_speed_slider")
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.voice_pitch_label),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2f", settings.ttsPitch),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = settings.ttsPitch,
                                onValueChange = { viewModel.setTtsPitch(it) },
                                valueRange = 0.80f..1.20f,
                                modifier = Modifier.testTag("tts_pitch_slider")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (isSpeaking) viewModel.stopSpeaking()
                                    else viewModel.previewHindiVoice()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("test_hindi_voice_button")
                            ) {
                                Icon(
                                    imageVector = if (isSpeaking) Icons.Outlined.StopCircle else Icons.Outlined.VolumeUp,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (isSpeaking) R.string.stop_test_voice_button
                                        else R.string.test_voice_button
                                    )
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { viewModel.openSystemTtsSettings() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_tts_settings_button")
                        ) {
                            Icon(Icons.Outlined.SettingsVoice, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.open_tts_settings_button))
                        }

                        HorizontalDivider()

                        Text("वॉइस इनपुट भाषा प्राथमिकता:", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "hi-IN" to "हिंदी",
                                "ur-IN" to "اردو",
                                "en-IN" to "English"
                            ).forEach { (tag, label) ->
                                FilterChip(
                                    selected = settings.speechLocaleTag == tag,
                                    onClick = { viewModel.setSpeechLocale(tag) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }

                // Model & OCR Data Management
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 1.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("मॉडल और डेटा स्थिति", style = MaterialTheme.typography.titleMedium)
                        val statusText = when (val ls = loadState) {
                            is ModelLoadState.Ready -> "सक्रिय मॉडल: ${ls.modelName} (${ls.contextLength} टोकन)"
                            is ModelLoadState.Loading -> "लोड हो रहा है: ${ls.modelName}"
                            is ModelLoadState.Error -> "त्रुटि: ${ls.message}"
                            ModelLoadState.NotLoaded -> "मॉडल लोड नहीं है"
                        }
                        Text(statusText, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "डिवाइस ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedButton(
                            onClick = onOpenModelSetup,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("मॉडल / इम्पोर्ट स्क्रीन खोलें")
                        }

                        if (hasUrduOcr) {
                            OutlinedButton(
                                onClick = { viewModel.deleteUrduOcrPack() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("उर्दू OCR डेटा हटाएं (1.4 MB)")
                            }
                        } else {
                            OutlinedButton(
                                onClick = { viewModel.downloadUrduOcrPack() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("उर्दू OCR डेटा डाउनलोड करें (~1.4 MB)")
                            }
                        }

                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = {
                                viewModel.deleteModelAndReset()
                                onOpenModelSetup()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("डाउनलोड किया गया AI मॉडल हटाएं")
                        }
                    }
                }
            }
        }
    }
}
