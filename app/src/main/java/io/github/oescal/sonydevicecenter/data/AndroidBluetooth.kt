package io.github.oescal.sonydevicecenter.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.oescal.sony.protocol.*
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class AndroidBluetooth(private val context: Context) : DeviceAccess {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    @SuppressLint("MissingPermission")
    override fun access(): Access = when {
        adapter == null -> Access.UNSUPPORTED
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED -> Access.PERMISSION
        adapter?.isEnabled != true -> Access.BLUETOOTH_OFF
        else -> Access.READY
    }
    @SuppressLint("MissingPermission")
    override suspend fun paired(): List<PairedHeadphone> = withContext(Dispatchers.IO) {
        check(access() == Access.READY) { access().explanation }
        adapter!!.bondedDevices.map {
            PairedHeadphone(it.address, it.name ?: "Paired headphones", it.uuids?.map { uuid -> uuid.uuid.toString() }?.toSet().orEmpty())
        }.sortedWith(compareByDescending<PairedHeadphone> { Profile.named(it.name) != null }.thenBy { it.name })
    }
    @SuppressLint("MissingPermission")
    override suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport> {
        check(access() == Access.READY) { access().explanation }
        val profile = Profile.select(device.name, device.services)
        val socket = adapter!!.getRemoteDevice(device.address).createRfcommSocketToServiceRecord(UUID.fromString(profile.generation.service))
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { socket.close() } }
            Thread({
                try {
                    socket.connect()
                    if (continuation.isActive) continuation.resume(profile to BluetoothTransport(socket))
                    else socket.close()
                } catch (error: Exception) {
                    runCatching { socket.close() }
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }, "sony-rfcomm-connect").apply { isDaemon = true; start() }
        }
    }
}

private class BluetoothTransport(private val socket: BluetoothSocket) : ByteTransport {
    private suspend fun <T> io(action: () -> T): T = suspendCancellableCoroutine { continuation ->
        // A coroutine timeout alone cannot interrupt native RFCOMM I/O. Closing the
        // socket on cancellation bounds both reads and writes, including a stalled ACK.
        continuation.invokeOnCancellation { close() }
        executor.execute {
            try {
                val result = action()
                if (continuation.isActive) continuation.resume(result)
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
    }
    override suspend fun read(): ByteArray = io {
        val buffer = ByteArray(4096)
        val count = socket.inputStream.read(buffer)
        if (count < 0) byteArrayOf() else buffer.copyOf(count)
    }
    override suspend fun write(bytes: ByteArray) = io {
        socket.outputStream.write(bytes)
        socket.outputStream.flush()
    }
    override fun close() { runCatching { socket.close() } }
    companion object {
        private val executor = Executors.newCachedThreadPool { task -> Thread(task, "sony-bluetooth-io").apply { isDaemon = true } }
    }
}
