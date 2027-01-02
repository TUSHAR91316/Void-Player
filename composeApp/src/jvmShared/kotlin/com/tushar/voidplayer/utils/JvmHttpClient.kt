package com.tushar.voidplayer.utils

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

internal object JvmHttpClient {

    fun readBoundedText(inputStream: InputStream, maxBytes: Int): String? {
        inputStream.use { stream ->
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    fun get(
        urlString: String,
        userAgent: String,
        accept: String = "application/json",
        timeoutMs: Int = 5000,
        maxBytes: Int = 1024 * 1024
    ): Pair<Int, String?> {
        var connection: HttpURLConnection? = null
        return try {
            val url = URI(urlString).toURL()
            if (!url.protocol.equals("https", ignoreCase = true)) {
                return -1 to null
            }
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", accept)
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
            }
            val code = connection.responseCode
            val body = if (code == HttpURLConnection.HTTP_OK) {
                readBoundedText(connection.inputStream, maxBytes)
            } else {
                null
            }
            code to body
        } finally {
            connection?.disconnect()
        }
    }
}
