package com.solis.remote.core

/** Long-press semantics of RemoteKeyInject.direction. */
enum class KeyDirection(val wire: Int) { START_LONG(1), END_LONG(2), SHORT(3) }

/** Feature bits negotiated in RemoteConfigure.code1 / RemoteSetActive.active. */
object Features {
    const val PING = 1 shl 0
    const val KEY = 1 shl 1
    const val IME = 1 shl 2
    const val VOICE = 1 shl 3
    const val POWER = 1 shl 5
    const val VOLUME = 1 shl 6
    const val APP_LINK = 1 shl 9

    const val REQUESTED = PING or KEY or IME or VOICE or POWER or VOLUME or APP_LINK

    fun describe(bits: Int): List<String> = buildList {
        if (bits and PING != 0) add("ping")
        if (bits and KEY != 0) add("keys")
        if (bits and IME != 0) add("text input")
        if (bits and VOICE != 0) add("voice")
        if (bits and POWER != 0) add("power state")
        if (bits and VOLUME != 0) add("volume state")
        if (bits and APP_LINK != 0) add("app links")
    }
}

data class VolumeInfo(val level: Int, val max: Int, val muted: Boolean)

/** Messages the TV sends on the command channel (remotemessage.proto, RemoteMessage). */
sealed interface Inbound {
    data class Configure(val features: Int, val model: String, val vendor: String, val appVersion: String) : Inbound
    data class SetActive(val active: Int) : Inbound
    data class PingRequest(val value: Int) : Inbound
    data class ImeKeyInject(
        val appPackage: String,
        val imeCounter: Int,
        val fieldCounter: Int,
        val text: String?,
        val label: String?,
    ) : Inbound
    data class ImeShowRequest(val fieldCounter: Int?, val text: String?, val label: String?) : Inbound
    data class ImeBatchEdit(val imeCounter: Int, val fieldCounter: Int, val text: String?) : Inbound
    data class VoiceBegin(val sessionId: Int, val packageName: String) : Inbound
    data class Start(val started: Boolean) : Inbound
    data class SetVolume(val info: VolumeInfo) : Inbound
    data class Error(val fieldNumbers: Set<Int>) : Inbound
    data class Unknown(val fieldNumbers: Set<Int>) : Inbound
}

object RemoteMessages {
    const val F_CONFIGURE = 1
    const val F_SET_ACTIVE = 2
    const val F_ERROR = 3
    const val F_PING_REQUEST = 8
    const val F_PING_RESPONSE = 9
    const val F_KEY_INJECT = 10
    const val F_IME_KEY_INJECT = 20
    const val F_IME_BATCH_EDIT = 21
    const val F_IME_SHOW_REQUEST = 22
    const val F_VOICE_BEGIN = 30
    const val F_VOICE_PAYLOAD = 31
    const val F_VOICE_END = 32
    const val F_START = 40
    const val F_SET_VOLUME_LEVEL = 50
    const val F_APP_LINK_LAUNCH = 90

    // ---- Client → TV ----

    fun configure(features: Int, model: String, vendor: String, appVersion: String): ByteArray =
        ProtoWriter().message(F_CONFIGURE) {
            int32IfNonZero(1, features)
            message(2) {
                stringIfNotEmpty(1, model)
                stringIfNotEmpty(2, vendor)
                int32(3, 1)
                string(4, "1")
                string(5, "atvremote")
                string(6, appVersion)
            }
        }.toByteArray()

    fun setActive(features: Int): ByteArray =
        ProtoWriter().message(F_SET_ACTIVE) { int32IfNonZero(1, features) }.toByteArray()

    fun pingResponse(value: Int): ByteArray =
        ProtoWriter().message(F_PING_RESPONSE) { int32IfNonZero(1, value) }.toByteArray()

    fun keyInject(keyCode: Int, direction: KeyDirection): ByteArray =
        ProtoWriter().message(F_KEY_INJECT) {
            int32IfNonZero(1, keyCode)
            int32(2, direction.wire)
        }.toByteArray()

    /** Inserts [text] at the cursor of the focused TV text field. */
    fun imeBatchEdit(imeCounter: Int, fieldCounter: Int, text: String): ByteArray {
        require(text.isNotEmpty()) { "Text cannot be empty" }
        return ProtoWriter().message(F_IME_BATCH_EDIT) {
            int32IfNonZero(1, imeCounter)
            int32IfNonZero(2, fieldCounter)
            message(3) {
                int32(1, 1) // insert
                message(2) {
                    int32IfNonZero(1, text.length)
                    int32IfNonZero(2, text.length)
                    string(3, text)
                }
            }
        }.toByteArray()
    }

    fun appLinkLaunch(link: String): ByteArray =
        ProtoWriter().message(F_APP_LINK_LAUNCH) { string(1, link) }.toByteArray()

    fun voiceBegin(sessionId: Int): ByteArray =
        ProtoWriter().message(F_VOICE_BEGIN) { int32IfNonZero(1, sessionId) }.toByteArray()

    fun voicePayload(sessionId: Int, samples: ByteArray): ByteArray =
        ProtoWriter().message(F_VOICE_PAYLOAD) {
            int32IfNonZero(1, sessionId)
            bytes(2, samples)
        }.toByteArray()

    fun voiceEnd(sessionId: Int): ByteArray =
        ProtoWriter().message(F_VOICE_END) { int32IfNonZero(1, sessionId) }.toByteArray()

    // ---- TV → client ----

    fun parse(data: ByteArray): Inbound {
        val m = ProtoMessage.parse(data)
        m.message(F_CONFIGURE)?.let { c ->
            val info = c.message(2)
            return Inbound.Configure(
                features = c.int(1),
                model = info?.string(1).orEmpty(),
                vendor = info?.string(2).orEmpty(),
                appVersion = info?.string(6).orEmpty(),
            )
        }
        m.message(F_SET_ACTIVE)?.let { return Inbound.SetActive(it.int(1)) }
        m.message(F_PING_REQUEST)?.let { return Inbound.PingRequest(it.int(1)) }
        m.message(F_IME_KEY_INJECT)?.let { k ->
            val app = k.message(1)
            val field = k.message(2)
            return Inbound.ImeKeyInject(
                appPackage = app?.string(12).orEmpty(),
                imeCounter = app?.int(1) ?: 0,
                fieldCounter = field?.int(1) ?: 0,
                text = field?.takeIf { it.has(2) }?.string(2),
                label = field?.takeIf { it.has(6) }?.string(6),
            )
        }
        m.message(F_IME_SHOW_REQUEST)?.let { s ->
            val field = s.message(2)
            return Inbound.ImeShowRequest(
                fieldCounter = field?.int(1),
                text = field?.takeIf { it.has(2) }?.string(2),
                label = field?.takeIf { it.has(6) }?.string(6),
            )
        }
        m.message(F_IME_BATCH_EDIT)?.let { b ->
            val edit = b.messages(3).lastOrNull()?.message(2)
            return Inbound.ImeBatchEdit(b.int(1), b.int(2), edit?.takeIf { it.has(3) }?.string(3))
        }
        m.message(F_VOICE_BEGIN)?.let { return Inbound.VoiceBegin(it.int(1), it.string(2)) }
        m.message(F_START)?.let { return Inbound.Start(it.bool(1)) }
        m.message(F_SET_VOLUME_LEVEL)?.let { v ->
            return Inbound.SetVolume(VolumeInfo(level = v.int(7), max = v.int(6), muted = v.bool(8)))
        }
        m.message(F_ERROR)?.let { return Inbound.Error(it.fieldNumbers()) }
        return Inbound.Unknown(m.fieldNumbers())
    }
}
