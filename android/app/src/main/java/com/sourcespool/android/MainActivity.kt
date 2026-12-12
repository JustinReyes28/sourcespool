package com.sourcespool.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.sourcespool.android.engine.EngineDiagnostics
import com.sourcespool.android.engine.LocalLoopbackServer
import com.sourcespool.android.engine.TransferOutcome
import com.sourcespool.android.engine.YoutubeDlAndroidEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = YoutubeDlAndroidEngine(applicationContext)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    EngineSpikeScreen(engine = engine)
                }
            }
        }
    }
}

@Composable
private fun EngineSpikeScreen(engine: YoutubeDlAndroidEngine) {
    val scope = rememberCoroutineScope()
    var diagnostics by remember { mutableStateOf(engine.diagnostics()) }
    var urlInput by remember { mutableStateOf("http://127.0.0.1:0/sample.mp4") }
    var formatInput by remember { mutableStateOf("") }
    var activeJobId by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var logs by remember { mutableStateOf("Milestone 6.1 Engine Spike ready. Press Initialize Engine to begin.") }

    fun appendLog(line: String) {
        logs = "$line\n$logs"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "SourceSpool — Milestone 6.1 Engine Spike",
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = "Android APK distribution under GPL-3.0 (youtubedl-android 0.18.1 + FFmpeg)",
            style = MaterialTheme.typography.bodySmall,
        )

        DiagnosticsCard(diagnostics = diagnostics)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    scope.launch {
                        appendLog("Initializing YoutubeDL + FFmpeg in noBackupFilesDir...")
                        diagnostics = engine.initialize()
                        appendLog(
                            "Init result: state=${diagnostics.state}, yt-dlp=${diagnostics.ytDlpVersionName ?: diagnostics.ytDlpVersion ?: "n/a"}, error=${diagnostics.initError ?: "none"}",
                        )
                    }
                },
            ) {
                Text("Initialize Engine")
            }

            OutlinedButton(
                onClick = {
                    val jobId = "loopback-${UUID.randomUUID()}"
                    activeJobId = jobId
                    activeJob = scope.launch {
                        LocalLoopbackServer().use { server ->
                            server.start()
                            urlInput = server.sampleUrl
                            appendLog("Loopback started at ${server.sampleUrl} (expected sha256=${server.sampleSha256})")
                            diagnostics = engine.initialize()
                            if (diagnostics.initError != null) {
                                appendLog("Init failed: ${diagnostics.initError}")
                                activeJobId = null
                                return@use
                            }
                            runCatching {
                                engine.inspect(server.sampleUrl, "$jobId-inspect")
                            }.onSuccess { info ->
                                appendLog("Inspect OK: extractor=${info.extractor}, title=${info.title}, formats=${info.formats.size}")
                            }.onFailure { err ->
                                appendLog("Inspect error: ${err.message}")
                            }

                            when (val outcome = engine.downloadAndHash(server.sampleUrl, jobId, formatInput.ifBlank { null }) { p ->
                                appendLog("Progress: ${p.percent}% (${p.line})")
                            }) {
                                is TransferOutcome.Completed -> {
                                    val matches = outcome.sha256 == server.sampleSha256
                                    appendLog("Loopback download OK: bytes=${outcome.bytes}, sha256=${outcome.sha256}, matches=$matches, path=${outcome.filePath}")
                                }
                                is TransferOutcome.Cancelled -> {
                                    appendLog("Loopback download cancelled: cleaned=${outcome.stagingCleaned}, remaining=${outcome.remainingFiles}")
                                }
                                is TransferOutcome.Failed -> {
                                    appendLog("Loopback download failed: ${outcome.message} ${outcome.causeDetail.orEmpty()}")
                                }
                            }
                        }
                        activeJobId = null
                    }
                },
            ) {
                Text("Run Local Loopback Proof")
            }
        }

        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            label = { Text("Public HTTP(S) URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = formatInput,
            onValueChange = { formatInput = it },
            label = { Text("Optional format ID (e.g. bestvideo+bestaudio)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    val jobId = "inspect-${UUID.randomUUID()}"
                    activeJobId = jobId
                    activeJob = scope.launch {
                        runCatching {
                            engine.inspect(urlInput, jobId)
                        }.onSuccess { info ->
                            diagnostics = engine.diagnostics()
                            appendLog("Inspect OK: ${info.extractor} / ${info.title} (${info.formats.size} formats)")
                        }.onFailure { err ->
                            appendLog("Inspect error: ${err.message}")
                        }
                        activeJobId = null
                    }
                },
            ) {
                Text("Inspect")
            }

            Button(
                onClick = {
                    val jobId = "dl-${UUID.randomUUID()}"
                    activeJobId = jobId
                    activeJob = scope.launch {
                        when (val outcome = engine.downloadAndHash(urlInput, jobId, formatInput.ifBlank { null }) { p ->
                            appendLog("Progress ${p.percent}% ETA ${p.etaSeconds}s: ${p.line}")
                        }) {
                            is TransferOutcome.Completed -> {
                                appendLog("Completed: ${outcome.bytes} bytes, sha256=${outcome.sha256}, elapsed=${outcome.elapsedMs}ms, path=${outcome.filePath}")
                            }
                            is TransferOutcome.Cancelled -> {
                                appendLog("Cancelled: stagingCleaned=${outcome.stagingCleaned}, remainingFiles=${outcome.remainingFiles}")
                            }
                            is TransferOutcome.Failed -> {
                                appendLog("Failed: ${outcome.message} ${outcome.causeDetail.orEmpty()}")
                            }
                        }
                        activeJobId = null
                    }
                },
            ) {
                Text("Download & Hash")
            }

            OutlinedButton(
                enabled = activeJobId != null,
                onClick = {
                    val jobId = activeJobId
                    if (jobId != null) {
                        val killed = engine.cancel(jobId)
                        activeJob?.cancel()
                        appendLog("Cancel requested for $jobId (processDestroyed=$killed)")
                    }
                },
            ) {
                Text("Cancel")
            }
        }

        HorizontalDivider()
        Text("Execution & Linker Log", style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = logs,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun DiagnosticsCard(diagnostics: EngineDiagnostics) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Device & Native Diagnostics", style = MaterialTheme.typography.titleSmall)
            Text("State: ${diagnostics.state} | API: ${diagnostics.sdkInt} | OS Page Size: ${diagnostics.osPageSizeBytes} bytes")
            Text("ABIs: ${diagnostics.supportedAbis.joinToString()}")
            Text("nativeLibraryDir: ${diagnostics.nativeLibraryDir}", style = MaterialTheme.typography.bodySmall)
            Text(
                "Binaries: python=${diagnostics.hasPython}, ffmpeg=${diagnostics.hasFfmpeg}, ffprobe=${diagnostics.hasFfprobe}, quickjs=${diagnostics.hasQuickJs}",
            )
            Text("yt-dlp version: ${diagnostics.ytDlpVersionName ?: diagnostics.ytDlpVersion ?: "(uninitialized)"}")
            if (diagnostics.initError != null) {
                Text(
                    text = "Error: ${diagnostics.initError}",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
