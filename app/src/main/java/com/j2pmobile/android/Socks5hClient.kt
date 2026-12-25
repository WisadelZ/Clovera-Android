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

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 最小 SOCKS5h HTTP(S) 取图客户端（仅 `CoverImage` 取封面用）。
 *
 * 与系统 `HttpURLConnection + Proxy.Type.SOCKS` 的差别：目标域名以 SOCKS5 的
 * ATYP=3（域名）交给代理端解析，不做本地 DNS 查询 —— 与 Python 侧的 `socks5h://`
 * 行为一致，避免本地 DNS 污染导致封面失败。仅支持无认证 SOCKS5、GET、最多 3 次重定向。
 */
internal object Socks5hClient {

    private const val MAX_LINE = 8192
    private const val MAX_HEADER_BYTES = 65536
    private const val MAX_BODY_BYTES = 64 * 1024 * 1024

    private class Outcome(val status: Int, val headers: Map<String, String>, val body: ByteArray)

    fun fetch(
        url: String,
        proxyHost: String,
        proxyPort: Int,
        headers: Map<String, String>,
        connectTimeoutMs: Int = 15000,
        readTimeoutMs: Int = 15000,
        maxRedirects: Int = 3,
        maxBytes: Int = MAX_BODY_BYTES,
    ): ByteArray? {
        var current = url
        for (step in 0..maxRedirects) {
            val outcome = fetchOnce(
                current, proxyHost, proxyPort, headers,
                connectTimeoutMs, readTimeoutMs, maxBytes,
            ) ?: return null
            val location = outcome.headers["location"]
            if (outcome.status in 300..399 && !location.isNullOrBlank() && step < maxRedirects) {
                current = try {
                    URI(current).resolve(location.trim()).toString()
                } catch (_: Throwable) {
                    return null
                }
                continue
            }
            if (outcome.status != 200) return null
            return outcome.body
        }
        return null
    }

    private fun fetchOnce(
        url: String,
        proxyHost: String,
        proxyPort: Int,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        maxBytes: Int,
    ): Outcome? {
        var raw: Socket? = null
        var active: Socket? = null
        try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host ?: return null
            val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
            val path = buildString {
                append(uri.rawPath?.ifEmpty { "/" } ?: "/")
                uri.rawQuery?.let { append('?').append(it) }
            }

            val socket = Socket()
            raw = socket
            socket.connect(InetSocketAddress(proxyHost, proxyPort), connectTimeoutMs)
            socket.soTimeout = readTimeoutMs
            val proxyOut = socket.getOutputStream()
            val proxyIn = BufferedInputStream(socket.getInputStream())
            if (!socksHandshake(proxyOut, proxyIn, host, port)) return null

            val dataSocket: Socket = if (scheme == "https") {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(socket, host, port, true) as SSLSocket
                ssl.soTimeout = readTimeoutMs
                ssl.sslParameters = ssl.sslParameters.apply {
                    endpointIdentificationAlgorithm = "HTTPS"
                }
                ssl.startHandshake()
                ssl
            } else {
                socket
            }
            active = dataSocket

            val request = buildRequest(host, port, scheme, path, headers)
            val out = dataSocket.getOutputStream()
            out.write(request.toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val input = BufferedInputStream(dataSocket.getInputStream())
            val statusLine = readLine(input) ?: return null
            val parts = statusLine.split(" ", limit = 3)
            val status = parts.getOrNull(1)?.toIntOrNull() ?: return null
            val respHeaders = LinkedHashMap<String, String>()
            var headerBytes = statusLine.length
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                headerBytes += line.length
                if (headerBytes > MAX_HEADER_BYTES) return null
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    respHeaders[key] = respHeaders[key]?.let { "$it, $value" } ?: value
                }
            }
            if (status != 200) return Outcome(status, respHeaders, ByteArray(0))
            val body = readBody(input, respHeaders, maxBytes) ?: return null
            return Outcome(status, respHeaders, body)
        } catch (_: Throwable) {
            return null
        } finally {
            try {
                (active ?: raw)?.close()
            } catch (_: Throwable) {
                // 关闭失败不影响取图结果
            }
        }
    }

    private fun socksHandshake(
        out: OutputStream,
        input: InputStream,
        host: String,
        port: Int,
    ): Boolean {
        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greeting = readExact(input, 2)
        if ((greeting[0].toInt() and 0xFF) != 0x05 || (greeting[1].toInt() and 0xFF) != 0x00) {
            return false
        }
        val hostBytes = host.toByteArray(Charsets.UTF_8)
        if (hostBytes.isEmpty() || hostBytes.size > 255) return false
        val connect = ByteArrayOutputStream()
        connect.write(0x05)
        connect.write(0x01)
        connect.write(0x00)
        connect.write(0x03)
        connect.write(hostBytes.size)
        connect.write(hostBytes)
        connect.write((port ushr 8) and 0xFF)
        connect.write(port and 0xFF)
        out.write(connect.toByteArray())
        out.flush()

        val head = readExact(input, 4)
        if ((head[0].toInt() and 0xFF) != 0x05 || (head[1].toInt() and 0xFF) != 0x00) {
            return false
        }
        when (head[3].toInt() and 0xFF) {
            0x01 -> readExact(input, 4)
            0x03 -> {
                val length = readExact(input, 1)[0].toInt() and 0xFF
                readExact(input, length)
            }
            0x04 -> readExact(input, 16)
            else -> return false
        }
        readExact(input, 2)
        return true
    }

    private fun buildRequest(
        host: String,
        port: Int,
        scheme: String,
        path: String,
        headers: Map<String, String>,
    ): String {
        val hostHeader = if ((scheme == "http" && port != 80) || (scheme == "https" && port != 443)) {
            "$host:$port"
        } else {
            host
        }
        val sb = StringBuilder()
        sb.append("GET ").append(path).append(" HTTP/1.1\r\n")
        sb.append("Host: ").append(hostHeader).append("\r\n")
        var hasAccept = false
        for ((key, value) in headers) {
            if (key.equals("Host", ignoreCase = true)) continue
            if (key.equals("Accept", ignoreCase = true)) hasAccept = true
            sb.append(key).append(": ").append(value).append("\r\n")
        }
        if (!hasAccept) {
            sb.append("Accept: image/avif,image/webp,image/apng,image/*,*/*;q=0.8\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        return sb.toString()
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read < 0) throw EOFException()
            offset += read
        }
        return buf
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (buf.size() == 0) return null
                val bytes = buf.toByteArray()
                return String(bytes, 0, bytes.size, Charsets.ISO_8859_1)
            }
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
            if (buf.size() > MAX_LINE) return null
        }
    }

    private fun readBody(
        input: BufferedInputStream,
        headers: Map<String, String>,
        maxBytes: Int,
    ): ByteArray? {
        val transferEncoding = headers["transfer-encoding"]?.lowercase() ?: ""
        if (transferEncoding.contains("chunked")) return readChunked(input, maxBytes)
        val length = headers["content-length"]?.trim()?.toLongOrNull()
        if (length != null) {
            if (length < 0 || length > maxBytes) return null
            val size = length.toInt()
            val out = ByteArrayOutputStream(minOf(size, 1 shl 20))
            val buf = ByteArray(16 * 1024)
            var remaining = size
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read < 0) return null
                out.write(buf, 0, read)
                remaining -= read
            }
            return out.toByteArray()
        }
        return readUntilEof(input, maxBytes)
    }

    private fun readChunked(input: BufferedInputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val line = readLine(input) ?: return null
            val size = line.substringBefore(';').trim().toLongOrNull(16) ?: return null
            if (size == 0L) {
                while (true) {
                    val trailer = readLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                return out.toByteArray()
            }
            if (size < 0 || out.size().toLong() + size > maxBytes) return null
            var remaining = size.toInt()
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read < 0) return null
                out.write(buf, 0, read)
                remaining -= read
            }
            val crlf = readExact(input, 2)
            if (crlf[0] != '\r'.code.toByte() || crlf[1] != '\n'.code.toByte()) return null
        }
    }

    private fun readUntilEof(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (out.size().toLong() + read > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
