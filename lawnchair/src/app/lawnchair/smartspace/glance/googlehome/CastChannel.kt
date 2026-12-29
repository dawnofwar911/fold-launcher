package app.lawnchair.smartspace.glance.googlehome

import android.annotation.SuppressLint
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Fold Launcher: one Cast v2 connection to a receiver on the home Wi-Fi (port 8009 for a device,
 * other ports for speaker groups): TLS, then 4-byte big-endian length-prefixed `CastMessage`
 * protobufs, encoded by hand here (the message has seven fields; no protobuf dependency needed).
 *
 * Receivers present a self-signed certificate, so this accepts any certificate, but only for a
 * private/link-local address ([CastDiscovery.isLan]); anything else is refused before connecting.
 * Not thread-safe for reading; [send] may be called from any thread.
 */
class CastChannel private constructor(private val socket: SSLSocket) {

    data class Message(
        val sourceId: String,
        val destinationId: String,
        val namespace: String,
        /** Null for a binary payload, which nothing here uses. */
        val payload: String?,
    )

    private val input = DataInputStream(socket.inputStream)
    private val output: OutputStream = socket.outputStream
    private val writeLock = Any()

    @Volatile var closed = false
        private set

    fun send(sourceId: String, destinationId: String, namespace: String, payload: String) {
        val body = encode(sourceId, destinationId, namespace, payload)
        if (body.size > MAX_MESSAGE_BYTES) throw IOException("message too large")
        val frame = ByteArray(4 + body.size)
        frame[0] = (body.size ushr 24).toByte()
        frame[1] = (body.size ushr 16).toByte()
        frame[2] = (body.size ushr 8).toByte()
        frame[3] = body.size.toByte()
        System.arraycopy(body, 0, frame, 4, body.size)
        synchronized(writeLock) {
            output.write(frame)
            output.flush()
        }
    }

    /**
     * The next message, or null when nothing arrived within the socket's read timeout (the
     * connection is still fine). A timeout in the middle of a message is an [IOException].
     */
    fun receive(): Message? {
        val first = try {
            input.read()
        } catch (e: SocketTimeoutException) {
            return null
        }
        if (first < 0) throw IOException("closed by receiver")
        val header = ByteArray(3)
        input.readFully(header)
        val length = (first shl 24) or ((header[0].toInt() and 0xff) shl 16) or
            ((header[1].toInt() and 0xff) shl 8) or (header[2].toInt() and 0xff)
        if (length < 0 || length > MAX_MESSAGE_BYTES) throw IOException("bad frame length")
        val body = ByteArray(length)
        input.readFully(body)
        return decode(body)
    }

    fun close() {
        closed = true
        runCatching { socket.close() }
    }

    companion object {
        const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        const val RECEIVER_ID = "receiver-0"

        private const val MAX_MESSAGE_BYTES = 256 * 1024
        private const val CONNECT_TIMEOUT_MS = 3_000

        private val sslContext: SSLContext by lazy {
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(LanTrustManager()), null) }
        }

        /** Opens the TLS connection; [readTimeoutMs] is how long [receive] waits before returning null. */
        fun open(address: InetAddress, port: Int, readTimeoutMs: Int): CastChannel {
            if (!CastDiscovery.isLan(address)) throw IOException("not a LAN address")
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
                plain.soTimeout = CONNECT_TIMEOUT_MS * 2
                plain.tcpNoDelay = true
                val ssl = sslContext.socketFactory.createSocket(plain, address.hostAddress, port, true) as SSLSocket
                try {
                    ssl.startHandshake()
                    ssl.soTimeout = readTimeoutMs
                    return CastChannel(ssl)
                } catch (e: Exception) {
                    runCatching { ssl.close() }
                    throw e
                }
            } catch (e: Exception) {
                runCatching { plain.close() }
                throw e
            }
        }

        // --- CastMessage protobuf (cast_channel.proto) ---
        // 1 protocol_version (enum, 0 = CASTV2_1_0), 2 source_id, 3 destination_id, 4 namespace,
        // 5 payload_type (enum, 0 = STRING, 1 = BINARY), 6 payload_utf8, 7 payload_binary

        fun encode(sourceId: String, destinationId: String, namespace: String, payload: String): ByteArray {
            val out = ByteArrayOutputStream()
            writeVarintField(out, 1, 0)
            writeStringField(out, 2, sourceId)
            writeStringField(out, 3, destinationId)
            writeStringField(out, 4, namespace)
            writeVarintField(out, 5, 0)
            writeStringField(out, 6, payload)
            return out.toByteArray()
        }

        fun decode(bytes: ByteArray): Message {
            var source = ""
            var destination = ""
            var namespace = ""
            var payload: String? = null
            val reader = Reader(bytes)
            while (!reader.done) {
                val key = reader.varint()
                val field = (key ushr 3).toInt()
                when ((key and 7).toInt()) {
                    0 -> reader.varint()
                    2 -> {
                        val data = reader.bytes()
                        when (field) {
                            2 -> source = String(data, Charsets.UTF_8)
                            3 -> destination = String(data, Charsets.UTF_8)
                            4 -> namespace = String(data, Charsets.UTF_8)
                            6 -> payload = String(data, Charsets.UTF_8)
                        }
                    }
                    1 -> reader.skip(8)
                    5 -> reader.skip(4)
                    else -> throw IOException("bad protobuf wire type")
                }
            }
            return Message(source, destination, namespace, payload)
        }

        private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (true) {
                if (v and 0x7fL.inv() == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7f) or 0x80).toInt())
                v = v ushr 7
            }
        }

        private fun writeVarintField(out: ByteArrayOutputStream, field: Int, value: Long) {
            writeVarint(out, (field shl 3).toLong())
            writeVarint(out, value)
        }

        private fun writeStringField(out: ByteArrayOutputStream, field: Int, value: String) {
            val data = value.toByteArray(Charsets.UTF_8)
            writeVarint(out, ((field shl 3) or 2).toLong())
            writeVarint(out, data.size.toLong())
            out.write(data, 0, data.size)
        }

        private class Reader(private val data: ByteArray) {
            private var pos = 0
            val done get() = pos >= data.size

            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (pos >= data.size || shift > 63) throw IOException("bad varint")
                    val b = data[pos++].toInt() and 0xff
                    result = result or ((b and 0x7f).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }

            fun bytes(): ByteArray {
                val length = varint()
                if (length < 0 || length > data.size - pos) throw IOException("bad length")
                val out = data.copyOfRange(pos, pos + length.toInt())
                pos += length.toInt()
                return out
            }

            fun skip(n: Int) {
                if (n > data.size - pos) throw IOException("truncated")
                pos += n
            }
        }
    }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private class LanTrustManager : X509TrustManager {
        // Only used for sockets [open] has already limited to private/link-local addresses.
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
