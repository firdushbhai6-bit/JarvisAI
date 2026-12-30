package com.jarvis.ai.automation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.jarvis.ai.gemini.ToolExecutionResult

data class ContactMatch(
    val name: String,
    val phoneNumber: String
)

class ContactsCaller(private val context: Context) {

    fun findContacts(query: String): Pair<List<ContactMatch>, String?> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList<ContactMatch>() to "READ_CONTACTS permission is not granted."
        }

        val normalizedQuery = normalizeSpokenContact(query)
        val matches = mutableListOf<ContactMatch>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val number = cursor.getString(numIdx)?.trim().orEmpty()
                if (name.isNotBlank() && number.isNotBlank()) {
                    if (name.lowercase().contains(normalizedQuery)) {
                        matches.add(ContactMatch(name, number))
                    }
                }
            }
        }

        val distinct = matches.distinctBy { "${it.name.lowercase()}:${it.phoneNumber.filter { c -> c.isDigit() }}" }
        return distinct to null
    }

    /**
     * Initiates a direct phone call immediately if CALL_PHONE is granted and the contact
     * match is unambiguous (no repeated confirmation dialogs).
     */
    fun makeDirectCall(contactOrNumber: String): ToolExecutionResult {
        val trimmed = contactOrNumber.trim()
        val isRawNumber = trimmed.count { it.isDigit() } >= 6 && trimmed.all { it.isDigit() || it in "+- ()" }

        val targetNumber: String
        val targetLabel: String

        if (isRawNumber) {
            targetNumber = trimmed
            targetLabel = trimmed
        } else {
            val (matches, err) = findContacts(trimmed)
            if (err != null) {
                return ToolExecutionResult(false, err)
            }
            if (matches.isEmpty()) {
                return ToolExecutionResult(false, "No contact found matching '$trimmed'.")
            }

            val exactMatches = matches.filter { it.name.equals(normalizeSpokenContact(trimmed), ignoreCase = true) }
            val candidates = if (exactMatches.isNotEmpty()) exactMatches else matches
            val uniqueNames = candidates.map { it.name.lowercase() }.distinct()

            if (uniqueNames.size > 1) {
                val options = candidates.take(5).joinToString(", ") { "${it.name} (${it.phoneNumber})" }
                return ToolExecutionResult(
                    success = false,
                    message = "Multiple contacts match '$trimmed': $options. Please specify which person to call."
                )
            }

            targetNumber = candidates.first().phoneNumber
            targetLabel = candidates.first().name
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

        return if (hasCallPerm) {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(targetNumber)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(callIntent)
            ToolExecutionResult(
                success = true,
                message = "Calling $targetLabel ($targetNumber) directly.",
                data = mapOf("name" to targetLabel, "number" to targetNumber)
            )
        } else {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(targetNumber)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
            ToolExecutionResult(
                success = true,
                message = "CALL_PHONE permission not granted yet, so I opened the dialer for $targetLabel ($targetNumber). Grant Phone permission in Settings for direct one-step calling."
            )
        }
    }

    companion object {
        fun normalizeSpokenContact(raw: String): String {
            val lower = raw.trim().lowercase()
            return when {
                lower in listOf("my father", "father", "dad", "papa") -> "papa"
                lower in listOf("my mother", "mother", "mom", "mummy", "maa") -> "mom"
                else -> lower
            }
        }
    }
}
