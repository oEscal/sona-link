package io.github.oescal.sony.wear

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object WearPaths {
    const val REQUEST = "/sony/v1/request"
    const val SNAPSHOT = "/sony/v1/state"
    const val PHONE = "sony_phone_v1"
}
@Serializable enum class NoiseMode { ANC, AMBIENT, OFF }
@Serializable enum class ListeningMode { STANDARD, BACKGROUND, CINEMA }
@Serializable enum class Room { MY_ROOM, LIVING_ROOM, CAFE }
@Serializable data class Headphone(val address: String, val name: String)
@Serializable data class Host(val address: String, val name: String, val connected: Boolean, val playback: Boolean)
@Serializable data class Snapshot(
    val version: Int = 1, val target: Headphone? = null, val battery: Int? = null,
    val connected: Boolean = false, val noise: NoiseMode? = null, val ambient: Int? = null,
    val listening: ListeningMode? = null, val room: Room? = null,
    val modes: Set<ListeningMode> = emptySet(), val hosts: List<Host>? = null,
    val unavailable: Map<String, String> = emptyMap(), val pending: String? = null,
    val error: String? = null, val accessError: String? = null, val revision: Long = 0, val observedAt: Long = 0
)
@Serializable enum class Action { REFRESH, NOISE, AMBIENT_LEVEL, LISTENING, ROOM, HOST, PLAYBACK }
@Serializable data class Command(
    val version: Int = 1, val id: String, val target: String?, val createdAt: Long,
    val action: Action, val noise: NoiseMode? = null, val level: Int? = null,
    val listening: ListeningMode? = null, val room: Room? = null,
    val host: String? = null, val connected: Boolean? = null,
    val displayedNoise: NoiseMode? = null, val displayedListening: ListeningMode? = null
) {
    fun validate(now: Long) {
        require(version == 1) { "Unsupported command version" }
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}"))) { "Invalid request ID" }
        require(createdAt in (now - 60_000)..(now + 5_000)) { "Expired request; refresh and try again" }
        require(action == Action.REFRESH || !target.isNullOrBlank()) { "Missing headphones" }
        require(target == null || target.length <= 80)
        when (action) {
            Action.NOISE -> require(noise != null)
            Action.AMBIENT_LEVEL -> require(level in 1..20)
            Action.LISTENING -> require(listening != null)
            Action.ROOM -> require(room != null)
            Action.HOST -> require(validAddress(host) && connected != null)
            Action.PLAYBACK -> require(validAddress(host))
            Action.REFRESH -> Unit
        }
    }
}
fun validAddress(value: String?) = value?.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")) == true
@Serializable enum class Outcome { CONFIRMED, BUSY, CONFLICT, REJECTED, UNKNOWN }
@Serializable data class OperationResult(val version: Int = 1, val id: String, val outcome: Outcome,
    val snapshot: Snapshot, val message: String? = null)
object WearCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun input(bytes: ByteArray): String { require(bytes.size <= 64 * 1024); return bytes.decodeToString(throwOnInvalidSequence = true) }
    fun encode(value: Command) = json.encodeToString(value).encodeToByteArray()
    fun encode(value: Snapshot) = json.encodeToString(value).encodeToByteArray()
    fun encode(value: OperationResult) = json.encodeToString(value).encodeToByteArray()
    fun command(bytes: ByteArray) = json.decodeFromString<Command>(input(bytes)).also { require(it.version == 1) }
    fun snapshot(bytes: ByteArray) = json.decodeFromString<Snapshot>(input(bytes)).also {
        require(it.version == 1 && it.revision >= 0 && it.observedAt >= 0)
        require(it.ambient == null || it.ambient in 1..20)
        require(it.battery == null || it.battery in 0..100)
        require((it.hosts?.size ?: 0) <= 64)
    }
    fun result(bytes: ByteArray) = json.decodeFromString<OperationResult>(input(bytes)).also {
        require(it.version == 1)
        snapshot(encode(it.snapshot))
    }
}
fun noiseToggle(shown: NoiseMode, button: NoiseMode) = if (shown == button) NoiseMode.OFF else button
fun listeningToggle(shown: ListeningMode, button: ListeningMode) = if (shown == button) ListeningMode.STANDARD else button
