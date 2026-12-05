package io.github.wahdanz.loypixel.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.wahdanz.loypixel.BuildConfig
import io.github.wahdanz.loypixel.data.Prefs
import io.github.wahdanz.loypixel.display.DisplayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opt-in in-app updates, mirroring loy_pixel/updater.py:
 * - The network is used only here, and only when the user turned "Check for updates" on (at most one
 *   check per app start and per 12 hours) or tapped "Check now" / "Install update".
 * - Installing always needs a tap. The APK, SHA256SUMS.txt and SHA256SUMS.txt.sig are downloaded over
 *   HTTPS from GitHub hosts only; nothing is installed unless the Ed25519 signature over SHA256SUMS.txt
 *   verifies against the embedded key AND the APK's SHA-256 matches its line.
 * - The display is disconnected gracefully (safety rule 5) before Android's installer takes over.
 */
object Updater {
    private const val TAG = "LoyUpdater"
    const val MAX_APK_BYTES = 100L * 1024 * 1024
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000

    enum class Phase { IDLE, CHECKING, DOWNLOADING, VERIFYING, INSTALLING, DONE, FAILED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val info: ReleaseInfo? = null,
        val checkedAt: Long = 0,
        val message: String? = null,
        val error: String? = null,
        val downloaded: Long = 0,
        val total: Long = 0,
        /** Android's "Install this update?" screen, if it could not be opened automatically. */
        val confirmIntent: Intent? = null,
    ) {
        val busy get() = phase == Phase.CHECKING || phase == Phase.DOWNLOADING || phase == Phase.VERIFYING || phase == Phase.INSTALLING
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private lateinit var app: Context
    private lateinit var prefs: Prefs
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)
    private var job: Job? = null
    @Volatile private var autoCheckedThisStart = false

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    fun init(context: Context, prefs: Prefs) {
        app = context.applicationContext
        this.prefs = prefs
        // A verified APK is handed to the installer straight away; anything left over is stale.
        updateDir().deleteRecursively()
    }

    private fun updateDir() = File(app.cacheDir, "updates")

    // ---------- checking ----------

    /** Runs only when the user enabled checks, once per app start, and at most once every 12 hours. */
    fun maybeAutoCheck() {
        if (!prefs.updateChecks || autoCheckedThisStart || _state.value.busy) return
        if (System.currentTimeMillis() - prefs.lastUpdateCheckMs < AUTO_CHECK_INTERVAL_MS) return
        autoCheckedThisStart = true
        check(auto = true)
    }

    fun checkNow() {
        if (_state.value.busy) return
        check(auto = false)
    }

    private fun check(auto: Boolean) {
        _state.update { it.copy(phase = Phase.CHECKING, error = null, message = "Checking GitHub for a newer version…", confirmIntent = null) }
        prefs.lastUpdateCheckMs = System.currentTimeMillis()
        job = scope.launch {
            try {
                val json = String(fetch(RELEASES_API_URL, "application/vnd.github+json", 2L * 1024 * 1024), Charsets.UTF_8)
                val info = ReleasePicker.parse(json, currentVersion)
                val msg = when {
                    info.updateAvailable && info.canInstall -> "LOY Pixel ${info.latest} is available."
                    info.updateAvailable -> "LOY Pixel ${info.latest} is out, but it has no signed Android download. Get it from the release page."
                    info.latest.isEmpty() -> "No releases found. You have version $currentVersion."
                    else -> "You have the newest version ($currentVersion)."
                }
                _state.value = State(Phase.IDLE, info, System.currentTimeMillis(), msg)
                if (auto && info.updateAvailable) DisplayController.toast("LOY Pixel ${info.latest} is available: Settings › Updates")
            } catch (e: Exception) {
                Log.w(TAG, "update check failed", e)
                _state.update { it.copy(phase = Phase.FAILED, message = null, error = "Could not check for updates: ${friendly(e)}") }
            }
        }
    }

    // ---------- installing ----------

    fun canRequestInstalls(): Boolean = app.packageManager.canRequestPackageInstalls()

    /** Android's per-app "Install unknown apps" switch for LOY Pixel. */
    fun unknownSourcesSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))

    fun install() {
        val info = _state.value.info
        if (_state.value.busy || info == null || !info.updateAvailable || !info.canInstall) return
        cancelled.set(false)
        _state.update { it.copy(phase = Phase.DOWNLOADING, error = null, message = "Downloading ${info.latest}…", downloaded = 0, total = info.apk!!.size.coerceAtLeast(0), confirmIntent = null) }
        job = scope.launch {
            val dir = updateDir().apply { deleteRecursively(); mkdirs() }
            val apkFile = File(dir, APK_ASSET)
            try {
                if (!canRequestInstalls()) throw UpdateRejected("Allow LOY Pixel to install apps first (Android settings › Install unknown apps)")
                val sums = fetch(info.sums!!.url, "application/octet-stream", 64L * 1024)
                val sig = fetch(info.sig!!.url, "application/octet-stream", 4096)
                val sha = apkFile.outputStream().use { out ->
                    fetchTo(info.apk!!.url, out, MAX_APK_BYTES, onProgress = { done: Long, total: Long ->
                        _state.update { it.copy(downloaded = done, total = if (total > 0) total else it.total) }
                    })
                }
                _state.update { it.copy(phase = Phase.VERIFYING, message = "Checking the signature and hash…") }
                ReleaseVerifier.verifyRelease(sums, sig, APK_ASSET, sha, BuildConfig.UPDATE_PUBLIC_KEY_HEX)
                checkArchive(apkFile)
                Log.i(TAG, "update ${info.latest} verified (sha256 $sha)")

                _state.update { it.copy(phase = Phase.INSTALLING, message = "Verified. Disconnecting the display and handing over to Android…") }
                DisplayController.disconnectBlocking()
                if (cancelled.get()) throw CancelledByUser()
                commitSession(apkFile)
                _state.update { it.copy(message = "Waiting for you to confirm the install…") }
            } catch (e: Exception) {
                val reason = when (e) {
                    is CancelledByUser -> "Update cancelled."
                    is UpdateRejected -> "Update not installed: ${e.message}"
                    else -> "Update not installed: ${friendly(e)}"
                }
                Log.w(TAG, reason, e)
                _state.update { it.copy(phase = Phase.FAILED, error = reason, message = null) }
            } finally {
                // The installer session holds its own copy; never keep an unverified (or any) APK around.
                apkFile.delete()
            }
        }
    }

    /** Stops a download between chunks; once Android's installer has the update it cannot be cancelled here. */
    fun cancel() {
        if (_state.value.phase == Phase.DOWNLOADING || _state.value.phase == Phase.VERIFYING) cancelled.set(true)
    }

    fun dismissConfirm() = _state.update { it.copy(confirmIntent = null) }

    private class CancelledByUser : Exception()

    /** The verified file must be LOY Pixel itself and newer than this build. */
    private fun checkArchive(apk: File) {
        val pm = app.packageManager
        val pi: PackageInfo = pm.getPackageArchiveInfo(apk.path, 0) ?: throw UpdateRejected("The download is not a valid Android app")
        if (pi.packageName != app.packageName) throw UpdateRejected("The download is a different app (${pi.packageName})")
        @Suppress("DEPRECATION")
        val newCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        if (newCode <= BuildConfig.VERSION_CODE) throw UpdateRejected("The download is not newer than this version")
    }

    private fun commitSession(apk: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite(APK_ASSET, 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val callback = Intent(app, InstallResultReceiver::class.java).setPackage(app.packageName)
            val pending = PendingIntent.getBroadcast(app, sessionId, callback, flags)
            session.commit(pending.intentSender)
        }
    }

    internal fun onInstallStatus(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm == null) {
                    _state.update { it.copy(phase = Phase.FAILED, error = "Android did not offer an install screen") }
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Keep it so Settings can offer "Continue install" if Android blocks opening it from here.
                _state.update { it.copy(confirmIntent = confirm, message = "Confirm the install on Android's screen.") }
                runCatching { context.startActivity(confirm) }.onFailure { Log.w(TAG, "could not open the install screen", it) }
            }
            PackageInstaller.STATUS_SUCCESS ->
                _state.update { it.copy(phase = Phase.DONE, confirmIntent = null, message = "Update installed. Reopen LOY Pixel.") }
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                _state.update { it.copy(phase = Phase.FAILED, confirmIntent = null, error = "Install cancelled. Nothing was changed.") }
            else -> {
                val why = when (status) {
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "it is signed with a different key than this copy (uninstall first to switch builds)"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "not enough storage"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "blocked by the device policy"
                    else -> detail ?: "status $status"
                }
                _state.update { it.copy(phase = Phase.FAILED, confirmIntent = null, error = "Android could not install the update: $why") }
            }
        }
    }

    // ---------- HTTPS ----------

    /** Opens [url], following redirects by hand so every hop is checked against the host allow-list. */
    private fun open(url: String, accept: String): HttpURLConnection {
        var current = url
        repeat(6) {
            if (!isAllowedUpdateUrl(current)) {
                throw UpdateRejected("Refusing to download from outside GitHub (${runCatching { URI(current).host }.getOrNull() ?: "unknown host"})")
            }
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.useCaches = false
            c.setRequestProperty("User-Agent", "LOY-Pixel-Android/${BuildConfig.VERSION_NAME}")
            c.setRequestProperty("Accept", accept)
            val code = c.responseCode
            if (code in 300..399) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirect without a location")
                current = URL(URL(current), location).toString()
                return@repeat
            }
            if (code != 200) {
                c.disconnect()
                throw IOException(if (code == 403 || code == 429) "GitHub refused the request (HTTP $code, probably rate-limited); try again later" else "HTTP $code")
            }
            // Belt and braces: the connection must still be where we pointed it.
            if (!isAllowedUpdateUrl(c.url.toString())) { c.disconnect(); throw UpdateRejected("Download moved to an unexpected host") }
            return c
        }
        throw IOException("Too many redirects")
    }

    private fun fetch(url: String, accept: String, maxBytes: Long): ByteArray {
        val buf = ByteArrayOutputStream()
        fetchTo(url, buf, maxBytes, null, accept)
        return buf.toByteArray()
    }

    /** Streams [url] into [out]; returns the SHA-256 hex. Enforces [maxBytes] and the cancel flag. */
    private fun fetchTo(
        url: String, out: OutputStream, maxBytes: Long,
        onProgress: ((Long, Long) -> Unit)?, accept: String = "application/octet-stream",
    ): String {
        val c = open(url, accept)
        try {
            val total = c.contentLengthLong
            if (total > maxBytes) throw UpdateRejected("The download is larger than expected")
            val md = MessageDigest.getInstance("SHA-256")
            val chunk = ByteArray(1 shl 16)
            var done = 0L
            var lastReport = 0L
            c.inputStream.use { input ->
                while (true) {
                    if (cancelled.get()) throw CancelledByUser()
                    val n = input.read(chunk)
                    if (n < 0) break
                    done += n
                    if (done > maxBytes) throw UpdateRejected("The download is larger than expected")
                    md.update(chunk, 0, n)
                    out.write(chunk, 0, n)
                    if (onProgress != null && done - lastReport >= 256 * 1024) { lastReport = done; onProgress(done, total) }
                }
            }
            onProgress?.invoke(done, total)
            return md.digest().joinToString("") { "%02x".format(it) }
        } finally {
            c.disconnect()
        }
    }

    private fun friendly(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "no internet connection"
        is java.net.SocketTimeoutException -> "the connection timed out"
        is javax.net.ssl.SSLException -> "secure connection failed"
        else -> e.message ?: e.javaClass.simpleName
    }
}

/** Receives PackageInstaller results for the update session (not exported). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.onInstallStatus(context, intent)
}
