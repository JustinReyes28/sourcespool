package com.sourcespool.android.engine

interface MediaEngine {
    suspend fun initialize(): EngineDiagnostics
    fun diagnostics(): EngineDiagnostics
    suspend fun inspect(url: String, jobId: String): InspectionResult
    suspend fun downloadAndHash(
        url: String,
        jobId: String,
        formatId: String? = null,
        onProgress: (TransferProgress) -> Unit = {},
    ): TransferOutcome
    fun cancel(jobId: String): Boolean
}
