package io.github.oescal.sonydevicecenter.wear
import com.google.android.gms.wearable.*
import io.github.oescal.sony.wear.*
class WatchDataListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        val repository=(application as WearApplication).repository
        events.forEach { if(it.type==DataEvent.TYPE_CHANGED && it.dataItem.uri.path==WearPaths.SNAPSHOT)
            it.dataItem.data?.let { data -> runCatching { repository.accept(WearCodec.snapshot(data)) } }
        }
    }
}
