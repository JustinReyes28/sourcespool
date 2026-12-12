package com.sourcespool.android.engine

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileHasherTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun computesKnownSha256ForEmptyAndMultiChunkFiles() {
        val empty = tempFolder.newFile("empty.bin")
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            FileHasher.sha256(empty),
        )

        val hello = tempFolder.newFile("hello.txt")
        hello.writeText("hello sourcespool", Charsets.UTF_8)
        assertEquals(
            "e0d8549c62172e6f0a31ef1cce25bb9f230d5fa91cd45dec4281e04c11538f2e",
            FileHasher.sha256(hello),
        )

        val big = tempFolder.newFile("big.bin")
        val bytes = ByteArray(32_768) { idx -> (idx % 251).toByte() }
        big.writeBytes(bytes)
        assertEquals(
            "09fed9cbfb98b6ab0f3e8ff63b7b1f9b0e07d58b225295c78fdc023cc4985a72",
            FileHasher.sha256(big),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun throwsForMissingFile() {
        val missing = tempFolder.root.resolve("does-not-exist.mp4")
        FileHasher.sha256(missing)
    }
}
