package io.github.oescal.sonydevicecenter.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.oescal.sony.protocol.*
import java.util.UUID
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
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
    /** Looking at a tile must never bring a disconnected audio device back online. */
    @SuppressLint("MissingPermission")
    override suspend fun linked(device: PairedHeadphone): Boolean {
        val bluetooth = adapter ?: return false
        val remote = bluetooth.getRemoteDevice(device.address)
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            return remote.isConnected(android.bluetooth.BluetoothDevice.TRANSPORT_BREDR)
        }
        // Older Android versions expose connected audio devices through a profile proxy.
        return kotlinx.coroutines.withTimeoutOrNull(1_000) {
            suspendCancellableCoroutine { continuation ->
                val listener = object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        val linked = runCatching { remote in proxy.connectedDevices }.getOrDefault(false)
                        runCatching { bluetooth.closeProfileProxy(profile, proxy) }
                        if (continuation.isActive) continuation.resume(linked)
                    }
                    override fun onServiceDisconnected(profile: Int) = Unit
                }
                if (!bluetooth.getProfileProxy(context, listener, BluetoothProfile.A2DP)) continuation.resume(false)
            }
        } ?: false
    }
    @SuppressLint("MissingPermission")
    override suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport> {
        check(access() == Access.READY) { access().explanation }
        val profile = Profile.select(device.name, device.services)
        val bluetoothAdapter = adapter!!
        val socket = bluetoothAdapter.getRemoteDevice(device.address).createRfcommSocketToServiceRecord(UUID.fromString(profile.generation.service))
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { socket.close() } }
            try {
                BluetoothExecutors.connections.execute {
                    try {
                    // Discovery throttles Classic Bluetooth connections. Scan is optional;
                    // paired-device control remains available if the user denied it.
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                        bluetoothAdapter.cancelDiscovery()
                    }
                    socket.connect()
                    val transport = BluetoothTransport(socket)
                    continuation.resume(profile to transport) { _, value, _ -> value.second.close() }
                    } catch (error: Exception) {
                        runCatching { socket.close() }
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            } catch (error: Exception) {
                runCatching { socket.close() }
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
    }
}

private class BluetoothTransport(private val socket: BluetoothSocket) : ByteTransport {
    private suspend fun <T> io(action: () -> T): T = suspendCancellableCoroutine { continuation ->
        // A coroutine timeout alone cannot interrupt native RFCOMM I/O. Closing the
        // socket on cancellation bounds both reads and writes, including a stalled ACK.
        continuation.invokeOnCancellation { close() }
        try {
            BluetoothExecutors.transport.execute {
                try {
                val result = action()
                if (continuation.isActive) continuation.resume(result)
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        } catch (error: Exception) {
            close()
            if (continuation.isActive) continuation.resumeWithException(error)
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
}

private object BluetoothExecutors {
    val connections = ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS,
        SynchronousQueue(), { task -> Thread(task, "sony-rfcomm-connect").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy())
    // At least two workers are needed: one blocking socket reader and one writer.
    // Blocking reads must never fill a core pool and leave a write queued behind
    // them. Direct handoff grows to one worker per blocking native operation.
    val transport = ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS,
        SynchronousQueue(), { task -> Thread(task, "sony-bluetooth-io").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy())
}
