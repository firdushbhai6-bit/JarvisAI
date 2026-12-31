package com.jarvis.ai.automation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.jarvis.ai.data.db.AppUsageEntity
import com.jarvis.ai.data.db.JarvisDao
import com.jarvis.ai.gemini.ToolExecutionResult
import com.jarvis.ai.persona.PersonaId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppInfo(
    val appName: String,
    val packageName: String
)

class AppLauncher(
    private val context: Context,
    private val dao: JarvisDao,
    private val personaProvider: () -> PersonaId = { PersonaId.JARVIS }
) {
    private val aliases = mapOf(
        "yt" to "youtube",
        "insta" to "instagram",
        "ig" to "instagram",
        "wa" to "whatsapp",
        "calc" to "calculator",
        "cam" to "camera",
        "playstore" to "play store",
        "browser" to "chrome"
    )

    fun getInstalledLaunchableApps(): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isBlank()) null else InstalledAppInfo(label, pkg)
        }.distinctBy { it.packageName }.sortedBy { it.appName.lowercase() }
    }

    fun searchApps(query: String): List<InstalledAppInfo> {
        val normalized = normalizeQuery(query)
        val apps = getInstalledLaunchableApps()
        return apps.filter {
            it.appName.lowercase().contains(normalized) ||
                it.packageName.lowercase().contains(normalized)
        }
    }

    suspend fun openApp(spokenName: String): ToolExecutionResult = withContext(Dispatchers.IO) {
        val normalized = normalizeQuery(spokenName)
        val apps = getInstalledLaunchableApps()

        val exact = apps.firstOrNull { it.appName.equals(normalized, ignoreCase = true) }
        val startsWith = exact ?: apps.firstOrNull { it.appName.lowercase().startsWith(normalized) }
        val contains = startsWith ?: apps.firstOrNull {
            it.appName.lowercase().contains(normalized) ||
                it.packageName.lowercase().contains(normalized.replace(" ", ""))
        }

        val target = contains ?: return@withContext ToolExecutionResult(
            success = false,
            message = "Could not find an installed app matching '$spokenName'."
        )

        val launchIntent = context.packageManager.getLaunchIntentForPackage(target.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return@withContext ToolExecutionResult(
            success = false,
            message = "${target.appName} does not have a launchable activity."
        )

        withContext(Dispatchers.Main) {
            context.startActivity(launchIntent)
        }

        val existing = dao.getAppUsage(target.packageName)
        dao.upsertAppUsage(
            AppUsageEntity(
                packageName = target.packageName,
                appName = target.appName,
                launchCount = (existing?.launchCount ?: 0) + 1,
                lastUsedAt = System.currentTimeMillis(),
                persona = runCatching { personaProvider().name }.getOrDefault("JARVIS")
            )
        )

        ToolExecutionResult(
            success = true,
            message = "Opened ${target.appName}.",
            data = mapOf("appName" to target.appName, "packageName" to target.packageName)
        )
    }

    private fun normalizeQuery(raw: String): String {
        val lower = raw.trim().lowercase()
        return aliases[lower] ?: lower
    }
}
