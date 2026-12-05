package com.solis.remote.core

/**
 * Messages of the "Polo" pairing protocol (polo.proto, OuterMessage) used on port 6467.
 *
 * OuterMessage fields: protocol_version=1, status=2, pairing_request=10, pairing_request_ack=11,
 * options=20, configuration=30, configuration_ack=31, secret=40, secret_ack=41.
 */
object Polo {
    const val PROTOCOL_VERSION = 2

    const val STATUS_OK = 200
    const val STATUS_ERROR = 400
    const val STATUS_BAD_CONFIGURATION = 401
    const val STATUS_BAD_SECRET = 402

    const val ENCODING_HEXADECIMAL = 3
    const val ROLE_INPUT = 1
    const val CODE_LENGTH = 6

    const val F_PROTOCOL_VERSION = 1
    const val F_STATUS = 2
    const val F_PAIRING_REQUEST = 10
    const val F_PAIRING_REQUEST_ACK = 11
    const val F_OPTIONS = 20
    const val F_CONFIGURATION = 30
    const val F_CONFIGURATION_ACK = 31
    const val F_SECRET = 40
    const val F_SECRET_ACK = 41

    enum class Kind {
        PAIRING_REQUEST, PAIRING_REQUEST_ACK, OPTIONS, CONFIGURATION, CONFIGURATION_ACK,
        SECRET, SECRET_ACK, NONE
    }

    class Message(
        val status: Int,
        val kind: Kind,
        /** Server name from PairingRequestAck, client name from PairingRequest. */
        val name: String? = null,
        val serviceName: String? = null,
        /** Secret bytes from Secret / SecretAck. */
        val secret: ByteArray? = null,
    )

    // ---- Client → TV ----

    fun pairingRequest(clientName: String, serviceName: String = "atvremote"): ByteArray =
        outer(STATUS_OK) {
            message(F_PAIRING_REQUEST) {
                string(1, serviceName)
                string(2, clientName)
            }
        }

    fun options(): ByteArray = outer(STATUS_OK) {
        message(F_OPTIONS) {
            message(1) { // input_encodings
                varint(1, ENCODING_HEXADECIMAL.toLong())
                varint(2, CODE_LENGTH.toLong())
            }
            varint(3, ROLE_INPUT.toLong()) // preferred_role
        }
    }

    fun configuration(): ByteArray = outer(STATUS_OK) {
        message(F_CONFIGURATION) {
            message(1) {
                varint(1, ENCODING_HEXADECIMAL.toLong())
                varint(2, CODE_LENGTH.toLong())
            }
            varint(2, ROLE_INPUT.toLong()) // client_role
        }
    }

    fun secret(secret: ByteArray): ByteArray = outer(STATUS_OK) {
        message(F_SECRET) { bytes(1, secret) }
    }

    // ---- TV → client (used by the test double of a TV) ----

    fun pairingRequestAck(serverName: String): ByteArray =
        outer(STATUS_OK) { message(F_PAIRING_REQUEST_ACK) { string(1, serverName) } }

    fun serverOptions(): ByteArray = outer(STATUS_OK) {
        message(F_OPTIONS) {
            message(1) {
                varint(1, ENCODING_HEXADECIMAL.toLong())
                varint(2, CODE_LENGTH.toLong())
            }
            varint(3, ROLE_INPUT.toLong())
        }
    }

    fun configurationAck(): ByteArray = outer(STATUS_OK) { message(F_CONFIGURATION_ACK) {} }

    fun secretAck(secret: ByteArray): ByteArray =
        outer(STATUS_OK) { message(F_SECRET_ACK) { bytes(1, secret) } }

    fun error(status: Int): ByteArray = outer(status) {}

    // ---- Parsing ----

    fun parse(data: ByteArray): Message {
        val m = ProtoMessage.parse(data)
        val status = m.int(F_STATUS)
        return when {
            m.has(F_PAIRING_REQUEST) -> {
                val r = m.message(F_PAIRING_REQUEST)!!
                Message(status, Kind.PAIRING_REQUEST, name = r.string(2), serviceName = r.string(1))
            }
            m.has(F_PAIRING_REQUEST_ACK) ->
                Message(status, Kind.PAIRING_REQUEST_ACK, name = m.message(F_PAIRING_REQUEST_ACK)!!.string(1))
            m.has(F_OPTIONS) -> Message(status, Kind.OPTIONS)
            m.has(F_CONFIGURATION) -> Message(status, Kind.CONFIGURATION)
            m.has(F_CONFIGURATION_ACK) -> Message(status, Kind.CONFIGURATION_ACK)
            m.has(F_SECRET) -> Message(status, Kind.SECRET, secret = m.message(F_SECRET)!!.bytes(1))
            m.has(F_SECRET_ACK) -> Message(status, Kind.SECRET_ACK, secret = m.message(F_SECRET_ACK)!!.bytes(1))
            else -> Message(status, Kind.NONE)
        }
    }

    private fun outer(status: Int, block: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter()
            .varint(F_PROTOCOL_VERSION, PROTOCOL_VERSION.toLong())
            .varint(F_STATUS, status.toLong())
            .apply(block)
            .toByteArray()
}
