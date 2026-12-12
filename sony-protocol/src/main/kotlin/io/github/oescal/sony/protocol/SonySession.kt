package io.github.oescal.sony.protocol

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class OptionalReads : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<OptionalReads>
}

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
    private val terminal = AtomicBoolean(false)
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
                        writeFrame(Frame(Framing.ACK, 1 - frame.sequence, byteArrayOf()), deadline())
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
    private fun deadline() = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
    private fun remainingMillis(deadlineNanos: Long) =
        TimeUnit.NANOSECONDS.toMillis((deadlineNanos - System.nanoTime()).coerceAtLeast(0)).coerceAtLeast(1)

    private suspend fun writeFrame(frame: Frame, deadlineNanos: Long) {
        check(!terminal.get()) { "Control connection closed" }
        try {
            withTimeout(remainingMillis(deadlineNanos)) {
                writes.withLock {
                    check(!terminal.get()) { "Control connection closed" }
                    transport.write(Framing.encode(frame))
                }
            }
        } catch (error: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            val failure = IOException("Bluetooth write timed out", error)
            fail(failure)
            throw failure
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            fail(error)
            throw error
        }
    }

    suspend fun request(payload: ByteArray, opcode: Int, subtype: Int, dataType: Int = Framing.DATA,
                        replyTimeoutMs: Long = timeoutMs, matches: (ByteArray) -> Boolean = { true }): ByteArray = commands.withLock {
        check(!terminal.get()) { "Control connection closed" }
        failure.value?.let { throw IOException("Control connection closed", it) }
        val pending = Pending(dataType, opcode, subtype, matches, CompletableDeferred())
        response = pending // Must be installed before a synchronous fake or fast device can reply.
        try {
            val deadlineNanos = deadline()
            val frame = Frame(dataType, sequence, payload)
            if (currentCoroutineContext()[OptionalReads] != null) {
                // Cancelling native I/O closes the RFCOMM socket. Finish just this
                // bounded GET write before yielding the command slot to the user.
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) { writeFrame(frame, deadlineNanos) }
                currentCoroutineContext().ensureActive()
            } else writeFrame(frame, deadlineNanos)
            // Bound just the response wait. Cancelling native writes closes the socket.
            withTimeout(minOf(replyTimeoutMs, remainingMillis(deadlineNanos))) { pending.result.await() }
        } finally { response = null; pending.result.cancel() }
    }

    /** A SET is sent once. A missing ACK is not permission to replay a mutation. */
    suspend fun send(payload: ByteArray, dataType: Int = Framing.DATA, ackTimeoutMs: Long = timeoutMs) = commands.withLock {
        check(!terminal.get()) { "Control connection closed" }
        failure.value?.let { throw IOException("Control connection closed", it) }
        val sentSequence = sequence
        val received = CompletableDeferred<Unit>()
        ack = (1 - sentSequence) to received
        try {
            val deadlineNanos = deadline()
            writeFrame(Frame(dataType, sentSequence, payload), deadlineNanos)
            withTimeout(minOf(ackTimeoutMs, remainingMillis(deadlineNanos))) { received.await() }
        } finally { ack = null; received.cancel() }
    }

    private fun fail(error: Throwable) {
        if (!terminal.compareAndSet(false, true)) return
        _failure.value = error
        response?.result?.completeExceptionally(IOException("Control connection failed", error))
        ack?.second?.completeExceptionally(IOException("Control connection failed", error))
        transport.close()
        reader.cancel()
    }

    fun close() {
        if (!terminal.compareAndSet(false, true)) return
        response?.result?.completeExceptionally(IOException("Control connection closed"))
        ack?.second?.completeExceptionally(IOException("Control connection closed"))
        transport.close() // Unblocks BluetoothSocket.read before cancelling its coroutine.
        reader.cancel()
    }
}
