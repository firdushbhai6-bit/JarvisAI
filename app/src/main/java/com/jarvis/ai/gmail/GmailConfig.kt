package com.jarvis.ai.gmail

import android.content.Context
import com.jarvis.ai.R

/**
 * Gmail OAuth configuration.
 *
 * The app ships the full authorization-code + PKCE flow but, by design,
 * contains NO Google client secret and no developer client id: the
 * Android OAuth client id must be supplied by whoever releases the build
 * via the `google_oauth_client_id` string resource (see strings.xml).
 * Until then the feature honestly reports "not configured" instead of
 * pretending to connect. Scopes are least-privilege: read mail, and send
 * mail only through the spoken-approval flow.
 */
object GmailConfig {

    const val REDIRECT_URI = "com.jarvis.ai:/oauth2redirect"
    const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val GMAIL_API = "https://gmail.googleapis.com"

    val SCOPES: List<String> = listOf(
        "https://www.googleapis.com/auth/gmail.readonly",
        "https://www.googleapis.com/auth/gmail.send"
    )

    fun clientId(context: Context): String = runCatching {
        context.getString(R.string.google_oauth_client_id).trim()
    }.getOrDefault("")

    fun isConfigured(context: Context): Boolean {
        val id = clientId(context)
        return id.isNotBlank() && !id.startsWith("REPLACE")
    }
}
