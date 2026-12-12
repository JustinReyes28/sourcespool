package com.sourcespool.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpCommandBuilderTest {
    @Test
    fun buildsInspectOptionsWithSeparatorBeforeUrl() {
        val args = YtDlpCommandBuilder.buildInspectOptions("https://example.com/video")
        assertEquals(
            listOf(
                "--dump-single-json",
                "--no-playlist",
                "--ignore-config",
                "--no-cache-dir",
                "--",
                "https://example.com/video",
            ),
            args,
        )
    }

    @Test
    fun buildsDownloadOptionsWithMergedStreamContainerAndFormat() {
        val args = YtDlpCommandBuilder.buildDownloadOptions(
            rawUrl = "https://example.com/video",
            outputTemplate = "/data/staging/job1/%(title)s.%(ext)s",
            formatId = "137+140",
        )
        assertEquals(
            listOf(
                "--no-playlist",
                "--ignore-config",
                "--no-cache-dir",
                "--newline",
                "-f",
                "137+140",
                "--merge-output-format",
                "mkv",
                "-o",
                "/data/staging/job1/%(title)s.%(ext)s",
                "--",
                "https://example.com/video",
            ),
            args,
        )
    }

    @Test
    fun omitsMergeFlagForSingleFormat() {
        val args = YtDlpCommandBuilder.buildDownloadOptions(
            rawUrl = "http://127.0.0.1:8080/sample.mp4",
            outputTemplate = "/data/staging/job2/clip.mp4",
            formatId = "best",
        )
        assertFalse(args.contains("--merge-output-format"))
        assertTrue(args.indexOf("--") == args.size - 2)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFlagLikeFormatSelector() {
        YtDlpCommandBuilder.buildDownloadOptions(
            rawUrl = "https://example.com/video",
            outputTemplate = "/data/staging/out.mp4",
            formatId = "--exec",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsafeUrl() {
        YtDlpCommandBuilder.buildInspectOptions("ftp://example.com/video")
    }
}
