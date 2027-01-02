package com.jarvis.ai.shizuku

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Connection state of the official Shizuku service, as JARVIS sees it.
 * Derived only from real checks (package present, binder alive, server
 * version, permission) — never assumed.
 */
enum class ShizukuStatus {
    /** The Shizuku app (moe.shizuku.privileged.api) is not installed. */
    NOT_INSTALLED,

    /** Installed (or Sui present), but the service/binder is not running. */
    SERVICE_NOT_RUNNING,

    /** A pre-v11 Shizuku server answered — unsupported by this SDK. */
    PRE_V11_UNSUPPORTED,

    /** Service running, but the user has not granted JARVIS permission. */
    PERMISSION_NOT_GRANTED,

    /** Service running + permission granted: connection is usable. */
    READY
}

/** Plain-language status for UI (also the honesty contract: no fake "connected"). */
fun ShizukuStatus.userMessage(): String = when (this) {
    ShizukuStatus.NOT_INSTALLED ->
        "Shizuku app is not installed on this device. JARVIS works normally " +
            "without it — install Shizuku only if you want the advanced " +
            "connection later (see docs/SHIZUKU_SETUP.md)."
    ShizukuStatus.SERVICE_NOT_RUNNING ->
        "Shizuku is installed, but its service is not running. Open the " +
            "Shizuku app, start the service there, then tap Refresh."
    ShizukuStatus.PRE_V11_UNSUPPORTED ->
        "The installed Shizuku is too old (pre-v11) and is not supported by " +
            "this SDK version. Update Shizuku, then tap Refresh."
    ShizukuStatus.PERMISSION_NOT_GRANTED ->
        "Shizuku service is running, but JARVIS has not been granted Shizuku " +
            "permission yet. Tap Grant permission below."
    ShizukuStatus.READY ->
        "Connected: Shizuku service is running and JARVIS permission is granted."
}

/** Result of a permission request attempt, for honest UI feedback. */
enum class ShizukuPermissionOutcome {
    ALREADY_GRANTED,
    REQUEST_SENT,
    DENIED_DONT_ASK_AGAIN,
    SERVICE_NOT_RUNNING,
    PRE_V11_UNSUPPORTED,
    NOT_INSTALLED
}

/**
 * Pure status derivation (unit-tested). Binder-alive wins over package
 * presence: a live binder (Shizuku or Sui) proves *something* privileged
 * is answering even if the Shizuku package itself isn't visible.
 * [preV11] is only meaningful when [binderAlive] is true.
 */
internal fun shizukuStatusFor(
    packageInstalled: Boolean,
    binderAlive: Boolean,
    preV11: Boolean,
    permissionGranted: Boolean
): ShizukuStatus = when {
    binderAlive && permissionGranted && !preV11 -> ShizukuStatus.READY
    binderAlive && preV11 -> ShizukuStatus.PRE_V11_UNSUPPORTED
    binderAlive -> ShizukuStatus.PERMISSION_NOT_GRANTED
    packageInstalled -> ShizukuStatus.SERVICE_NOT_RUNNING
    else -> ShizukuStatus.NOT_INSTALLED
}

/** Non-null = not ready (message is safe to surface/show the user). */
internal fun shizukuReadyError(status: ShizukuStatus): String? =
    if (status == ShizukuStatus.READY) {
        null
    } else {
        "Shizuku is not ready (${status.name}): ${status.userMessage()} Nothing was executed."
    }

/**
 * Owns the official Shizuku connection lifecycle for JARVIS:
 * binder received/dead listeners, the self-permission request flow
 * (official pattern: pre-v11 check → checkSelfPermission →
 * shouldShowRequestPermissionRationale → requestPermission), and the
 * permission-gated [execute] entry point for explicitly-defined
 * [ShizukuAction]s only.
 *
 * Safety invariants:
 * - Everything is opt-in: nothing works until the user manually starts
 *   the Shizuku service (in Shizuku's own app) AND grants JARVIS the
 *   Shizuku permission through the system dialog.
 * - If Shizuku is absent/dead, every method degrades to an honest
 *   status/failure — JARVIS's other features never depend on this class.
 * - No arbitrary shell execution exists here (see [ShizukuAction]).
 *
 * All `Shizuku.*` calls that can throw IllegalStateException when the
 * binder is dead are guarded; listener registration is idempotent and
 * mirrored by [unregisterListeners].
 */
class ShizukuManager(private val appContext: Context) {

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    /**
     * Privilege identity reported by the server once READY
     * (0 = root, 2000 = ADB/shell), null otherwise. Diagnostics only.
     */
    private val _privilegeUid = MutableStateFlow<Int?>(null)
    val privilegeUid: StateFlow<Int?> = _privilegeUid.asStateFlow()

    // Stable listener instances: removal requires the same objects.
    private val binderReceivedListener = object : Shizuku.OnBinderReceivedListener {
        override fun onBinderReceived() {
            refresh()
        }
    }

    private val binderDeadListener = object : Shizuku.OnBinderDeadListener {
        override fun onBinderDead() {
            _privilegeUid.value = null
            refresh()
        }
    }

    private val permissionResultListener = object : Shizuku.OnRequestPermissionResultListener {
        override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
            if (requestCode == REQUEST_CODE) refresh()
        }
    }

    @Volatile
    private var listenersRegistered = false

    init {
        registerListeners()
        refresh()
    }

    /** Registers binder/permission listeners exactly once (idempotent). */
    fun registerListeners() {
        if (listenersRegistered) return
        listenersRegistered = true
        // Sticky: fires immediately if a binder was already received.
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceivedListener) }
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionResultListener) }
    }

    /** Removes every listener registered by [registerListeners]. */
    fun unregisterListeners() {
        if (!listenersRegistered) return
        listenersRegistered = false
        runCatching { Shizuku.removeBinderReceivedListener(binderReceivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionResultListener) }
    }

    /** Recomputes status from live checks and publishes it. */
    fun refresh() {
        val installed = isShizukuPackageInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val preV11 = binderAlive &&
            runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        val granted = binderAlive && !preV11 &&
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
                .getOrDefault(false)
        val newStatus = shizukuStatusFor(installed, binderAlive, preV11, granted)
        _status.value = newStatus
        _privilegeUid.value = if (newStatus == ShizukuStatus.READY) {
            runCatching { Shizuku.getUid() }.getOrNull()
        } else {
            null
        }
    }

    /**
     * Official permission flow. Shows the system Shizuku permission
     * dialog only when the service is running and permission was neither
     * granted nor permanently denied. Never grants anything silently.
     */
    fun requestPermission(): ShizukuPermissionOutcome {
        refresh()
        return when (_status.value) {
            ShizukuStatus.READY -> ShizukuPermissionOutcome.ALREADY_GRANTED
            ShizukuStatus.PRE_V11_UNSUPPORTED -> ShizukuPermissionOutcome.PRE_V11_UNSUPPORTED
            ShizukuStatus.NOT_INSTALLED -> ShizukuPermissionOutcome.NOT_INSTALLED
            ShizukuStatus.SERVICE_NOT_RUNNING -> ShizukuPermissionOutcome.SERVICE_NOT_RUNNING
            ShizukuStatus.PERMISSION_NOT_GRANTED -> {
                runCatching {
                    if (Shizuku.shouldShowRequestPermissionRationale()) {
                        // User previously chose "deny and don't ask again".
                        ShizukuPermissionOutcome.DENIED_DONT_ASK_AGAIN
                    } else {
                        Shizuku.requestPermission(REQUEST_CODE)
                        ShizukuPermissionOutcome.REQUEST_SENT
                    }
                }.getOrElse {
                    // Binder raced away between refresh and request.
                    refresh()
                    ShizukuPermissionOutcome.SERVICE_NOT_RUNNING
                }
            }
        }
    }

    /** True only when READY *and* the binder still answers right now. */
    fun isReady(): Boolean =
        _status.value == ShizukuStatus.READY &&
            runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /**
     * Executes one explicitly-defined [action] — permission-gated.
     * Refuses (failure Result with a readable reason) unless READY.
     * This phase implements only [ShizukuAction.PingService], which runs
     * no shell command and changes nothing.
     */
    suspend fun execute(action: ShizukuAction): Result<String> =
        withContext(Dispatchers.IO) {
            refresh()
            shizukuReadyError(_status.value)?.let { reason ->
                return@withContext Result.failure(IllegalStateException(reason))
            }
            when (action) {
                ShizukuAction.PingService -> {
                    val uid = runCatching { Shizuku.getUid() }.getOrNull()
                    val version = runCatching { Shizuku.getVersion() }.getOrNull()
                    Result.success(
                        "Shizuku binder alive (uid=${uid ?: "unknown"}, " +
                            "api=${version ?: "unknown"}). No command was executed: " +
                            "this phase wires the safe connection only."
                    )
                }
            }
        }

    private fun isShizukuPackageInstalled(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val REQUEST_CODE = 4242
    }
}
