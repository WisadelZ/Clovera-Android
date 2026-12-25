/*
 * Copyright (C) 2026 WisadelZ
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.j2pmobile.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class Socks5hClientTest {

    @Test
    fun sendsDomainToProxyAndFetchesContentLengthBody() {
        var capturedHost = ""
        var capturedPort = -1
        val capturedRequest = ArrayList<String>()
        withFakeSocksProxy { input, out ->
            // greeting
            val greeting = readExact(input, 3)
            assertEquals(0x05, greeting[0].toInt() and 0xFF)
            assertEquals(0x01, greeting[1].toInt() and 0xFF)
            out.write(byteArrayOf(0x05, 0x00))
            out.flush()

            val head = readExact(input, 4)
            assertEquals(0x05, head[0].toInt() and 0xFF)
            assertEquals(0x01, head[1].toInt() and 0xFF)
            assertEquals(0x03, head[3].toInt() and 0xFF) // 域名交给代理解析
            val len = readExact(input, 1)[0].toInt() and 0xFF
            capturedHost = String(readExact(input, len), Charsets.UTF_8)
            val portBytes = readExact(input, 2)
            capturedPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)
            out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            out.flush()

            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                capturedRequest.add(line)
            }
            val body = "HELLO"
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body")
                    .toByteArray(Charsets.ISO_8859_1)
            )
            out.flush()
        }.use { proxy ->
            val bytes = Socks5hClient.fetch(
                "http://cover.test.invalid/path/img.jpg?x=1",
                "127.0.0.1",
                proxy.port,
                mapOf("User-Agent" to "TestUA", "Referer" to "https://www.pixiv.net/"),
            )
            proxy.await()
            proxy.error.get()?.let { throw it }
            assertEquals("HELLO", bytes?.let { String(it) })
            assertEquals("cover.test.invalid", capturedHost)
            assertEquals(80, capturedPort)
            assertTrue(capturedRequest[0].startsWith("GET /path/img.jpg?x=1 HTTP/1.1"))
            assertTrue(capturedRequest.contains("Host: cover.test.invalid"))
            assertTrue(capturedRequest.contains("User-Agent: TestUA"))
            assertTrue(capturedRequest.contains("Referer: https://www.pixiv.net/"))
        }
    }

    @Test
    fun decodesChunkedBodyAndFollowsRedirect() {
        val requests = ArrayList<String>()
        withFakeSocksProxy(connections = 2) { input, out ->
            readExact(input, 3)
            out.write(byteArrayOf(0x05, 0x00))
            out.flush()
            val head = readExact(input, 4)
            val len = readExact(input, 1)[0].toInt() and 0xFF
            readExact(input, len)
            readExact(input, 2)
            out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            out.flush()

            val requestLine = readLine(input) ?: ""
            requests.add(requestLine)
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
            }
            if (requestLine.contains("/old.jpg")) {
                out.write(
                    ("HTTP/1.1 302 Found\r\nLocation: /new.jpg\r\nContent-Length: 0\r\n\r\n")
                        .toByteArray(Charsets.ISO_8859_1)
                )
            } else {
                out.write(
                    ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" +
                        "5\r\nHELLO\r\n6\r\n WORLD\r\n0\r\n\r\n")
                        .toByteArray(Charsets.ISO_8859_1)
                )
            }
            out.flush()
        }.use { proxy ->
            val bytes = Socks5hClient.fetch(
                "http://cover.test.invalid/old.jpg",
                "127.0.0.1",
                proxy.port,
                mapOf("User-Agent" to "TestUA"),
            )
            proxy.await()
            proxy.error.get()?.let { throw it }
            assertEquals("HELLO WORLD", bytes?.let { String(it) })
            assertEquals(2, requests.size)
            assertTrue(requests[0].startsWith("GET /old.jpg"))
            assertTrue(requests[1].startsWith("GET /new.jpg"))
        }
    }

    @Test
    fun returnsNullWhenProxyRequiresAuthentication() {
        withFakeSocksProxy { input, out ->
            readExact(input, 3)
            out.write(byteArrayOf(0x05, 0xFF.toByte()))
            out.flush()
        }.use { proxy ->
            val bytes = Socks5hClient.fetch(
                "http://cover.test.invalid/a.jpg",
                "127.0.0.1",
                proxy.port,
                mapOf("User-Agent" to "TestUA"),
            )
            proxy.await()
            proxy.error.get()?.let { throw it }
            assertNull(bytes)
        }
    }

    /**
     * 启动一个一次性的假 SOCKS5 代理：接受 [connections] 个连接，把输入/输出交给 [handle]。
     * 返回 (端口, 服务端线程异常)；调用方用 `.use` 关闭，并用 [joinWorker] 等服务端跑完。
     */
    private fun withFakeSocksProxy(
        connections: Int = 1,
        handle: (InputStream, java.io.OutputStream) -> Unit,
    ): AutoCloseablePair {
        val server = ServerSocket(0)
        val error = AtomicReference<Throwable?>(null)
        val worker = thread {
            try {
                repeat(connections) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        handle(BufferedInputStream(socket.getInputStream()), socket.getOutputStream())
                    }
                }
            } catch (t: Throwable) {
                error.set(t)
            }
        }
        return AutoCloseablePair(server.localPort, error, worker) {
            runCatching { server.close() }
        }
    }

    private class AutoCloseablePair(
        val port: Int,
        val error: AtomicReference<Throwable?>,
        private val worker: Thread,
        private val onClose: () -> Unit,
    ) : AutoCloseable {
        fun await() {
            runCatching { worker.join(3000) }
        }

        override fun close() {
            runCatching { worker.join(3000) }
            onClose()
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read < 0) throw java.io.EOFException()
            offset += read
        }
        return buf
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, len, Charsets.ISO_8859_1)
            }
            buf.write(b)
        }
    }
}
