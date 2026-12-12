package com.sourcespool.android.engine

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object FileHasher {
    private const val BUFFER_SIZE = 8192

    fun sha256(file: File): String {
        require(file.isFile) { "Cannot hash missing or non-regular file: ${file.path}" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
    }
}
