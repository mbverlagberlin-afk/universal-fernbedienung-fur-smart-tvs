package app.zappwerk.remote

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.zappwerk.core.AndroidTvClient
import app.zappwerk.core.Brand
import app.zappwerk.core.Candidate
import app.zappwerk.core.DemoClient
import app.zappwerk.core.Discovery
import app.zappwerk.core.FireTvClient
import app.zappwerk.core.Key
import app.zappwerk.core.LgClient
import app.zappwerk.core.RemoteController
import app.zappwerk.core.RokuClient
import app.zappwerk.core.SamsungClient
import app.zappwerk.core.Status
import app.zappwerk.core.TvClient
import app.zappwerk.core.TvDevice
import app.zappwerk.core.TvException
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

class ZappwerkApp : Application() {
    val store by lazy { Store(File(filesDir, "zappwerk.json")) }
    val updater by lazy { Updater(this) }

    override fun onCreate() {
        super.onCreate()
        updater.schedule(store.saved.value.settings.autoUpdate)
    }
}

data class Search(val running: Boolean = false, val finished: Boolean = false, val found: List<TvDevice> = emptyList())

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = (app as ZappwerkApp).store
    private val appName = app.getString(R.string.app_name)
    private val tvScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val updater = (app as ZappwerkApp).updater
    val saved: StateFlow<Saved> = store.saved
    val search = MutableStateFlow(Search())
    val current = MutableStateFlow<TvDevice?>(null)
    val demoAction = MutableStateFlow("")

    val controller = RemoteController(
        scope = tvScope,
        clientFor = ::clientFor,
        onMacLearned = { device, mac -> edit(device.id) { it.copy(mac = mac) } },
    )

    private var searchJob: Job? = null
    private var idleJob: Job? = null

    private fun clientFor(d: TvDevice): TvClient {
        val secrets = store.secretsFor(d.id)
        return when (d.brand) {
            Brand.SAMSUNG -> SamsungClient(d.host, secrets, appName)
            Brand.LG -> LgClient(d.host, secrets)
            Brand.ANDROID_TV -> AndroidTvClient(d.host, secrets, store.identity(), appName)
            Brand.ROKU -> RokuClient(d.host)
            Brand.FIRE_TV -> FireTvClient(d.host, secrets, appName)
            Brand.DEMO -> DemoClient { demoAction.value = it }
        }
    }

    // --- TVs ---

    fun startSearch() {
        searchJob?.cancel()
        search.value = Search(running = true)
        searchJob = viewModelScope.launch {
            supervisorScope {
                val seen = HashSet<Candidate>()
                withTimeoutOrNull(SEARCH_MS) {
                    merge(Discovery.ssdp(SEARCH_MS), MdnsScanner(getApplication()).scan())
                        .catch { }
                        .collect { c -> if (seen.add(c)) this@supervisorScope.launch { Discovery.identify(c)?.let(::onFound) } }
                }
            }
            search.update { it.copy(running = false, finished = true) }
        }
    }

    private fun onFound(device: TvDevice) {
        // A known TV may have a new address. The certificate pin still guards against mix-ups.
        val known = saved.value.devices.firstOrNull { it.id == device.id }
            ?: saved.value.devices.firstOrNull { it.brand == device.brand && it.name == device.name && it.name != it.brand.name }
        if (known != null) {
            edit(known.id) { it.copy(host = device.host, mac = it.mac ?: device.mac) }
            return
        }
        search.update { s ->
            val old = s.found.firstOrNull { it.host == device.host }
            // Of two answers from one TV keep the one that knows its name.
            if (old != null && old.name != old.brand.name) s
            else s.copy(found = s.found.filter { it.host != device.host } + device)
        }
    }

    suspend fun identify(host: String): TvDevice? = Discovery.identify(Candidate(host))

    fun add(device: TvDevice) {
        store.update { s -> s.copy(devices = s.devices.filter { it.id != device.id } + device) }
        search.update { s -> s.copy(found = s.found.filter { it.id != device.id }) }
        open(device)
    }

    fun addDemo() = add(TvDevice("DEMO", Brand.DEMO, getApplication<Application>().getString(R.string.demo_name), "demo"))

    fun rename(device: TvDevice, name: String) = edit(device.id) { it.copy(name = name.trim().ifEmpty { it.name }) }

    fun remove(device: TvDevice) {
        store.update { s -> s.copy(devices = s.devices.filter { it.id != device.id }, lastDevice = s.lastDevice.takeIf { it != device.id }) }
        store.forgetSecrets(device.id)
    }

    private fun edit(id: String, change: (TvDevice) -> TvDevice) {
        store.update { s -> s.copy(devices = s.devices.map { if (it.id == id) change(it) else it }) }
        current.update { d -> if (d?.id == id) saved.value.devices.firstOrNull { it.id == id } else d }
    }

    // --- Remote ---

    fun open(device: TvDevice) {
        searchJob?.cancel()
        search.update { it.copy(running = false) }
        store.update { it.copy(lastDevice = device.id) }
        current.value = device
        controller.connect(device)
    }

    fun openLast() {
        if (current.value != null) return
        saved.value.run { devices.firstOrNull { it.id == lastDevice } }?.let(::open)
    }

    fun closeRemote() {
        current.value = null
        controller.disconnect()
    }

    fun retry() {
        current.value?.let(controller::connect)
    }

    fun pairAgain() {
        val device = current.value ?: return
        controller.disconnect()
        store.forgetSecrets(device.id)
        controller.connect(device)
    }

    fun onVisible() {
        idleJob?.cancel()
        val status = controller.status.value
        // Refused pairings wait for the user, or the TV would ask again on every app switch.
        if (status is Status.Idle || (status as? Status.Failed)?.error is TvException.Unreachable) retry()
    }

    /** Lets go of the TV a little later, so that a quick switch to another app costs nothing. */
    fun onHidden() {
        idleJob = viewModelScope.launch {
            delay(IDLE_MS)
            controller.disconnect()
        }
    }

    /** Returns true when the TV took the volume key. */
    fun onVolumeKey(key: Key): Boolean {
        val status = controller.status.value
        if (current.value == null || !saved.value.settings.volumeKeys) return false
        if (status !is Status.Connected || key !in status.keys) return false
        controller.press(key)
        return true
    }

    fun settings(change: (Settings) -> Settings) {
        store.update { it.copy(settings = change(it.settings)) }
        updater.schedule(saved.value.settings.autoUpdate)
    }

    override fun onCleared() {
        controller.disconnect()
        tvScope.cancel()
    }

    private companion object {
        const val SEARCH_MS = 8000L
        const val IDLE_MS = 60_000L
    }
}
