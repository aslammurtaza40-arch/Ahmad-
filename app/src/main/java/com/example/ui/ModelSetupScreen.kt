package com.example.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.DownloadState
import com.example.ai.ModelDownloadManager
import com.example.ai.ModelLoadState
import com.example.ui.theme.LocalChatPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSetupScreen(
    viewModel: MainViewModel,
    onContinueToChat: () -> Unit
) {
    val downloadState by viewModel.modelDownloadState.collectAsStateWithLifecycle()
    val urduState by viewModel.urduOcrDownloadState.collectAsStateWithLifecycle()
    val hasUrduOcr by viewModel.hasUrduOcrData.collectAsStateWithLifecycle()
    val loadState by viewModel.modelLoadState.collectAsStateWithLifecycle()
    val showMobileDialog by viewModel.showMobileDataDialog.collectAsStateWithLifecycle()
    val bannerError by viewModel.bannerError.collectAsStateWithLifecycle()
    val chatPalette = LocalChatPalette.current

    val ggufPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importModelFromUri(uri)
        }
    }

    val (availRamMb, totalRamMb) = viewModel.getMemorySummary()
    val is64Bit = viewModel.isDevice64Bit()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.setup_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.setup_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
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
                if (!is64Bit) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = "चेतावनी",
                                tint = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "चेतावनी: इस डिवाइस का CPU 32-बिट प्रतीत होता है। स्थानीय GGUF इंजन के लिए 64-बिट ARM64 Android फ़ोन आवश्यक है।",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                if (!bannerError.isNullOrBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = bannerError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.dismissBannerError() }) {
                                Text("बंद करें")
                            }
                        }
                    }
                }

                // Model Card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    tonalElevation = 2.dp,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Memory,
                                contentDescription = "AI मॉडल",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = ModelDownloadManager.MODEL_DISPLAY_NAME,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "आकार: ~355 MB · 100% ऑफलाइन (llama.cpp)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            text = "पहली बार सेटअप के बाद मोबाइल डेटा और Wi-Fi बंद होने पर भी S AI Assistant पूरी तरह काम करेगा। डिवाइस RAM: $availRamMb MB खाली / $totalRamMb MB कुल।",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Progress / Status Area
                        when (val ds = downloadState) {
                            is DownloadState.Downloading -> {
                                val downloadedMb = ds.bytesDownloaded / (1024f * 1024f)
                                val totalMb = ds.totalBytes / (1024f * 1024f)
                                LinearProgressIndicator(
                                    progress = { ds.progressPercent / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = String.format("%.1f MB / %.1f MB", downloadedMb, totalMb),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(
                                        text = "${ds.progressPercent}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { viewModel.pauseModelDownload() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("pause_download_button")
                                ) {
                                    Icon(Icons.Outlined.Pause, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("डाउनलोड रोकें (Pause)")
                                }
                            }

                            is DownloadState.Paused -> {
                                val downloadedMb = ds.bytesDownloaded / (1024f * 1024f)
                                val totalMb = ds.totalBytes / (1024f * 1024f)
                                LinearProgressIndicator(
                                    progress = { ds.progressPercent / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = String.format(
                                        "रुका हुआ: %.1f MB / %.1f MB (%d%%)",
                                        downloadedMb,
                                        totalMb,
                                        ds.progressPercent
                                    ),
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Button(
                                    onClick = { viewModel.startOrResumeModelDownload() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("resume_download_button")
                                ) {
                                    Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("डाउनलोड जारी रखें (Resume)")
                                }
                            }

                            is DownloadState.Importing -> {
                                val mb = ds.bytesCopied / (1024f * 1024f)
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = String.format("मॉडल कॉपी हो रहा है: %.1f MB…", mb),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            is DownloadState.Error -> {
                                Text(
                                    text = ds.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Button(
                                    onClick = { viewModel.startOrResumeModelDownload() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("retry_download_button")
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("पुनः प्रयास करें (Retry)")
                                }
                            }

                            is DownloadState.Completed -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = chatPalette.success
                                    )
                                    Text(
                                        text = "फ़ाइल सत्यापित और ऐप स्टोरेज में सुरक्षित है।",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = chatPalette.success
                                    )
                                }
                            }

                            DownloadState.Idle -> {
                                Button(
                                    onClick = { viewModel.startOrResumeModelDownload() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("download_model_button")
                                ) {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("AI मॉडल डाउनलोड करें (~355 MB)")
                                }
                            }
                        }

                        if (downloadState !is DownloadState.Downloading &&
                            downloadState !is DownloadState.Importing
                        ) {
                            OutlinedButton(
                                onClick = { ggufPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("import_model_button")
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("फ़ोन स्टोरेज से .gguf फ़ाइल चुनें")
                            }
                        }

                        // Model load state status — NEVER show AI Ready until loaded!
                        when (val ls = loadState) {
                            is ModelLoadState.Loading -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = "मॉडल RAM में लोड हो रहा है…",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }

                            is ModelLoadState.Ready -> {
                                Button(
                                    onClick = {
                                        viewModel.enterChatAfterSetup()
                                        onContinueToChat()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ai_ready_continue_button")
                                ) {
                                    Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("AI Ready — चैट शुरू करें")
                                }
                            }

                            is ModelLoadState.Error -> {
                                Text(
                                    text = ls.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                OutlinedButton(
                                    onClick = { viewModel.loadDownloadedModel() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("मॉडल फिर से लोड करें")
                                }
                            }

                            ModelLoadState.NotLoaded -> Unit
                        }
                    }
                }

                // Offline OCR Language Data Card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    tonalElevation = 1.dp,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Translate,
                                contentDescription = "ऑफलाइन OCR भाषाएं",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "ऑफलाइन OCR भाषा डेटा (इमेज व स्क्रीनशॉट)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }

                        Text(
                            text = "हिंदी (Devanagari) और अंग्रेज़ी (Latin) OCR ऐप में पहले से ऑफलाइन शामिल हैं। उर्दू टेक्स्ट पढ़ने के लिए नीचे 1.4 MB उर्दू भाषा पैक डाउनलोड कर सकते हैं:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        when {
                            hasUrduOcr -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = chatPalette.success
                                    )
                                    Text(
                                        text = "उर्दू OCR डेटा (urd.traineddata) ऑफलाइन तैयार है।",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = chatPalette.success
                                    )
                                }
                            }

                            urduState is DownloadState.Downloading -> {
                                val pct = (urduState as DownloadState.Downloading).progressPercent
                                LinearProgressIndicator(
                                    progress = { pct / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text("उर्दू OCR पैक डाउनलोड हो रहा है: $pct%")
                            }

                            else -> {
                                OutlinedButton(
                                    onClick = { viewModel.downloadUrduOcrPack() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("download_urdu_ocr_button")
                                ) {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("उर्दू OCR भाषा पैक डाउनलोड करें (~1.4 MB)")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMobileDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissMobileDataDialog() },
            title = { Text(stringResource(R.string.mobile_data_warning_title)) },
            text = { Text(stringResource(R.string.mobile_data_warning_body)) },
            confirmButton = {
                Button(onClick = { viewModel.startOrResumeModelDownload(allowMobileData = true) }) {
                    Text(stringResource(R.string.allow_download))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissMobileDataDialog() }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}
