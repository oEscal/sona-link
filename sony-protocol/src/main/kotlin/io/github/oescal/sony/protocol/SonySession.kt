package io.github.oescal.sony.protocol

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface ByteTransport {
    suspend fun read(): ByteArray
    suspend fun write(bytes: ByteArray)
    fun close()
}

class SonySession(private val transport: ByteTransport, scope: CoroutineScope,
                  private val timeoutMs: Long = 2000) {
    private val commands = Mutex()
    private val writes = Mutex()
    @Volatile private var sequence = 0
    @Volatile private var closed = false
    @Volatile private var response: Pending? = null
    @Volatile private var ack: Pair<Int, CompletableDeferred<Unit>>? = null
    private val _failure = MutableStateFlow<Throwable?>(null)
    val failure = _failure.asStateFlow()
    var onPayload: (ByteArray) -> Unit = {}
    var onFrame: (Frame) -> Unit = {}
    private data class Pending(val type: Int, val opcode: Int, val subtype: Int,
                               val matches: (ByteArray) -> Boolean, val result: CompletableDeferred<ByteArray>)
    private val reader = scope.launch {
        val decoder = FrameDecoder()
        try {
            while (isActive) {
                val chunk = transport.read()
                if (chunk.isEmpty()) throw IOException("Headphones disconnected")
                for (frame in decoder.feed(chunk)) {
                    sequence = frame.sequence
                    if (frame.type == Framing.ACK) {
                        ack?.takeIf { it.first == frame.sequence }?.second?.complete(Unit)
                    } else if (frame.type == Framing.DATA || frame.type == 14) {
                        // ACK first, even for notifications or unknown commands.
                        writeFrame(Frame(Framing.ACK, 1 - frame.sequence, byteArrayOf()))
                        val payload = frame.payload
                        if (frame.type == Framing.DATA) runCatching { onPayload(payload) }
                        runCatching { onFrame(frame) }
                        response?.takeIf {
                            frame.type == it.type && payload.size >= 2 && payload[0].u() == it.opcode &&
                                payload[1].u() == it.subtype && runCatching { it.matches(payload) }.getOrDefault(false)
                        }?.result?.complete(payload)
                    }
                }
            }
        } catch (error: Throwable) {
            if (error !is CancellationException) _failure.value = error
            response?.result?.completeExceptionally(IOException("Control connection closed", error))
            ack?.second?.completeExceptionally(IOException("Control connection closed", error))
        } finally { transport.close() }
    }
    private suspend fun writeFrame(frame: Frame) = writes.withLock { transport.write(Framing.encode(frame)) }

    suspend fun request(payload: ByteArray, opcode: Int, subtype: Int, dataType: Int = Framing.DATA,
                        matches: (ByteArray) -> Boolean = { true }): ByteArray = commands.withLock {
        check(!closed) { "Control connection closed" }
        failure.value?.let { throw IOException("Control connection closed", it) }
        val pending = Pending(dataType, opcode, subtype, matches, CompletableDeferred())
        response = pending // Must be installed before a synchronous fake or fast device can reply.
        try {
            withTimeout(timeoutMs) {
                writeFrame(Frame(dataType, sequence, payload))
                pending.result.await()
            }
        } finally { response = null; pending.result.cancel() }
    }

    /** A SET is sent once. A missing ACK is not permission to replay a mutation. */
    suspend fun send(payload: ByteArray) = commands.withLock {
        check(!closed) { "Control connection closed" }
        failure.value?.let { throw IOException("Control connection closed", it) }
        val sentSequence = sequence
        val received = CompletableDeferred<Unit>()
        ack = (1 - sentSequence) to received
        try {
            withTimeout(timeoutMs) {
                writeFrame(Frame(Framing.DATA, sentSequence, payload))
                received.await()
            }
        } finally { ack = null; received.cancel() }
    }

    fun close() {
        closed = true
        response?.result?.completeExceptionally(IOException("Control connection closed"))
        ack?.second?.completeExceptionally(IOException("Control connection closed"))
        transport.close() // Unblocks BluetoothSocket.read before cancelling its coroutine.
        reader.cancel()
    }
}
