package com.sourcespool.android.engine

object YtDlpCommandBuilder {
    fun buildInspectOptions(rawUrl: String): List<String> {
        val url = requireValidUrl(rawUrl)
        return listOf(
            "--dump-single-json",
            "--no-playlist",
            "--ignore-config",
            "--no-cache-dir",
            "--",
            url,
        )
    }

    fun buildDownloadOptions(
        rawUrl: String,
        outputTemplate: String,
        formatId: String? = null,
        mergeToMkv: Boolean = false,
    ): List<String> {
        val url = requireValidUrl(rawUrl)
        val trimmedTemplate = outputTemplate.trim()
        require(trimmedTemplate.isNotEmpty()) { "Output template must not be blank." }
        require(!trimmedTemplate.startsWith("-")) { "Output template cannot start with '-'." }

        val options = mutableListOf(
            "--no-playlist",
            "--ignore-config",
            "--no-cache-dir",
            "--newline",
        )

        val cleanFormat = formatId?.trim()
        if (!cleanFormat.isNullOrEmpty()) {
            require(!cleanFormat.startsWith("-")) { "Format selector cannot start with '-'." }
            for (ch in cleanFormat) {
                require(!ch.isWhitespace() && ch.code >= 0x20 && ch.code != 0x7f) {
                    "Format selector cannot contain whitespace or control characters."
                }
            }
            options += "-f"
            options += cleanFormat
            if (mergeToMkv || cleanFormat.contains("+")) {
                options += "--merge-output-format"
                options += "mkv"
            }
        } else if (mergeToMkv) {
            options += "--merge-output-format"
            options += "mkv"
        }

        options += "-o"
        options += trimmedTemplate
        options += "--"
        options += url
        return options
    }

    private fun requireValidUrl(rawUrl: String): String =
        when (val result = UrlValidator.validate(rawUrl)) {
            is UrlValidationResult.Valid -> result.normalizedUrl
            is UrlValidationResult.Invalid -> throw IllegalArgumentException(result.reason)
        }
}
