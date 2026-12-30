package com.jarvis.ai.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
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
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.jarvis.ai.JarvisApplication
import com.jarvis.ai.MainActivity
import com.jarvis.ai.accessibility.ScreenContextHolder
import com.jarvis.ai.data.security.ScreenAwarenessMode
import com.jarvis.ai.gemini.JarvisUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    private lateinit var windowManager: WindowManager
    private var wakeLock: PowerManager.WakeLock? = null

    private var bubbleView: View? = null
    private var expandedPanel: LinearLayout? = null
    private var isExpanded = false

    private var bubbleLabel: TextView? = null
    private var statusText: TextView? = null
    private var responseText: TextView? = null
    private var micButton: Button? = null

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
            ACTION_TOGGLE_MIC -> {
                val next = !app.voiceEngine.isBackgroundLoopActive.value
                app.voiceEngine.setBackgroundLoop(next)
                updateNotification(if (next) "Listening for 'Hey Jarvis'..." else "Microphone paused")
                return START_STICKY
            }
        }

        startForeground(NOTIFICATION_ID, buildNotification("Starting background voice..."))
        _isRunning.value = true
        runCatching { wakeLock?.acquire(60 * 60 * 1000L) }

        if (Settings.canDrawOverlays(this) && bubbleView == null) {
            createFloatingBubble()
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

        val bubble = TextView(this).apply {
            text = "J"
            textSize = 20f
            setTextColor(Color.parseColor("#00E5FF"))
            gravity = Gravity.CENTER
            val sizePx = (58 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6050A14"))
                setStroke(4, Color.parseColor("#00E5FF"))
            }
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

            val title = TextView(context).apply {
                text = "JARVIS OPERATOR HUD"
                textSize = 13f
                setTextColor(Color.parseColor("#00E5FF"))
            }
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

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val mic = Button(context).apply {
                text = "Speak"
                textSize = 12f
                setOnClickListener {
                    if (app.voiceEngine.isListening.value) {
                        app.voiceEngine.stopListening()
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

            addView(title)
            addView(status)
            addView(resp)
            addView(btnRow)
        }
    }

    private fun toggleExpanded() {
        isExpanded = !isExpanded
        expandedPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun observeBrainState() {
        val app = application as JarvisApplication
        serviceScope.launch {
            combine(
                app.brain.uiState,
                app.voiceEngine.isListening,
                app.voiceEngine.isSpeaking,
                ScreenContextHolder.awarenessMode,
                app.brain.lastResponse
            ) { state, listening, speaking, screenMode, lastResp ->
                val stateLabel = when {
                    listening -> "Listening..."
                    speaking -> "Speaking (Speak to interrupt)"
                    state is JarvisUiState.Thinking -> state.status
                    state is JarvisUiState.Error -> "Error"
                    else -> "Standby"
                }
                val screenBadge = if (screenMode != ScreenAwarenessMode.OFF) " • Screen: ${screenMode.label}" else ""
                Triple(stateLabel + screenBadge, lastResp, listening || speaking)
            }.collect { (status, resp, active) ->
                statusText?.text = status
                responseText?.text = resp
                micButton?.text = if (app.voiceEngine.isBackgroundLoopActive.value || app.voiceEngine.isListening.value) "Mute" else "Listen"
                (bubbleLabel?.background as? GradientDrawable)?.setStroke(
                    5,
                    if (active) Color.parseColor("#FFB300") else Color.parseColor("#00E5FF")
                )
                updateNotification(status)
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

        return NotificationCompat.Builder(this, JarvisApplication.CHANNEL_FLOATING_HUD)
            .setContentTitle("JARVIS AI • Background Voice Active")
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

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }
}
