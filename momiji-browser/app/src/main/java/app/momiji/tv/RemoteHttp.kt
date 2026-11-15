package app.momiji.tv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal object RemoteHttp {
    private const val MAX_HEADER_BYTES = 16_384
    private const val MAX_BODY_BYTES = 32_768
    private const val END_OF_HEADERS = "\r\n\r\n"

    data class Head(val method: String, val path: String, val headers: Map<String, String>, val bodyLength: Int)
    class Rejected(val status: Int, message: String) : IOException(message)

    fun readHead(input: InputStream): Head? {
        val bytes = ByteArrayOutputStream()
        var matched = 0
        while (bytes.size() < MAX_HEADER_BYTES) {
            val next = input.read()
            if (next < 0) return null
            bytes.write(next)
            matched = when (next.toChar()) {
                END_OF_HEADERS[matched] -> matched + 1
                '\r' -> 1
                else -> 0
            }
            if (matched == END_OF_HEADERS.length) return parse(bytes.toString("ISO-8859-1"))
        }
        throw Rejected(431, "Headers too large")
    }

    private fun parse(raw: String): Head {
        val lines = raw.removeSuffix(END_OF_HEADERS).split("\r\n")
        val request = lines[0].split(' ', limit = 4)
        if (request.size != 3 || request[0].isEmpty() || !request[1].startsWith('/') ||
            (request[2] != "HTTP/1.1" && request[2] != "HTTP/1.0")
        ) throw Rejected(400, "Invalid request")

        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            val delimiter = line.indexOf(':')
            if (delimiter <= 0) throw Rejected(400, "Invalid header")
            val name = line.substring(0, delimiter).lowercase()
            if (!name.all { it in 'a'..'z' || it in '0'..'9' || it in "!#$%&'*+-.^`_|~" }) {
                throw Rejected(400, "Invalid header name")
            }
            val value = line.substring(delimiter + 1).trim(' ', '\t')
            if (value.any { it < ' ' && it != '\t' || it == '\u007f' }) throw Rejected(400, "Invalid header value")
            val previous = headers.putIfAbsent(name, value)
            if (previous != null && name in SINGLE_HEADERS) throw Rejected(400, "Duplicate header")
        }
        val length = headers["content-length"]?.let { value ->
            if (value.isEmpty() || value.any { it !in '0'..'9' }) throw Rejected(400, "Invalid Content-Length")
            value.toIntOrNull()?.takeIf { it <= MAX_BODY_BYTES } ?: throw Rejected(413, "Too large")
        } ?: 0
        return Head(request[0], request[1], headers, length)
    }

    private val SINGLE_HEADERS = setOf("host", "origin", "content-length", "transfer-encoding")
}
