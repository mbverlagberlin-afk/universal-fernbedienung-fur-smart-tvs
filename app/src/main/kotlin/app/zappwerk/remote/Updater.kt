package app.zappwerk.remote

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The file `update/version.json` in the repository. The app store reads the same file. */
@Serializable
data class Release(val version: String, val build: Long, val apk: String, val sha256: String)

sealed interface UpdateState {
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Ready(val version: String) : UpdateState
    data class Loading(val percent: Int) : UpdateState
    data class Failed(val reason: Reason) : UpdateState
    enum class Reason { CHECK, DOWNLOAD, INVALID, STORAGE, INSTALL }
}

/** Finds, verifies and installs new versions of this app. */
class Updater(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = mutable
    private var release: Release? = null

    /** Set while the user has the app open: an update would close it. */
    @Volatile var appVisible = false

    fun allowed(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** @param quiet hides errors, for checks the user did not ask for. */
    fun check(quiet: Boolean) {
        if (mutable.value is UpdateState.Checking || mutable.value is UpdateState.Loading) return
        scope.launch { lock.withLock { checkNow(quiet) } }
    }

    fun install() {
        scope.launch { lock.withLock { if (mutable.value is UpdateState.Ready) installNow() } }
    }

    /** From Android 12 on, installs without any question. */
    suspend fun runInBackground() = lock.withLock {
        val silent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && allowed()
        if (checkNow(quiet = true) && silent && !appVisible) installNow()
    }

    private fun checkNow(quiet: Boolean): Boolean {
        mutable.value = UpdateState.Checking
        return try {
            val found = parse(open(BuildConfig.UPDATE_URL).use { it.readLimited(MAX_JSON) }.decodeToString())
            release = found
            val newer = found.build > BuildConfig.VERSION_CODE
            mutable.value = if (newer) UpdateState.Ready(found.version) else UpdateState.Current
            newer
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.value = if (quiet) UpdateState.Unknown else UpdateState.Failed(UpdateState.Reason.CHECK)
            false
        }
    }

    private fun installNow() {
        val target = release ?: return
        val file = File(context.cacheDir, "update.apk")
        try {
            mutable.value = UpdateState.Loading(0)
            try {
                download(URL(URL(BuildConfig.UPDATE_URL), target.apk).toString(), file)
            } catch (_: IOException) {
                return fail(UpdateState.Reason.DOWNLOAD)
            }
            if (!isGenuine(file, target)) return fail(UpdateState.Reason.INVALID)
            commit(file)
        } catch (_: Exception) {
            fail(UpdateState.Reason.INSTALL)
        } finally {
            file.delete()
        }
    }

    private fun fail(reason: UpdateState.Reason) { mutable.value = UpdateState.Failed(reason) }

    private fun open(url: String): InputStream {
        // Plain HTTP only in builds made for testing updates.
        if (!url.startsWith("https://") && !BuildConfig.UPDATE_URL.startsWith("http://")) throw IOException("HTTPS only")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.useCaches = false
        c.setRequestProperty("User-Agent", "Zappwerk/${BuildConfig.VERSION_NAME}")
        if (c.responseCode != 200) { c.disconnect(); throw IOException("HTTP ${c.responseCode}") }
        length = c.contentLengthLong
        return c.inputStream
    }

    private var length = -1L

    private fun download(url: String, file: File) = open(url).use { input ->
        val total = length
        var done = 0L
        file.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                done += n
                if (done > MAX_APK) throw IOException("Too large")
                out.write(buffer, 0, n)
                if (total > 0) mutable.value = UpdateState.Loading((done * 100 / total).toInt())
            }
        }
        if (total > 0 && done != total) throw IOException("Incomplete")
    }

    /** Checksum, package name and signing key must all match. */
    private fun isGenuine(file: File, target: Release): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        if (!digest.digest().hex().equals(target.sha256, ignoreCase = true)) return false
        val pm = context.packageManager
        val archive = signersFlags().firstNotNullOfOrNull { flag ->
            pm.getPackageArchiveInfo(file.path, flag)?.takeIf { it.signers().isNotEmpty() }
        } ?: return false
        val own = signersFlags().firstNotNullOf { flag -> pm.getPackageInfo(context.packageName, flag).signers().ifEmpty { null } }
        return archive.packageName == context.packageName && own.containsAll(archive.signers())
    }

    @Suppress("DEPRECATION")
    private fun signersFlags() =
        if (Build.VERSION.SDK_INT >= 28) listOf(PackageManager.GET_SIGNING_CERTIFICATES, PackageManager.GET_SIGNATURES)
        else listOf(PackageManager.GET_SIGNATURES)

    @Suppress("DEPRECATION")
    private fun PackageInfo.signers(): Set<String> {
        val modern = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else null
        return (modern ?: signatures).orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
    }

    private fun commit(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("app.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    fun onInstallResult(intent: Intent) {
        val ready = release?.let { UpdateState.Ready(it.version) } ?: UpdateState.Unknown
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                mutable.value = ready
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (question != null && appVisible) context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> mutable.value = ready
            PackageInstaller.STATUS_FAILURE_STORAGE -> fail(UpdateState.Reason.STORAGE)
            else -> fail(UpdateState.Reason.INSTALL)
        }
    }

    /** Checks twice a day, or never when the user switched it off. */
    fun schedule(on: Boolean) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!on) return jobs.cancel(JOB)
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, UpdateJob::class.java))
                .setPeriodic(12 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build(),
        )
    }

    fun launchJob(done: () -> Unit) = scope.launch { try { runInBackground() } finally { done() } }

    companion object {
        private const val JOB = 7
        private const val MAX_JSON = 1 shl 20
        private const val MAX_APK = 200L shl 20
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): Release = json.decodeFromString<Release>(text)

        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        private fun InputStream.readLimited(max: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = read(buffer)
                if (n < 0) return out.toByteArray()
                out.write(buffer, 0, n)
                if (out.size() > max) throw IOException("Too large")
            }
        }
    }
}

class UpdateJob : JobService() {
    private var work: kotlinx.coroutines.Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = (application as ZappwerkApp).updater.launchJob { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        (context.applicationContext as ZappwerkApp).updater.onInstallResult(intent)
}
