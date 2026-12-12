package io.github.oescal.sonydevicecenter.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import io.github.oescal.sony.protocol.*
import kotlinx.coroutines.flow.first

private val Context.settings by preferencesDataStore("headphones")
class PreferencesStore(context: Context) : SettingsStore {
    private val data = context.settings
    private val address = stringPreferencesKey("selected_address")
    private val name = stringPreferencesKey("selected_name")
    private fun key(field: String, device: String) = stringPreferencesKey("${field}_$device")
    override suspend fun load(): SavedSettings {
        val values = data.data.first()
        val selected = values[address]?.let { PairedHeadphone(it, values[name] ?: "Sony headphones") }
        return SavedSettings(selected, selected?.let { values[key("ambient", it.address)]?.toIntOrNull() }?.coerceIn(1, 20) ?: 10,
            selected?.let { values[key("noise", it.address)] }, selected?.let { values[key("listening", it.address)] },
            selected?.let { values[key("paused", it.address)] } == "true")
    }
    override suspend fun pauseReconnect(device: PairedHeadphone, paused: Boolean) {
        data.edit { it[key("paused", device.address)] = paused.toString() }
    }
    override suspend fun select(device: PairedHeadphone) {
        data.edit { it[address] = device.address; it[name] = device.name }
    }
    override suspend fun saveState(device: PairedHeadphone, state: HeadphoneState) {
        data.edit { values ->
            state.noise?.takeIf { Feature.NOISE !in state.unavailable }?.let {
                values[key("ambient", device.address)] = it.level.toString()
                values[key("noise", device.address)] = it.mode.label
            }
            state.listeningMode?.takeIf { state.listeningAvailable }?.let {
                values[key("listening", device.address)] = it.label
            }
        }
    }
}
