package com.jarvis.ai.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.jarvis.ai.JarvisApplication
import com.jarvis.ai.R
import com.jarvis.ai.MainActivity
import com.jarvis.ai.accessibility.ScreenContextHolder
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.gemini.JarvisUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

class JarvisFloatingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var brainObserverJob: Job? = null
    private var personaObserverJob: Job? = null
    private var lastNotifiedStatus: String? = null
    private var lastShownStatus: String? = null
    private var lastShownResponse: String? = null
    private var lastMicLabel: String? = null
    private lateinit var windowManager: WindowManager
    private var wakeLock: PowerManager.WakeLock? = null

    private var bubbleView: View? = null
    private var expandedPanel: LinearLayout? = null
    private var isExpanded = false

    private var bubbleLabel: ArcReactorView? = null
    private var statusText: TextView? = null
    private var responseText: TextView? = null
    private var micButton: Button? = null
    private var panelTitle: TextView? = null
    private var panelLogo: ImageView? = null
    /** Set by ACTION_SHOW_POPUP when the service must start first: show the popup right after creation. */
    private var showPanelOnCreate = false
    private var personaSwitchButton: Button? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JarvisAI::BackgroundVoiceWakeLock")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as JarvisApplication
        when (intent?.action) {
            ACTION_STOP -> {
                app.voiceEngine.setBackgroundLoop(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SHOW_POPUP -> {
                if (bubbleView != null) {
                    // Service already running (assistant gesture again):
                    // restore the SAME existing popup, never a second one.
                    isExpanded = true
                    expandedPanel?.visibility = View.VISIBLE
                    return START_STICKY
                }
                // Not created yet: fall through to the normal foreground
                // start below, then show the popup (showPanelOnCreate).
                showPanelOnCreate = true
            }
            ACTION_TOGGLE_MIC -> {
                val next = !app.voiceEngine.isBackgroundLoopActive.value
                app.voiceEngine.setBackgroundLoop(next)
                updateNotification(if (next) "Listening for 'Hey Jarvis'..." else "Microphone paused")
                if (Settings.canDrawOverlays(this) && bubbleView == null) {
                    createFloatingBubble()
                }
                return START_STICKY
            }
        }

        // Android 14+ (targetSdk 35): manifest declares microphone|specialUse.
        // The microphone type may only be claimed while RECORD_AUDIO is
        // granted (otherwise the system kills the app process); without it
        // run as specialUse only — the bubble still works and the voice
        // engine refuses to listen with a visible error instead of crashing.
        val startNotification = buildNotification("Starting background voice...")
        val micGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val fgsType = if (micGranted) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                }
                startForeground(NOTIFICATION_ID, startNotification, fgsType)
            } else {
                startForeground(NOTIFICATION_ID, startNotification)
            }
        } catch (e: SecurityException) {
            // A permission race must never crash the host process: degrade
            // to a plain foreground notification; engine state stays honest.
            startForeground(NOTIFICATION_ID, startNotification)
        }
        _isRunning.value = true
        runCatching { wakeLock?.acquire(60 * 60 * 1000L) }

        if (Settings.canDrawOverlays(this) && bubbleView == null) {
            createFloatingBubble()
        }
        if (showPanelOnCreate) {
            showPanelOnCreate = false
            isExpanded = true
            expandedPanel?.visibility = View.VISIBLE
        }
        observeBrainState()

        if (app.configStore.backgroundVoiceEnabled && app.voiceEngine.hasMicPermission()) {
            app.voiceEngine.setBackgroundLoop(true)
        }
        return START_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingBubble() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 260
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val bubble = ArcReactorView(this).apply {
            val sizePx = (64 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
        bubbleLabel = bubble

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleExpanded()
                    true
                }
                else -> false
            }
        }

        val panel = buildExpandedPanel()
        panel.visibility = View.GONE
        expandedPanel = panel

        container.addView(bubble)
        container.addView(panel)
        bubbleView = container
        windowManager.addView(container, params)
    }

    private fun buildExpandedPanel(): LinearLayout {
        val app = application as JarvisApplication
        val pad = (14 * resources.displayMetrics.density).toInt()

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.parseColor("#F0081121"))
                setStroke(3, Color.parseColor("#00E5FF"))
            }
            val widthPx = (270 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(widthPx, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10
            }

            // Persona logo mark in the popup header (swaps with the active
            // persona in the observer below, like the accent/title already do).
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val logoSizePx = (30 * resources.displayMetrics.density).toInt()
            val logoView = ImageView(context).apply {
                setImageResource(
                    if (app.personaManager.current == com.jarvis.ai.persona.PersonaId.MAYA) {
                        R.drawable.ic_maya_logo
                    } else {
                        R.drawable.ic_jarvis_logo
                    }
                )
                layoutParams = LinearLayout.LayoutParams(logoSizePx, logoSizePx).apply {
                    rightMargin = (8 * resources.displayMetrics.density).toInt()
                }
            }
            panelLogo = logoView
            val title = TextView(context).apply {
                text = "${app.personaManager.current.displayName} OPERATOR HUD"
                textSize = 13f
                setTextColor(Color.parseColor("#00E5FF"))
            }
            panelTitle = title
            headerRow.addView(logoView)
            headerRow.addView(title)
            val status = TextView(context).apply {
                text = "Status: Standby"
                textSize = 11f
                setTextColor(Color.parseColor("#FFB300"))
            }
            statusText = status

            val resp = TextView(context).apply {
                text = app.brain.lastResponse.value
                textSize = 12f
                maxLines = 5
                setTextColor(Color.WHITE)
                setPadding(0, 8, 0, 12)
            }
            responseText = resp

            val personaBtn = Button(context).apply {
                text = if (app.personaManager.current == com.jarvis.ai.persona.PersonaId.MAYA) "Switch to JARVIS" else "Switch to MAYA"
                textSize = 11f
                setOnClickListener {
                    val other = if (app.personaManager.current == com.jarvis.ai.persona.PersonaId.MAYA) {
                        com.jarvis.ai.persona.PersonaId.JARVIS
                    } else {
                        com.jarvis.ai.persona.PersonaId.MAYA
                    }
                    app.personaManager.switchTo(other)
                }
            }
            personaSwitchButton = personaBtn

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val mic = Button(context).apply {
                text = "Speak"
                textSize = 12f
                setOnClickListener {
                    // Same semantics as the HUD mic toggle: "Mute" fully
                    // disarms the background loop (not just the current
                    // session), matching the Mute/Listen label.
                    if (app.voiceEngine.isListening.value || app.voiceEngine.isBackgroundLoopActive.value) {
                        app.voiceEngine.setBackgroundLoop(false)
                    } else {
                        app.voiceEngine.startListening()
                    }
                }
            }
            micButton = mic

            val stopBtn = Button(context).apply {
                text = "Stop"
                textSize = 12f
                setOnClickListener {
                    app.brain.cancelActiveTurn()
                    app.voiceEngine.stopListening()
                }
            }

            val screenBtn = Button(context).apply {
                text = "Screen"
                textSize = 11f
                setOnClickListener {
                    val next = when (ScreenContextHolder.awarenessMode.value) {
                        ScreenAwarenessMode.OFF -> ScreenAwarenessMode.ON_DEMAND
                        ScreenAwarenessMode.ON_DEMAND -> ScreenAwarenessMode.CONTINUOUS
                        ScreenAwarenessMode.CONTINUOUS -> ScreenAwarenessMode.OFF
                    }
                    app.configStore.screenAwarenessMode = next
                    ScreenContextHolder.setAwarenessMode(next)
                    if (next != ScreenAwarenessMode.OFF && !ScreenContextHolder.isMediaProjectionActive.value) {
                        startActivity(
                            Intent(context, ScreenCaptureConsentActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } else if (next == ScreenAwarenessMode.OFF) {
                        startService(
                            Intent(context, ScreenCaptureService::class.java)
                                .setAction(ScreenCaptureService.ACTION_STOP)
                        )
                    }
                }
            }

            val openBtn = Button(context).apply {
                text = "App"
                textSize = 11f
                setOnClickListener {
                    val i = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(i)
                    toggleExpanded()
                }
            }

            btnRow.addView(mic)
            btnRow.addView(stopBtn)
            btnRow.addView(screenBtn)
            btnRow.addView(openBtn)

            // Explicit popup lifecycle row: Minimize collapses back to the
            // bubble; Exit stops the whole assistant service (user-controlled).
            val panelRow2 = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val minimizeBtn = Button(context).apply {
                text = "Minimize"
                textSize = 11f
                setOnClickListener { toggleExpanded() }
            }
            val exitBtn = Button(context).apply {
                text = "Exit assistant"
                textSize = 11f
                setOnClickListener {
                    startService(
                        Intent(context, JarvisFloatingService::class.java)
                            .setAction(ACTION_STOP)
                    )
                }
            }
            panelRow2.addView(minimizeBtn)
            panelRow2.addView(exitBtn)

            addView(headerRow)
            addView(status)
            addView(resp)
            addView(personaBtn)
            addView(btnRow)
            addView(panelRow2)
        }
    }

    private fun toggleExpanded() {
        isExpanded = !isExpanded
        expandedPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun observeBrainState() {
        brainObserverJob?.cancel()
        val app = application as JarvisApplication
        brainObserverJob = serviceScope.launch {
            var lastListeningTrueMs = 0L
            combine(
                app.brain.uiState,
                app.voiceEngine.isListening,
                app.voiceEngine.isSpeaking,
                ScreenContextHolder.awarenessMode,
                app.brain.lastResponse
            ) { state, listening, speaking, screenMode, lastResp ->
                val nowMs = System.currentTimeMillis()
                if (listening) lastListeningTrueMs = nowMs
                // Recognizer session restarts leave ~0.3-1.2s gaps where
                // isListening is false; without hysteresis the bubble ring
                // and notification flickered Listening/Standby every cycle.
                // 2s of grace covers the restart delays; speaking still wins.
                val effListening = listening || (nowMs - lastListeningTrueMs < 2000L)
                val stateLabel = when {
                    speaking -> "Speaking (Speak to interrupt)"
                    effListening -> "Listening..."
                    state is JarvisUiState.Thinking -> state.status
                    state is JarvisUiState.Error -> "Error"
                    else -> "Standby"
                }
                val screenBadge = if (screenMode != ScreenAwarenessMode.OFF) " • Screen: ${screenMode.label}" else ""
                Triple(stateLabel + screenBadge, lastResp, effListening || speaking)
            }.collect { (status, resp, active) ->
                // combine re-emits on every underlying flow change; only
                // touch views / the notification when rendering changes.
                if (status != lastShownStatus) {
                    statusText?.text = status
                    lastShownStatus = status
                }
                if (resp != lastShownResponse) {
                    responseText?.text = resp
                    lastShownResponse = resp
                }
                val micLabel = if (app.voiceEngine.isBackgroundLoopActive.value || app.voiceEngine.isListening.value) "Mute" else "Listen"
                if (micLabel != lastMicLabel) {
                    micButton?.text = micLabel
                    lastMicLabel = micLabel
                }
                bubbleLabel?.setActive(active)
                if (status != lastNotifiedStatus) {
                    lastNotifiedStatus = status
                    updateNotification(status)
                }
            }
        }
        // Floating bubble accent follows the active persona (cyan JARVIS / rose MAYA).
        // Cancel the previous collector first: observeBrainState runs on
        // every service (re)start, and stacking these collectors leaked
        // jobs that multiplied title/notification updates.
        personaObserverJob?.cancel()
        personaObserverJob = serviceScope.launch {
            app.personaManager.activePersona.collect { persona ->
                bubbleLabel?.setPersonaAccent(persona == com.jarvis.ai.persona.PersonaId.MAYA)
                panelTitle?.text = "${persona.displayName} OPERATOR HUD"
                panelLogo?.setImageResource(
                    if (persona == com.jarvis.ai.persona.PersonaId.MAYA) R.drawable.ic_maya_logo
                    else R.drawable.ic_jarvis_logo
                )
                personaSwitchButton?.text =
                    if (persona == com.jarvis.ai.persona.PersonaId.MAYA) "Switch to JARVIS" else "Switch to MAYA"
                // The notification title carries the persona name; refresh it.
                updateNotification(statusText?.text?.toString() ?: "Standby")
            }
        }
    }

    private fun updateNotification(status: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(status))
    }

    private fun buildNotification(status: String): Notification {
        val app = application as JarvisApplication
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val toggleMicIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, JarvisFloatingService::class.java).setAction(ACTION_TOGGLE_MIC),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, JarvisFloatingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val micActionTitle = if (app.voiceEngine.isBackgroundLoopActive.value) "Pause Mic" else "Resume Mic"

        val personaName = app.personaManager.current.displayName
        return NotificationCompat.Builder(this, JarvisApplication.CHANNEL_FLOATING_HUD)
            .setContentTitle("$personaName • Background Voice Active")
            .setContentText(status)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(android.R.drawable.ic_btn_speak_now, micActionTitle, toggleMicIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning.value = false
        (application as JarvisApplication).voiceEngine.setBackgroundLoop(false)
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        serviceScope.cancel()
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
    }

    companion object {
        const val NOTIFICATION_ID = 2001
        const val ACTION_STOP = "com.jarvis.ai.STOP_FLOATING_HUD"
        const val ACTION_TOGGLE_MIC = "com.jarvis.ai.TOGGLE_BACKGROUND_MIC"
        const val ACTION_SHOW_POPUP = "com.jarvis.ai.SHOW_FLOATING_POPUP"

        /**
         * Assistant-gesture entry (power-button Default Assistant): ensure
         * the ONE floating service is running and its existing popup is
         * visible. Reuses the running service when present -- never
         * creates a duplicate bubble/panel/service. Called from the
         * transparent AssistantEntryActivity (a foreground activity start,
         * which permits the FGS start on Android 12+).
         */
        fun showAssistantPopup(context: Context) {
            val intent = Intent(context, JarvisFloatingService::class.java)
                .setAction(ACTION_SHOW_POPUP)
            try {
                if (_isRunning.value) {
                    context.startService(intent)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                // Some OEMs/restrictions can still refuse a background FGS
                // start; the bubble service's START_STICKY + the in-app
                // restore control remain the supported fallback paths.
                runCatching { context.startService(intent) }
            }
        }

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }
}


/** Compact animated JARVIS Arc Reactor floating icon. */
private class ArcReactorView(context: android.content.Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private var active = false

    // Persona accent: JARVIS = original cyan (unchanged); MAYA = rose/violet.
    private var mayaMode = false
    private var accentMain = Color.rgb(0, 229, 255)
    private var accentRing = Color.rgb(0, 190, 255)
    private var accentGlowEnd = Color.rgb(0, 145, 255)
    private var accentHalo = Color.argb(75, 0, 229, 255)
    private var accentHaloMid = Color.argb(35, 0, 100, 255)

    // Reusable paints/shaders: allocating Paints, RectFs and RadialGradients
    // on every frame caused GC churn and visible bubble stutter.
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val petalBounds = RectF()
    private var jarvisHaloShader: RadialGradient? = null
    private var mayaHaloShader: RadialGradient? = null
    private var mayaOrbShader: RadialGradient? = null
    private var jarvisCoreShader: RadialGradient? = null
    private var shaderW = 0
    private var shaderH = 0

    fun setActive(value: Boolean) {
        if (active != value) {
            active = value
            invalidate()
        }
    }

    fun setPersonaAccent(maya: Boolean) {
        val main = if (maya) Color.rgb(255, 110, 199) else Color.rgb(0, 229, 255)
        if (accentMain == main && mayaMode == maya) return
        mayaMode = maya
        if (maya) {
            accentMain = Color.rgb(255, 110, 199)
            accentRing = Color.rgb(255, 64, 160)
            accentGlowEnd = Color.rgb(186, 104, 255)
            accentHalo = Color.argb(75, 255, 110, 199)
            accentHaloMid = Color.argb(35, 160, 80, 255)
        } else {
            accentMain = Color.rgb(0, 229, 255)
            accentRing = Color.rgb(0, 190, 255)
            accentGlowEnd = Color.rgb(0, 145, 255)
            accentHalo = Color.argb(75, 0, 229, 255)
            accentHaloMid = Color.argb(35, 0, 100, 255)
        }
        jarvisHaloShader = null
        mayaHaloShader = null
        mayaOrbShader = null
        jarvisCoreShader = null
        invalidate()
    }

    /**
     * MAYA floating-bubble identity: soft rose/violet orb with petal arcs and
     * tilted orbital rings — deliberately different geometry from JARVIS's
     * reactor bubble (which remains the default drawing path above).
     */
    private fun drawMayaBubble(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.46f
        val time = android.os.SystemClock.uptimeMillis()
        val rose = Color.rgb(255, 110, 199)
        val violet = Color.rgb(186, 104, 255)
        val activeBoost = if (active) 1.12f else 1.0f

        // Halo (cached shader; rebuilt only on size/accent change)
        if (mayaHaloShader == null || shaderW != width || shaderH != height) {
            mayaHaloShader = RadialGradient(
                cx, cy, r,
                intArrayOf(accentHalo, accentHaloMid, Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            shaderW = width; shaderH = height
        }
        haloPaint.shader = mayaHaloShader
        canvas.drawCircle(cx, cy, r * activeBoost, haloPaint)

        // Dark shell
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(24, 8, 28)
        canvas.drawCircle(cx, cy, r * 0.88f, paint)

        // Petal arcs (slow rotation)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.09f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = rose
        val petalRot = (time % 16000L) * 0.0225f
        for (i in 0 until 6) {
            petalBounds.set(cx - r * 0.80f, cy - r * 0.80f, cx + r * 0.80f, cy + r * 0.80f)
            canvas.drawArc(petalBounds, petalRot + i * 60f + 10f, 38f, false, paint)
        }

        // Tilted orbital rings
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeCap = Paint.Cap.ROUND
        ringPaint.strokeWidth = r * 0.045f
        val tilts = floatArrayOf(-32f, 28f, 82f)
        for (idx in tilts.indices) {
            ringPaint.color = if (idx % 2 == 0) rose else violet
            canvas.save()
            canvas.rotate(tilts[idx] + (time % 20000L) * 0.018f * (if (idx == 1) -1f else 1f), cx, cy)
            val rect = android.graphics.RectF(
                cx - r * 0.92f, cy - r * 0.34f, cx + r * 0.92f, cy + r * 0.34f
            )
            canvas.drawOval(rect, ringPaint)
            canvas.restore()
        }

        // Central orb
        paint.style = Paint.Style.FILL
        if (mayaOrbShader == null || shaderW != width || shaderH != height) {
            mayaOrbShader = RadialGradient(
                cx - r * 0.12f, cy - r * 0.12f, r * 0.44f,
                intArrayOf(
                    Color.WHITE,
                    rose,
                    violet,
                    Color.rgb(40, 6, 42)
                ),
                null, Shader.TileMode.CLAMP
            )
            shaderW = width; shaderH = height
        }
        paint.shader = mayaOrbShader
        canvas.drawCircle(cx, cy, r * 0.30f * activeBoost, paint)
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, r * 0.06f, paint)

        postInvalidateDelayed(50L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mayaMode) {
            drawMayaBubble(canvas)
            return
        }

        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.46f
        val time = android.os.SystemClock.uptimeMillis()

        if (jarvisHaloShader == null || shaderW != width || shaderH != height) {
            jarvisHaloShader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    accentHalo,
                    accentHaloMid,
                    Color.TRANSPARENT
                ),
                null,
                Shader.TileMode.CLAMP
            )
            shaderW = width; shaderH = height
        }
        haloPaint.shader = jarvisHaloShader
        canvas.drawCircle(cx, cy, r, haloPaint)

        // Dark metallic outer shell
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(8, 18, 34)
        canvas.drawCircle(cx, cy, r * 0.88f, paint)

        // Outer neon ring
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.075f
        paint.color = if (active) Color.rgb(255, 179, 0)
                      else accentMain
        paint.setShadowLayer(r * 0.16f, 0f, 0f, paint.color)
        canvas.drawCircle(cx, cy, r * 0.82f, paint)
        paint.clearShadowLayer()

        // Rotating segmented cyan rings
        canvas.save()
        canvas.rotate((time % 12000L) * 0.03f, cx, cy)

        bounds.set(cx - r * 0.69f, cy - r * 0.69f,
                   cx + r * 0.69f, cy + r * 0.69f)
        paint.strokeWidth = r * 0.09f
        paint.strokeCap = Paint.Cap.SQUARE
        paint.color = accentRing

        for (i in 0 until 8) {
            canvas.drawArc(bounds, i * 45f + 5f, 27f, false, paint)
        }
        canvas.restore()

        // Inner silver-blue ring
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = r * 0.045f
        paint.color = Color.rgb(125, 190, 215)
        canvas.drawCircle(cx, cy, r * 0.48f, paint)

        // Small rotating energy markers
        canvas.save()
        canvas.rotate((time % 7000L) * -0.052f, cx, cy)
        paint.strokeWidth = r * 0.055f
        paint.color = accentMain
        for (i in 0 until 12) {
            val angle = Math.toRadians((i * 30).toDouble())
            val inner = r * 0.55f
            val outer = r * 0.64f
            canvas.drawLine(
                cx + kotlin.math.cos(angle).toFloat() * inner,
                cy + kotlin.math.sin(angle).toFloat() * inner,
                cx + kotlin.math.cos(angle).toFloat() * outer,
                cy + kotlin.math.sin(angle).toFloat() * outer,
                paint
            )
        }
        canvas.restore()

        // Bright electric-blue energy core
        paint.style = Paint.Style.FILL
        if (jarvisCoreShader == null || shaderW != width || shaderH != height) {
            jarvisCoreShader = RadialGradient(
                cx - r * 0.12f, cy - r * 0.12f, r * 0.48f,
                intArrayOf(
                    Color.WHITE,
                    accentMain,
                    accentGlowEnd,
                    Color.rgb(0, 45, 115)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            shaderW = width; shaderH = height
        }
        paint.shader = jarvisCoreShader
        canvas.drawCircle(cx, cy, r * 0.34f, paint)
        paint.shader = null

        // Central white energy point
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, r * 0.075f, paint)

        // Gentle continuous animation
        postInvalidateDelayed(50L)
    }
}
