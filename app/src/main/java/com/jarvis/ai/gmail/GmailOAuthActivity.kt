package com.jarvis.ai.gmail

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.ai.JarvisApplication
import kotlinx.coroutines.launch

/**
 * OAuth redirect landing activity (deep link com.jarvis.ai:/oauth2redirect).
 * Completes the PKCE token exchange via [GmailManager], reports the
 * outcome honestly, and finishes -- it never stays in the back stack.
 */
class GmailOAuthActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        lifecycleScope.launch {
            val app = application as? JarvisApplication
            val ok = app?.gmailManager?.handleRedirect(data) ?: false
            Toast.makeText(
                this@GmailOAuthActivity,
                if (ok) "Gmail जुड़ गया। अब JARVIS/MAYA emails पढ़ सकते हैं।"
                else "Gmail connect नहीं हुआ। Settings → GMAIL में फिर प्रयास करें।",
                Toast.LENGTH_LONG
            ).show()
            finish()
        }
    }
}
