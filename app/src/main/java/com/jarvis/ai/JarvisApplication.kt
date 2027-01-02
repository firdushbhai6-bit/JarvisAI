package com.jarvis.ai

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.jarvis.ai.automation.AndroidActionEngine
import com.jarvis.ai.automation.AppLauncher
import com.jarvis.ai.automation.ContactsCaller
import com.jarvis.ai.automation.HardwareController
import com.jarvis.ai.automation.JarvisActionEngine
import com.jarvis.ai.automation.ResearchEngine
import com.jarvis.ai.automation.ReminderScheduler
import com.jarvis.ai.automation.TermuxController
import com.jarvis.ai.data.db.JarvisDatabase
import com.jarvis.ai.data.security.SecureConfigStore
import com.jarvis.ai.gemini.GeminiClient
import com.jarvis.ai.shizuku.ShizukuManager
import com.jarvis.ai.gmail.GmailManager
import com.jarvis.ai.ollama.OllamaClient
import com.jarvis.ai.persona.PersonaManager
import com.jarvis.ai.security.ConfirmationGate
import com.jarvis.ai.voice.JarvisVoiceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class JarvisApplication : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var configStore: SecureConfigStore
        private set
    lateinit var database: JarvisDatabase
        private set
    lateinit var geminiClient: GeminiClient
        private set
    lateinit var appLauncher: AppLauncher
        private set
    lateinit var contactsCaller: ContactsCaller
        private set
    lateinit var hardwareController: HardwareController
        private set
    lateinit var termuxController: TermuxController
        private set
    lateinit var researchEngine: ResearchEngine
        private set
    lateinit var actionEngine: JarvisActionEngine
        private set
    lateinit var voiceEngine: JarvisVoiceEngine
        private set
    lateinit var brain: JarvisBrain
        private set
    lateinit var personaManager: PersonaManager
        private set
    lateinit var gmailManager: GmailManager
        private set
    lateinit var ollamaClient: OllamaClient
        private set
    lateinit var shizukuManager: ShizukuManager
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        configStore = SecureConfigStore(this)
        database = JarvisDatabase.getInstance(this)
        val dao = database.jarvisDao()

        // One shared brain (single Gemini client/key/model + one action
        // engine) for both personas; PersonaManager only decides identity,
        // prompt, history/memory scope and voice per turn.
        personaManager = PersonaManager(configStore)
        val personaProvider = { personaManager.current }
        // ONE shared confirmation gate for both personas (P0-1).
        val confirmationGate = ConfirmationGate()
        gmailManager = GmailManager(this)

        geminiClient = GeminiClient()
        ollamaClient = OllamaClient()
        // Official Shizuku connection + allowlisted privileged actions
        // (typed user service, fixed command templates only; fully inert
        // when Shizuku is absent -- see ShizukuManager).
        shizukuManager = ShizukuManager(this)
        appLauncher = AppLauncher(this, dao, personaProvider)
        contactsCaller = ContactsCaller(this)
        hardwareController = HardwareController(this)
        termuxController = TermuxController(this)
        researchEngine = ResearchEngine(geminiClient, configStore, dao, personaProvider)
        actionEngine = JarvisActionEngine(
            context = this,
            configStore = configStore,
            dao = dao,
            appLauncher = appLauncher,
            contactsCaller = contactsCaller,
            hardwareController = hardwareController,
            termuxController = termuxController,
            researchEngine = researchEngine,
            reminderScheduler = ReminderScheduler(this),
            personaProvider = personaProvider,
            confirmationGate = confirmationGate,
            gmailManager = gmailManager,
            shizukuManager = shizukuManager,
            androidActionEngine = AndroidActionEngine(
                context = this,
                appLauncher = appLauncher,
                contactsCaller = contactsCaller,
                hardwareController = hardwareController,
                shizukuManager = shizukuManager
            )
        )
        voiceEngine = JarvisVoiceEngine(this, configStore, appScope, personaProvider)
        brain = JarvisBrain(
            configStore = configStore,
            dao = dao,
            geminiClient = geminiClient,
            actionEngine = actionEngine,
            voiceEngine = voiceEngine,
            scope = appScope,
            personaManager = personaManager,
            confirmationGate = confirmationGate,
            gmailManager = gmailManager,
            ollamaClient = ollamaClient
        )
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val hudChannel = NotificationChannel(
                CHANNEL_FLOATING_HUD,
                "JARVIS Floating Assistant",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the floating JARVIS bubble and voice operator active."
            }
            val screenChannel = NotificationChannel(
                CHANNEL_SCREEN_CAPTURE,
                "JARVIS Screen Awareness",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Indicates when JARVIS Screen Awareness capture is active."
            }
            nm.createNotificationChannel(hudChannel)
            nm.createNotificationChannel(screenChannel)
            val gmailChannel = NotificationChannel(
                CHANNEL_GMAIL,
                "Gmail Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "New Gmail arrivals found by JARVIS read-only check. Nothing is ever sent automatically."
            }
            nm.createNotificationChannel(gmailChannel)
        }
    }

    companion object {
        const val CHANNEL_FLOATING_HUD = "jarvis_floating_hud"
        const val CHANNEL_SCREEN_CAPTURE = "jarvis_screen_capture"
        const val CHANNEL_GMAIL = "jarvis_gmail"
    }
}
