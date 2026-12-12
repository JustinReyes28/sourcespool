package com.sourcespool.android.engine

import android.content.Context
import android.os.Build
import android.os.Process as AndroidProcess
import android.system.Os
import android.system.OsConstants
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class YoutubeDlAndroidEngine(context: Context) : MediaEngine {
    private val appContext: Context = context.applicationContext
    private val initMutex = Mutex()
    private val cancelledJobs = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var state: EngineState = EngineState.UNINITIALIZED

    @Volatile
    private var initError: String? = null

    override suspend fun initialize(): EngineDiagnostics = withContext(Dispatchers.IO) {
        initMutex.withLock {
            if (state == EngineState.READY) {
                return@withContext diagnostics()
            }
            state = EngineState.INITIALIZING
            initError = null
            try {
                YoutubeDL.getInstance().init(appContext)
                FFmpeg.getInstance().init(appContext)
                state = EngineState.READY
            } catch (t: Throwable) {
                state = EngineState.FAILED
                initError = "${t::class.java.simpleName}: ${t.message ?: "Unknown initialization failure"}"
            }
            diagnostics()
        }
    }

    override fun diagnostics(): EngineDiagnostics {
        val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)
        val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(-1L)
        val ytDlpVersion = runCatching { YoutubeDL.getInstance().version(appContext) }.getOrNull()
        val ytDlpVersionName = runCatching { YoutubeDL.getInstance().versionName(appContext) }.getOrNull()

        return EngineDiagnostics(
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            osPageSizeBytes = pageSize,
            nativeLibraryDir = nativeDir.absolutePath,
            hasPython = File(nativeDir, "libpython.so").exists(),
            hasFfmpeg = File(nativeDir, "libffmpeg.so").exists(),
            hasFfprobe = File(nativeDir, "libffprobe.so").exists(),
            hasQuickJs = File(nativeDir, "libqjs.so").exists(),
            ytDlpVersion = ytDlpVersion,
            ytDlpVersionName = ytDlpVersionName,
            state = state,
            initError = initError,
        )
    }

    override suspend fun inspect(url: String, jobId: String): InspectionResult = withContext(Dispatchers.IO) {
        ensureReady()
        cancelledJobs.remove(jobId)
        val args = YtDlpCommandBuilder.buildInspectOptions(url)
        val validatedUrl = args.last()
        val request = YoutubeDLRequest(emptyList()).addCommands(args)

        val response = try {
            YoutubeDL.getInstance().execute(request, jobId, null)
        } catch (e: YoutubeDL.CanceledException) {
            throw CancellationException("Inspection cancelled", e)
        } catch (t: Throwable) {
            if (cancelledJobs.contains(jobId)) {
                throw CancellationException("Inspection cancelled", t)
            }
            throw IllegalStateException(formatError(t), t)
        }

        parseInspectionJson(validatedUrl, response.out)
    }

    override suspend fun downloadAndHash(
        url: String,
        jobId: String,
        formatId: String?,
        onProgress: (TransferProgress) -> Unit,
    ): TransferOutcome = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        try {
            ensureReady()
        } catch (t: Throwable) {
            return@withContext TransferOutcome.Failed(
                message = "Engine not initialized",
                causeDetail = formatError(t),
            )
        }

        cancelledJobs.remove(jobId)
        val jobStagingDir = File(appContext.noBackupFilesDir, "staging/$jobId")
        if (jobStagingDir.exists()) {
            jobStagingDir.deleteRecursively()
        }
        jobStagingDir.mkdirs()

        val outputTemplate = File(jobStagingDir, "%(title).80B-%(id)s.%(ext)s").absolutePath
        val args = try {
            YtDlpCommandBuilder.buildDownloadOptions(
                rawUrl = url,
                outputTemplate = outputTemplate,
                formatId = formatId,
                mergeToMkv = formatId?.contains("+") == true,
            )
        } catch (e: IllegalArgumentException) {
            jobStagingDir.deleteRecursively()
            return@withContext TransferOutcome.Failed(
                message = e.message ?: "Invalid download options",
            )
        }

        val request = YoutubeDLRequest(emptyList()).addCommands(args)
        var executionError: Throwable? = null
        var wasCancelled = false

        try {
            YoutubeDL.getInstance().execute(request, jobId) { progress, eta, line ->
                onProgress(TransferProgress(percent = progress, etaSeconds = eta, line = line))
            }
        } catch (_: YoutubeDL.CanceledException) {
            wasCancelled = true
        } catch (t: Throwable) {
            if (cancelledJobs.contains(jobId)) {
                wasCancelled = true
            } else {
                executionError = t
            }
        }

        if (wasCancelled || cancelledJobs.contains(jobId)) {
            terminateLeftoverEngineChildren()
            val deleted = jobStagingDir.deleteRecursively()
            val remaining = jobStagingDir.listFiles()?.size ?: 0
            return@withContext TransferOutcome.Cancelled(
                stagingCleaned = deleted || !jobStagingDir.exists(),
                remainingFiles = remaining,
            )
        }

        if (executionError != null) {
            return@withContext TransferOutcome.Failed(
                message = executionError.message ?: "Download failed",
                causeDetail = formatError(executionError),
            )
        }

        val candidates = jobStagingDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    !file.name.endsWith(".part") &&
                    !file.name.endsWith(".ytdl") &&
                    !file.name.endsWith(".temp")
            }
            .orEmpty()

        val outputFile = candidates.maxByOrNull { it.length() }
            ?: return@withContext TransferOutcome.Failed(
                message = "No finalized media file produced in staging directory.",
                causeDetail = "Staging entries: ${jobStagingDir.listFiles()?.joinToString { it.name }.orEmpty()}",
            )

        val sha256 = FileHasher.sha256(outputFile)
        val elapsedMs = System.currentTimeMillis() - startMs
        TransferOutcome.Completed(
            filePath = outputFile.absolutePath,
            bytes = outputFile.length(),
            sha256 = sha256,
            elapsedMs = elapsedMs,
        )
    }

    override fun cancel(jobId: String): Boolean {
        cancelledJobs.add(jobId)
        val destroyed = runCatching { YoutubeDL.getInstance().destroyProcessById(jobId) }.getOrDefault(false)
        terminateLeftoverEngineChildren()
        return destroyed
    }

    private suspend fun ensureReady() {
        if (state != EngineState.READY) {
            val diag = initialize()
            if (diag.state != EngineState.READY) {
                throw IllegalStateException(diag.initError ?: "Engine failed to initialize")
            }
        }
    }

    private fun terminateLeftoverEngineChildren() {
        val pids = ProcessTreeKiller.collectMatchingSubtreesBottomUp(
            parentPid = AndroidProcess.myPid(),
            commPrefixes = ENGINE_COMM_PREFIXES,
        )
        if (pids.isNotEmpty()) {
            ProcessTreeKiller.terminatePids(pids, signal = 15)
            ProcessTreeKiller.terminatePids(pids, signal = 9)
        }
    }

    private fun parseInspectionJson(sourceUrl: String, stdout: String): InspectionResult {
        val jsonLine = stdout.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith("{") && it.endsWith("}") }
            ?: throw IllegalStateException("yt-dlp did not emit JSON metadata.")

        val root = JSONObject(jsonLine)
        val extractor = root.optString("extractor_key", root.optString("extractor", "unknown"))
        val sourceId = root.optString("id", "")
        val title = root.optString("title", sourceId.ifBlank { "Untitled" })

        val formats = ArrayList<FormatOption>()
        val formatsArray = root.optJSONArray("formats")
        if (formatsArray != null) {
            for (i in 0 until formatsArray.length()) {
                val obj = formatsArray.optJSONObject(i) ?: continue
                val id = obj.optString("format_id", "")
                if (id.isBlank()) continue
                val ext = obj.optString("ext", "")
                val note = obj.optString("format_note", obj.optString("format", "")).ifBlank { null }
                val filesize = when {
                    obj.has("filesize") && !obj.isNull("filesize") -> obj.optLong("filesize")
                    obj.has("filesize_approx") && !obj.isNull("filesize_approx") -> obj.optLong("filesize_approx")
                    else -> null
                }
                val vcodec = obj.optString("vcodec", "none")
                val acodec = obj.optString("acodec", "none")
                val hasVideo = vcodec != "none" && vcodec.isNotBlank()
                val hasAudio = acodec != "none" && acodec.isNotBlank()
                formats += FormatOption(
                    id = id,
                    ext = ext,
                    note = note,
                    filesizeBytes = filesize,
                    isAudioOnly = !hasVideo && hasAudio,
                    hasVideo = hasVideo,
                    hasAudio = hasAudio,
                )
            }
        }

        return InspectionResult(
            sourceUrl = sourceUrl,
            extractor = extractor,
            sourceId = sourceId,
            title = title,
            formats = formats,
            rawStdout = stdout,
        )
    }

    private fun formatError(t: Throwable): String {
        val cause = t.cause?.let { " | cause: ${it::class.java.simpleName}: ${it.message}" }.orEmpty()
        return "${t::class.java.simpleName}: ${t.message ?: "(no message)"}$cause"
    }

    companion object {
        private val ENGINE_COMM_PREFIXES = setOf(
            "libpython",
            "python",
            "libffmpeg",
            "ffmpeg",
            "libffprobe",
            "ffprobe",
            "libqjs",
            "qjs",
        )
    }
}
