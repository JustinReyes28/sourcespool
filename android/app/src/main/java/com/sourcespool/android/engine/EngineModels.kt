package com.sourcespool.android.engine

enum class EngineState {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    FAILED,
}

data class EngineDiagnostics(
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val osPageSizeBytes: Long,
    val nativeLibraryDir: String,
    val hasPython: Boolean,
    val hasFfmpeg: Boolean,
    val hasFfprobe: Boolean,
    val hasQuickJs: Boolean,
    val ytDlpVersion: String?,
    val ytDlpVersionName: String?,
    val state: EngineState,
    val initError: String? = null,
)

data class FormatOption(
    val id: String,
    val ext: String,
    val note: String?,
    val filesizeBytes: Long?,
    val isAudioOnly: Boolean,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
)

data class InspectionResult(
    val sourceUrl: String,
    val extractor: String,
    val sourceId: String,
    val title: String,
    val formats: List<FormatOption>,
    val rawStdout: String,
)

data class TransferProgress(
    val percent: Float,
    val etaSeconds: Long,
    val line: String,
)

sealed interface TransferOutcome {
    data class Completed(
        val filePath: String,
        val bytes: Long,
        val sha256: String,
        val elapsedMs: Long,
    ) : TransferOutcome

    data class Cancelled(
        val stagingCleaned: Boolean,
        val remainingFiles: Int,
    ) : TransferOutcome

    data class Failed(
        val message: String,
        val causeDetail: String? = null,
    ) : TransferOutcome
}
