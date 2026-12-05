package com.solis.remote.data

import android.content.Context
import com.solis.remote.core.ChannelConfirmKey
import com.solis.remote.core.ChannelSettings
import com.solis.remote.core.CredentialStore
import com.solis.remote.core.DeviceRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Paired set-top boxes, kept encrypted by [CredentialStore]. */
class DeviceRepository(private val store: CredentialStore, private val scope: CoroutineScope) {
    private val _devices = MutableStateFlow<List<DeviceRecord>>(emptyList())
    val devices: StateFlow<List<DeviceRecord>> = _devices.asStateFlow()
    val loaded = CompletableDeferred<Unit>()
    private val mutex = Mutex()

    fun load() {
        scope.launch {
            _devices.value = withContext(Dispatchers.IO) { store.loadDevices() }
            loaded.complete(Unit)
        }
    }

    fun find(id: String?): DeviceRecord? = id?.let { i -> _devices.value.firstOrNull { it.id == i } }

    suspend fun upsert(device: DeviceRecord) = modify { list ->
        if (list.any { it.id == device.id }) list.map { if (it.id == device.id) device else it } else list + device
    }

    suspend fun update(id: String, transform: (DeviceRecord) -> DeviceRecord) = modify { list ->
        list.map { if (it.id == id) transform(it) else it }
    }

    suspend fun remove(id: String) = modify { list -> list.filterNot { it.id == id } }

    suspend fun clearAll() = modify { emptyList() }

    private suspend fun modify(transform: (List<DeviceRecord>) -> List<DeviceRecord>) {
        loaded.await()
        mutex.withLock {
            val updated = transform(_devices.value)
            if (updated == _devices.value) return
            _devices.value = updated
            withContext(Dispatchers.IO) { store.saveDevices(updated) }
        }
    }
}

data class Settings(
    val selectedDeviceId: String? = null,
    val haptics: Boolean = true,
    val keyRepeat: Boolean = true,
    val touchpadSensitivity: Float = 1f,
    val keepScreenOn: Boolean = false,
    val channelAutoSubmitMs: Long = 2_000,
    val channelConfirmKey: ChannelConfirmKey = ChannelConfirmKey.ENTER,
    val channelSendImmediately: Boolean = false,
) {
    fun channel() = ChannelSettings(channelAutoSubmitMs, channelConfirmKey, channelSendImmediately)
}

/** Non-sensitive preferences. */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun read() = Settings(
        selectedDeviceId = prefs.getString("selected", null),
        haptics = prefs.getBoolean("haptics", true),
        keyRepeat = prefs.getBoolean("keyRepeat", true),
        touchpadSensitivity = prefs.getFloat("touchSensitivity", 1f),
        keepScreenOn = prefs.getBoolean("keepScreenOn", false),
        channelAutoSubmitMs = prefs.getLong("chAutoMs", 2_000),
        channelConfirmKey = runCatching { ChannelConfirmKey.valueOf(prefs.getString("chConfirm", null)!!) }
            .getOrDefault(ChannelConfirmKey.ENTER),
        channelSendImmediately = prefs.getBoolean("chImmediate", false),
    )

    fun update(transform: (Settings) -> Settings) {
        _settings.update(transform)
        val s = _settings.value
        prefs.edit()
            .putString("selected", s.selectedDeviceId)
            .putBoolean("haptics", s.haptics)
            .putBoolean("keyRepeat", s.keyRepeat)
            .putFloat("touchSensitivity", s.touchpadSensitivity)
            .putBoolean("keepScreenOn", s.keepScreenOn)
            .putLong("chAutoMs", s.channelAutoSubmitMs)
            .putString("chConfirm", s.channelConfirmKey.name)
            .putBoolean("chImmediate", s.channelSendImmediately)
            .apply()
    }
}
