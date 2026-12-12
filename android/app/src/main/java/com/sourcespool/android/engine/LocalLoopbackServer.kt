package com.sourcespool.android.engine

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Serves a deterministic, tiny generated MP4-compatible container fixture over 127.0.0.1
 * so on-device Milestone 6.1 verification works completely offline with zero cellular traffic.
 */
class LocalLoopbackServer : Closeable {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    val sampleBytes: ByteArray = buildSamplePayload()
    val sampleSha256: String = sha256Hex(sampleBytes)

    val port: Int
        get() = serverSocket?.localPort ?: error("LocalLoopbackServer is not started")

    val sampleUrl: String
        get() = "http://127.0.0.1:$port/sample.mp4"

    val slowUrl: String
        get() = "http://127.0.0.1:$port/slow.mp4"

    fun start(): Int {
        if (running.get()) return port
        val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        running.set(true)
        acceptThread = thread(start = true, isDaemon = true, name = "sourcespool-loopback") {
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    thread(start = true, isDaemon = true) {
                        handleClient(client)
                    }
                } catch (_: Exception) {
                    break
                }
            }
        }
        return socket.localPort
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 5000
            val requestLine = readLine(socket.getInputStream()) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val path = parts.getOrNull(1) ?: "/"
            // Drain request headers
            while (true) {
                val line = readLine(socket.getInputStream())
                if (line.isNullOrEmpty()) break
            }

            val output = socket.getOutputStream()
            when {
                path == "/sample.mp4" || path == "/slow.mp4" -> {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: video/mp4\r\n")
                        append("Content-Length: ${sampleBytes.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(headers.toByteArray(Charsets.US_ASCII))
                    if (method != "HEAD") {
                        if (path == "/slow.mp4") {
                            var offset = 0
                            while (running.get() && offset < sampleBytes.size) {
                                val chunk = minOf(64, sampleBytes.size - offset)
                                output.write(sampleBytes, offset, chunk)
                                output.flush()
                                offset += chunk
                                Thread.sleep(100)
                            }
                        } else {
                            output.write(sampleBytes)
                        }
                    }
                    output.flush()
                }

                else -> {
                    val body = "Not Found".toByteArray(Charsets.UTF_8)
                    val headers = buildString {
                        append("HTTP/1.1 404 Not Found\r\n")
                        append("Content-Length: ${body.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(headers.toByteArray(Charsets.US_ASCII))
                    output.write(body)
                    output.flush()
                }
            }
        }
    }

    override fun close() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptThread = null
    }

    companion object {
        private fun readLine(input: InputStream): String? {
            val buffer = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (buffer.size() == 0) null else buffer.toString(Charsets.US_ASCII.name())
                }
                if (b == '\n'.code) {
                    return buffer.toString(Charsets.US_ASCII.name()).trimEnd('\r')
                }
                buffer.write(b)
            }
        }

        private fun buildSamplePayload(): ByteArray {
            // Minimal deterministic ISO BMFF 'ftyp' header + mdat filler bytes (4,096 bytes)
            val ftyp = byteArrayOf(
                0x00, 0x00, 0x00, 0x18,
                'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                0x00, 0x00, 0x02, 0x00,
                'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '1'.code.toByte(),
            )
            val mdatSize = 4072
            val payload = ByteArray(ftyp.size + mdatSize)
            System.arraycopy(ftyp, 0, payload, 0, ftyp.size)
            payload[ftyp.size] = ((mdatSize ushr 24) and 0xff).toByte()
            payload[ftyp.size + 1] = ((mdatSize ushr 16) and 0xff).toByte()
            payload[ftyp.size + 2] = ((mdatSize ushr 8) and 0xff).toByte()
            payload[ftyp.size + 3] = (mdatSize and 0xff).toByte()
            payload[ftyp.size + 4] = 'm'.code.toByte()
            payload[ftyp.size + 5] = 'd'.code.toByte()
            payload[ftyp.size + 6] = 'a'.code.toByte()
            payload[ftyp.size + 7] = 't'.code.toByte()
            for (i in (ftyp.size + 8) until payload.size) {
                payload[i] = (i and 0xff).toByte()
            }
            return payload
        }

        private fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString(separator = "") { b -> "%02x".format(b.toInt() and 0xff) }
        }
    }
}
