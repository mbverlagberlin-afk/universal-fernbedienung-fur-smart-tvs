package app.zappwerk.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Status {
    data object Idle : Status
    data object Connecting : Status
    data object ConfirmOnTv : Status
    data class EnterCode(val length: Int, val hex: Boolean, val previousWasWrong: Boolean) : Status
    data class Connected(val keys: Set<Key>, val text: Boolean, val apps: List<TvApp>) : Status
    data class Failed(val error: TvException) : Status
}

/** Holds the connection to one TV at a time and feeds it commands in order. */
class RemoteController(
    private val scope: CoroutineScope,
    private val clientFor: (TvDevice) -> TvClient,
    private val onMacLearned: (TvDevice, String) -> Unit = { _, _ -> },
    private val wake: suspend (mac: String, host: String) -> Unit = WakeOnLan::send,
    private val wakeRetries: Int = 8,
    private val wakeIntervalMs: Long = 2000,
) {
    private sealed interface Command {
        data class Press(val key: Key) : Command
        data class Type(val text: String) : Command
        data class Launch(val app: TvApp) : Command
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    private val _errors = MutableSharedFlow<TvException>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val status: StateFlow<Status> = _status.asStateFlow()

    /** Commands that failed while the connection itself is fine. */
    val errors: SharedFlow<TvException> = _errors.asSharedFlow()

    @Volatile private var device: TvDevice? = null
    private var job: Job? = null
    @Volatile private var commands = newQueue()
    @Volatile private var code: CompletableDeferred<String?>? = null

    // A held key must not pile up presses that keep firing after it is released.
    private fun newQueue() = Channel<Command>(16, BufferOverflow.DROP_LATEST)

    fun connect(target: TvDevice) = start(target, wakeFirst = false)

    private fun start(target: TvDevice, wakeFirst: Boolean) {
        val previous = job
        previous?.cancel()
        device = target
        commands = newQueue()
        val queue = commands
        _status.value = Status.Connecting
        job = scope.launch {
            previous?.join()
            run(target, queue, wakeFirst)
        }
    }

    private suspend fun run(target: TvDevice, queue: Channel<Command>, wakeFirst: Boolean) {
        var attempts = 1
        if (wakeFirst && target.mac != null) {
            wake(target.mac, target.host)
            attempts = wakeRetries
        }
        var error: TvException = TvException.Unreachable()
        while (attempts-- > 0) {
            val client = clientFor(target)
            try {
                client.connect(prompt)
                serve(target, client, queue)
                // The connection dropped; try once more quietly before telling the user.
                _status.value = Status.Connecting
                attempts = maxOf(attempts, 1)
                delay(RECONNECT_DELAY_MS)
                continue
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toTvException()
                if (error !is TvException.Unreachable) break
            } finally {
                client.close()
            }
            if (attempts > 0) delay(wakeIntervalMs)
        }
        _status.value = Status.Failed(error)
    }

    private suspend fun serve(target: TvDevice, client: TvClient, queue: Channel<Command>) {
        kotlinx.coroutines.coroutineScope {
            val worker = launch {
                for (command in queue) {
                    try {
                        when (command) {
                            is Command.Press -> client.send(command.key)
                            is Command.Type -> client.sendText(command.text)
                            is Command.Launch -> client.launch(command.app)
                        }
                    } catch (e: TvException) {
                        if (client.alive.value) _errors.tryEmit(e)
                    }
                }
            }
            val publisher = launch {
                // The MAC and the list of installed apps arrive shortly after connecting.
                var macKnown = false
                while (true) {
                    _status.value = Status.Connected(client.keys, client.supportsText, client.apps)
                    client.mac?.takeIf { !macKnown && it != target.mac }?.let {
                        device = device?.copy(mac = it)
                        onMacLearned(target, it)
                    }
                    macKnown = macKnown || client.mac != null
                    delay(PUBLISH_INTERVAL_MS)
                }
            }
            client.alive.collectUntilFalse()
            worker.cancel()
            publisher.cancel()
        }
    }

    private suspend fun StateFlow<Boolean>.collectUntilFalse() {
        try {
            collect { if (!it) throw Stop }
        } catch (_: Stop) {
        }
    }

    private object Stop : RuntimeException() {
        private fun readResolve(): Any = Stop
        override fun fillInStackTrace(): Throwable = this
    }

    private val prompt = object : PairingPrompt {
        override fun confirmOnTv() {
            _status.value = Status.ConfirmOnTv
        }

        override suspend fun requestCode(length: Int, hex: Boolean, previousWasWrong: Boolean): String? {
            val answer = CompletableDeferred<String?>()
            code = answer
            _status.value = Status.EnterCode(length, hex, previousWasWrong)
            return answer.await().also { _status.value = Status.Connecting }
        }
    }

    fun submitCode(text: String) {
        code?.complete(text)
    }

    fun press(key: Key) {
        val target = device ?: return
        if (_status.value is Status.Connected) {
            commands.trySend(Command.Press(key))
        } else if (key == Key.POWER && _status.value is Status.Failed) {
            start(target, wakeFirst = true)
        }
    }

    fun type(text: String) {
        if (text.isNotEmpty()) commands.trySend(Command.Type(text))
    }

    fun launch(app: TvApp) {
        commands.trySend(Command.Launch(app))
    }

    fun disconnect() {
        job?.cancel()
        device = null
        _status.value = Status.Idle
    }

    private companion object {
        const val RECONNECT_DELAY_MS = 800L
        const val PUBLISH_INTERVAL_MS = 1500L
    }
}
