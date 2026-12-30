package app.zappwerk.remote

import android.util.AtomicFile
import app.zappwerk.core.ClientIdentity
import app.zappwerk.core.Secrets
import app.zappwerk.core.TvDevice
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class Settings(
    val haptics: Boolean = true,
    val volumeKeys: Boolean = true,
    val keepScreenOn: Boolean = false,
    val touchpad: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val autoUpdate: Boolean = true,
    /** The user answered the one-time question about automatic updates. */
    val updateAsked: Boolean = false,
)

@Serializable
data class Saved(
    val devices: List<TvDevice> = emptyList(),
    val lastDevice: String? = null,
    val settings: Settings = Settings(),
    val secrets: Map<String, Map<String, String>> = emptyMap(),
    val identity: String? = null,
)

/** Everything the app remembers, in one private file. */
class Store(file: File) {
    private val atomic = AtomicFile(file)
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(load())
    val saved: StateFlow<Saved> = state

    private fun load(): Saved =
        runCatching { json.decodeFromString<Saved>(atomic.readFully().decodeToString()) }.getOrDefault(Saved())

    @Synchronized
    fun update(change: (Saved) -> Saved) {
        val before = state.value
        state.update(change)
        if (state.value == before) return
        val out = atomic.startWrite()
        try {
            out.write(json.encodeToString(Saved.serializer(), state.value).toByteArray())
            atomic.finishWrite(out)
        } catch (e: java.io.IOException) {
            // Out of space: keep working with what is in memory.
            atomic.failWrite(out)
        }
    }

    fun secretsFor(deviceId: String) = object : Secrets {
        override fun get(name: String): String? = state.value.secrets[deviceId]?.get(name)
        override fun set(name: String, value: String?) = update { s ->
            val own = s.secrets[deviceId].orEmpty()
            s.copy(secrets = s.secrets + (deviceId to if (value == null) own - name else own + (name to value)))
        }
    }

    fun forgetSecrets(deviceId: String) = update { it.copy(secrets = it.secrets - deviceId) }

    @Synchronized
    fun identity(): ClientIdentity {
        state.value.identity?.let { return ClientIdentity.decode(it) }
        return ClientIdentity.create("Zappwerk").also { id -> update { it.copy(identity = id.encode()) } }
    }
}
