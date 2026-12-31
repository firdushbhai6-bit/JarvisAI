package com.jarvis.ai.gmail

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.jarvis.ai.JarvisApplication

/**
 * Periodic read-only Gmail check (WorkManager, connectivity-constrained;
 * Android may defer it under Doze/battery restrictions -- that is the
 * supported background behaviour, not a silent failure). It only looks
 * for new unread mail and prepares notifications/pending summaries.
 * It NEVER sends, replies or forwards anything.
 */
class GmailCheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? JarvisApplication ?: return Result.success()
        runCatching { app.gmailManager.checkForNewMail() }
        return Result.success()
    }
}
