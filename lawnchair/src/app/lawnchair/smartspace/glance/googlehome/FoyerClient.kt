package app.lawnchair.smartspace.glance.googlehome

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Fold Launcher: one unary gRPC call, StructuresService/GetHomeGraph on googlehomefoyer-pa,
 * done by hand over OkHttp's HTTP/2 instead of pulling in grpc-java.
 */
class FoyerClient(baseClient: OkHttpClient) {

    class GrpcException(val status: Int, message: String) : IOException(message) {
        val isUnauthenticated get() = status == GRPC_UNAUTHENTICATED
    }

    private val client = baseClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    /** The raw `HomeGraph` message. Throws [GrpcException] or [IOException]. */
    fun getHomeGraph(accessToken: String): ByteArray {
        // GetHomeGraphRequest(string1 = "", num2 = "") is the empty message in proto3.
        val request = Request.Builder()
            .url(GET_HOME_GRAPH_URL)
            .header("content-type", "application/grpc")
            .header("te", "trailers")
            .header("grpc-accept-encoding", "identity")
            .header("user-agent", "grpc-java-okhttp/1.68.0")
            .header("authorization", "Bearer $accessToken")
            .post(frame(ByteArray(0)).toRequestBody(GRPC_MEDIA_TYPE))
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code != 200) {
                throw GrpcException(httpToGrpc(response.code), "HTTP ${response.code}")
            }
            // A trailers-only reply puts grpc-status in the headers.
            response.header("grpc-status")?.toIntOrNull()?.let { status ->
                if (status != 0) throw GrpcException(status, "gRPC status $status")
            }
            val body = response.body.bytes()
            val status = runCatching { response.trailers()["grpc-status"]?.toIntOrNull() }.getOrNull()
            if (status != null && status != 0) throw GrpcException(status, "gRPC status $status")
            return unframe(body)
        }
    }

    companion object {
        private const val GET_HOME_GRAPH_URL =
            "https://googlehomefoyer-pa.googleapis.com/google.internal.home.foyer.v1.StructuresService/GetHomeGraph"
        private val GRPC_MEDIA_TYPE = "application/grpc".toMediaType()
        const val GRPC_UNAUTHENTICATED = 16
        private const val GRPC_UNKNOWN = 2

        fun frame(message: ByteArray): ByteArray {
            val n = message.size
            return byteArrayOf(
                0,
                (n ushr 24).toByte(),
                (n ushr 16).toByte(),
                (n ushr 8).toByte(),
                n.toByte(),
            ) + message
        }

        /** Joins every length-prefixed message (a unary reply has one). Compressed frames aren't asked for. */
        fun unframe(body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            var pos = 0
            while (pos + 5 <= body.size) {
                if (body[pos].toInt() != 0) throw IOException("compressed gRPC frame")
                val len = ((body[pos + 1].toInt() and 0xff) shl 24) or
                    ((body[pos + 2].toInt() and 0xff) shl 16) or
                    ((body[pos + 3].toInt() and 0xff) shl 8) or
                    (body[pos + 4].toInt() and 0xff)
                pos += 5
                if (len < 0 || pos + len > body.size) throw IOException("truncated gRPC frame")
                out.write(body, pos, len)
                pos += len
            }
            return out.toByteArray()
        }

        private fun httpToGrpc(code: Int) = when (code) {
            401 -> GRPC_UNAUTHENTICATED
            403 -> 7
            404 -> 12
            429, 502, 503, 504 -> 14
            else -> GRPC_UNKNOWN
        }
    }
}
