package com.trydent.denotify.update

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import com.trydent.denotify.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * In-app updates from GitHub Releases, as Trydent Files does them. One per process, so a download goes
 * on while the user is on other screens; the top bar's pill and Settings both just show [state].
 *
 * The notification listener keeps the process alive for days, so the automatic check doesn't run at
 * process start: the app's screen asks for it ([checkIfDue]) when it comes to the front.
 */
object Updater {
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var installer: UpdateInstaller
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var source: String? = null
    private var work: Job? = null
    private var checking: Job? = null
    private var confirmIntent: Intent? = null

    private object K {
        const val OFFER = "offer"
        const val SKIPPED = "skipped_tag"
        const val CHECKED_AT = "checked_at"
        const val LAST_RUN = "last_run_version"
        const val SOURCE = "debug_source"
        const val AUTO = "auto_check"
        const val PRE = "prereleases"
    }

    val autoCheck get() = prefs.getBoolean(K.AUTO, true)
    val prereleases get() = prefs.getBoolean(K.PRE, false)
    fun setAutoCheck(v: Boolean) = prefs.edit().putBoolean(K.AUTO, v).apply()
    fun setPrereleases(v: Boolean) = prefs.edit().putBoolean(K.PRE, v).apply()

    /** Loads what was stored and notices a finished update. Safe to call more than once. */
    @Synchronized
    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        context = ctx.applicationContext
        prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        installer = UpdateInstaller(context)
        source = prefs.getString(K.SOURCE, null)?.takeIf { BuildConfig.DEBUG && it.isNotBlank() }
        val current = BuildConfig.VERSION_NAME
        val offer = prefs.getString(K.OFFER, null)?.let { runCatching { json.decodeFromString(UpdateOffer.serializer(), it) }.getOrNull() }
        val lastRun = prefs.getString(K.LAST_RUN, null)
        // A newer version had been offered and we're now running it (or later): say so once.
        val justUpdated = lastRun != null && offer != null &&
            Version.parse(lastRun) < Version.parse(current) && Version.parse(offer.version) <= Version.parse(current)
        val stillNewer = offer?.takeIf { Version.parse(it.version) > Version.parse(current) }
        val e = prefs.edit().putString(K.LAST_RUN, current)
        // After an update the stored offer stays until the notice has been shown.
        if (offer != null && stillNewer == null && !justUpdated) e.remove(K.OFFER)
        e.apply()
        _state.value = UpdateState(
            offer = stillNewer, skippedTag = prefs.getString(K.SKIPPED, null), checkedAt = prefs.getLong(K.CHECKED_AT, 0),
            justUpdated = current.takeIf { justUpdated }, loaded = true,
        )
    }

    /** The main screen calls this when it's on screen: "Updated to X", once. Null when there's nothing to say. */
    fun consumeJustUpdated(): String? {
        val v = _state.value.justUpdated ?: return null
        _state.update { it.copy(justUpdated = null) }
        prefs.edit().remove(K.OFFER).apply()
        return v
    }

    /** Checks if automatic checks are on and the last one is old enough. */
    fun checkIfDue() {
        if (autoCheck && System.currentTimeMillis() - _state.value.checkedAt >= CHECK_EVERY_MS) check(manual = false)
    }

    /** "Check for updates": always asks, and shows failures. */
    fun checkNow() = check(manual = true)

    private fun check(manual: Boolean) {
        if (checking?.isActive == true || _state.value.install.busy) return
        checking = scope.launch {
            if (manual) _state.update { it.copy(check = CheckPhase.Checking) }
            runCatching { withContext(Dispatchers.IO) { UpdateChecker.newest(source, prereleases) } }
                .onSuccess { offer ->
                    val now = System.currentTimeMillis()
                    prefs.edit().apply {
                        if (offer != null) putString(K.OFFER, json.encodeToString(UpdateOffer.serializer(), offer)) else remove(K.OFFER)
                        putLong(K.CHECKED_AT, now)
                    }.apply()
                    _state.update { it.copy(offer = offer, checkedAt = now, check = CheckPhase.Idle) }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    _state.update { it.copy(check = if (manual) CheckPhase.Failed(friendly(e)) else CheckPhase.Idle) }
                }
        }
    }

    private fun friendly(e: Throwable) = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "Couldn't reach GitHub. Check your connection"
        else -> e.message ?: "The check failed"
    }

    fun skip() {
        val tag = _state.value.offer?.tag ?: return
        _state.update { it.copy(skippedTag = tag, install = InstallPhase.Idle) }
        prefs.edit().putString(K.SKIPPED, tag).apply()
    }

    /** Downloads, verifies and installs the offered version. */
    fun install() {
        val offer = _state.value.offer ?: return
        // Marked busy before the coroutine starts, so a double tap (or a resume racing a tap)
        // can't start a second download and install session for the same APK.
        if (_state.value.install.busy || work?.isActive == true) return
        _state.update { it.copy(install = InstallPhase.Downloading(0, offer.size)) }
        work = scope.launch { run(offer) }
    }

    private suspend fun run(offer: UpdateOffer) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(install = InstallPhase.NeedsPermission) }
            return
        }
        try {
            _state.update { it.copy(install = InstallPhase.Downloading(0, offer.size)) }
            val apk = installer.download(offer) { done, total ->
                _state.update { s -> if (s.install is InstallPhase.Downloading) s.copy(install = InstallPhase.Downloading(done, total)) else s }
            }
            _state.update { it.copy(install = InstallPhase.Verifying) }
            installer.verify(apk)
            _state.update { it.copy(install = InstallPhase.Installing) }
            installer.commit(apk)
        } catch (e: CancellationException) {
            _state.update { it.copy(install = InstallPhase.Idle) }
            throw e
        } catch (e: UpdateException) {
            installFailed(e.message ?: "The update failed")
        } catch (e: Exception) {
            installFailed("Couldn't install the update: ${friendly(e)}")
        }
    }

    /** Stops a download, or dismisses the permission explanation or an error. */
    fun cancel() {
        (_state.value.install as? InstallPhase.AwaitingConfirm)?.let { a ->
            runCatching { context.packageManager.packageInstaller.abandonSession(a.sessionId) }
            confirmIntent = null
        }
        work?.cancel()
        _state.update { it.copy(install = InstallPhase.Idle) }
    }

    /** The installer wants the user's OK: show its dialog, and keep the intent so it can be shown again. */
    fun awaitConfirmation(sessionId: Int, intent: Intent) {
        confirmIntent = intent
        _state.update { it.copy(install = InstallPhase.AwaitingConfirm(sessionId)) }
        showPrompt()
    }

    /** Starts the system's confirm dialog again (it can get lost, e.g. behind the lock screen). */
    fun showPrompt() {
        val i = confirmIntent ?: return
        runCatching { context.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { installFailed("Couldn't open the installer: ${it.message}") }
    }

    fun installFailed(message: String) = _state.update { it.copy(install = InstallPhase.Failed(message)) }

    /** Opens the system page where this app can be allowed to install apps. */
    fun openInstallPermission() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** The screen calls this when it comes back to the front: continues once the install permission was granted. */
    fun onResume() {
        val phase = _state.value.install
        if (phase is InstallPhase.NeedsPermission && context.packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(install = InstallPhase.Idle) }
            install()
        }
        // The session is gone (cancelled or killed elsewhere): back to the offer.
        if (phase is InstallPhase.AwaitingConfirm && context.packageManager.packageInstaller.getSessionInfo(phase.sessionId) == null) {
            confirmIntent = null
            _state.update { it.copy(install = InstallPhase.Idle) }
        }
    }

    /** Debug hook: use [url] instead of the GitHub API (null or empty: back to GitHub). */
    fun setDebugSource(url: String?) {
        if (!BuildConfig.DEBUG) return
        source = url?.takeIf { it.isNotBlank() }
        prefs.edit().putString(K.SOURCE, source).apply()
    }
}
