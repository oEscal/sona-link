package io.github.oescal.sonydevicecenter.wear

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.wearable.WearableListenerService
import io.github.oescal.sony.wear.*
import io.github.oescal.sonydevicecenter.SonyApplication
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors

/** Work belongs to the bound RPC task, never an untracked background/FGS launch. */
class PhoneWearListenerService : WearableListenerService() {
    private val executor=Executors.newCachedThreadPool()
    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? {
        if (path != WearPaths.REQUEST) return null
        val completion=TaskCompletionSource<ByteArray>()
        executor.execute {
            try {
                val command=WearCodec.command(request)
                val bytes=runBlocking {
                    try { withTimeout(40_000) {
                        WearCodec.encode((application as SonyApplication).wearBridge.handle(command))
                    } } catch (e: Exception) {
                        WearCodec.encode(OperationResult(id=command.id,outcome=Outcome.UNKNOWN,snapshot=Snapshot(),
                            message="Request ended without confirmation. Refresh before trying again."))
                    }
                }
                completion.setResult(bytes)
            } catch(e:Exception) { completion.setException(e) }
        }
        return completion.task
    }
    override fun onDestroy() { executor.shutdown(); super.onDestroy() }
}
