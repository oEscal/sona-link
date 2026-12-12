package io.github.oescal.sony.protocol

/** Monotonic, payload-free phase timings. Implementations must not attach device identifiers or wire data. */
enum class ControlStage { BLUETOOTH_CONNECT, HANDSHAKE, FEATURE_GET, SET_ACK, READBACK, CONTROLLER_RESULT, WATCH_RPC }

fun interface ControlTiming {
    fun record(stage: ControlStage, elapsedNanos: Long)

    companion object {
        val None = ControlTiming { _, _ -> }
    }
}
