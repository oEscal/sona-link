package io.github.oescal.sonydevicecenter.wear

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.wearable.WearableListenerService
import io.github.oescal.sony.wear.*
import io.github.oescal.sonydevicecenter.SonyApplication
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Work belongs to the bound RPC task, never an untracked background/FGS launch. */
class PhoneWearListenerService : WearableListenerService() {
    private val inFlight=ConcurrentHashMap.newKeySet<RequestTask>()
    private val executor=ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,ArrayBlockingQueue(8),
        ThreadFactory { task -> Thread(task,"sony-wear-request").apply { isDaemon=true } },ThreadPoolExecutor.AbortPolicy())
    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? {
        if (path != WearPaths.REQUEST) return null
        val completion=TaskCompletionSource<ByteArray>()
        if(request.size>64*1024) {
            completion.setException(IllegalArgumentException("Request is too large"))
            return completion.task
        }
        val command=try { WearCodec.command(request).also { it.validate(System.currentTimeMillis()) } }
            catch(error:Exception) { completion.setException(error); return completion.task }
        val task=RequestTask(completion) {
            val bridge=(application as SonyApplication).wearBridge
            val result=runBlocking {
                try { withTimeout(40_000) { bridge.handle(command) } }
                catch(error:Exception) {
                    OperationResult(id=command.id,outcome=Outcome.UNKNOWN,snapshot=Snapshot(),
                        message="Request ended without confirmation. Refresh before trying again.")
                }
            }
            WearCodec.encode(result)
        }
        inFlight.add(task)
        try { executor.execute(task) }
        catch(_:RejectedExecutionException) {
            inFlight.remove(task)
            task.finish(WearCodec.encode((application as SonyApplication).wearBridge.busyResult(command)))
        }
        return completion.task
    }
    override fun onDestroy() {
        executor.shutdownNow()
        inFlight.toList().forEach { it.cancel() }
        super.onDestroy()
    }
    private inner class RequestTask(private val completion:TaskCompletionSource<ByteArray>,private val work:()->ByteArray):Runnable {
        private val done=AtomicBoolean(false)
        override fun run() {
            try { finish(work()) }
            catch(error:Exception) { fail(error) }
            finally { inFlight.remove(this) }
        }
        fun finish(bytes:ByteArray) { if(done.compareAndSet(false,true)) completion.setResult(bytes) }
        private fun fail(error:Exception) { if(done.compareAndSet(false,true)) completion.setException(error) }
        fun cancel() { fail(IllegalStateException("Request service stopped")); inFlight.remove(this) }
    }
}
