package app.lawnchair.smartspace.glance.googlehome

/**
 * Fold Launcher: just enough protobuf to read the speakers out of a GetHomeGraph reply,
 * without protobuf codegen. Field numbers from ghome-foyer-api's api.proto (`HomeGraph`):
 *
 * ```
 * HomeGraph { repeated Home homes = 2; repeated Device unassigned_devices = 3; }
 * Home      { repeated Device devices = 7; }
 * Device    { DeviceId id = 1; string display_name = 4; Hardware hardware = 17; string local_auth_token = 28; }
 * DeviceId  { string device_id = 1; AgentInfo agent_info = 2; }
 * AgentInfo { string unique_id = 2; }
 * ```
 * Only Cast devices carry a 108-character local auth token; everything else is skipped.
 */
object HomeGraphParser {
    const val LOCAL_AUTH_TOKEN_LENGTH = 108

    fun parse(bytes: ByteArray): List<HomeGraphDevice> {
        val devices = mutableListOf<HomeGraphDevice>()
        ProtoReader(bytes).forEachField { field, wire, reader ->
            when {
                field == 2 && wire == ProtoReader.LEN -> {
                    ProtoReader(reader.bytes()).forEachField { homeField, homeWire, homeReader ->
                        if (homeField == 7 && homeWire == ProtoReader.LEN) {
                            parseDevice(homeReader.bytes())?.let(devices::add)
                        } else {
                            homeReader.skip(homeWire)
                        }
                    }
                }
                field == 3 && wire == ProtoReader.LEN -> parseDevice(reader.bytes())?.let(devices::add)
                else -> reader.skip(wire)
            }
        }
        return devices.distinctBy { it.uniqueId }
    }

    private fun parseDevice(bytes: ByteArray): HomeGraphDevice? {
        var name: String? = null
        var token: String? = null
        var uniqueId: String? = null
        runCatching {
            ProtoReader(bytes).forEachField { field, wire, reader ->
                when {
                    field == 1 && wire == ProtoReader.LEN -> uniqueId = parseUniqueId(reader.bytes())
                    field == 4 && wire == ProtoReader.LEN -> name = reader.string()
                    field == 28 && wire == ProtoReader.LEN -> token = reader.string()
                    else -> reader.skip(wire)
                }
            }
        }.getOrElse { return null }
        val id = uniqueId?.takeIf { it.isNotEmpty() } ?: return null
        val t = token?.takeIf { it.length == LOCAL_AUTH_TOKEN_LENGTH } ?: return null
        val n = name?.takeIf { it.isNotBlank() } ?: return null
        return HomeGraphDevice(name = n, localAuthToken = t, uniqueId = id)
    }

    private fun parseUniqueId(bytes: ByteArray): String? {
        var uniqueId: String? = null
        ProtoReader(bytes).forEachField { field, wire, reader ->
            if (field == 2 && wire == ProtoReader.LEN) {
                ProtoReader(reader.bytes()).forEachField { agentField, agentWire, agentReader ->
                    if (agentField == 2 && agentWire == ProtoReader.LEN) {
                        uniqueId = agentReader.string()
                    } else {
                        agentReader.skip(agentWire)
                    }
                }
            } else {
                reader.skip(wire)
            }
        }
        return uniqueId
    }
}

/** A minimal protobuf wire-format reader. */
class ProtoReader(private val buf: ByteArray) {
    private var pos = 0

    fun forEachField(block: (field: Int, wire: Int, reader: ProtoReader) -> Unit) {
        while (pos < buf.size) {
            val tag = varint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7).toInt()
            if (field == 0) throw IllegalStateException("bad tag")
            block(field, wire, this)
        }
    }

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (shift < 64) {
            check(pos < buf.size) { "truncated varint" }
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw IllegalStateException("varint too long")
    }

    fun bytes(): ByteArray {
        val len = varint()
        check(len >= 0 && len <= buf.size - pos) { "truncated field" }
        val out = buf.copyOfRange(pos, pos + len.toInt())
        pos += len.toInt()
        return out
    }

    fun string(): String = String(bytes(), Charsets.UTF_8)

    fun skip(wire: Int) {
        when (wire) {
            VARINT -> varint()
            I64 -> advance(8)
            LEN -> {
                val len = varint()
                check(len >= 0 && len <= buf.size - pos) { "truncated field" }
                pos += len.toInt()
            }
            I32 -> advance(4)
            else -> throw IllegalStateException("unsupported wire type $wire")
        }
    }

    private fun advance(n: Int) {
        check(pos + n <= buf.size) { "truncated field" }
        pos += n
    }

    companion object {
        const val VARINT = 0
        const val I64 = 1
        const val LEN = 2
        const val I32 = 5
    }
}
