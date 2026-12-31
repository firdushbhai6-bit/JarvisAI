package com.jarvis.ai.gmail

import org.json.JSONObject

/** Lightweight inbox listing entry (from Gmail metadata format). */
data class GmailMessageSummary(
    val id: String,
    val threadId: String,
    val from: String,
    val subject: String,
    val date: String,
    val snippet: String
)

/** Full message: headers + decoded plain-text body. */
data class GmailMessageFull(
    val id: String,
    val threadId: String,
    val from: String,
    val subject: String,
    val date: String,
    val messageIdHeader: String,
    val bodyText: String
)

/**
 * A prepared (NOT sent) reply draft. Drafts persist encrypted until the
 * user approves by voice and the send succeeds (or the user discards by
 * letting approval lapse); a draft alone never sends anything.
 */
data class GmailDraft(
    val id: String,
    val to: String,
    val subject: String,
    val body: String,
    val threadId: String,
    val inReplyTo: String,
    val createdAtMs: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("to", to)
        put("subject", subject)
        put("body", body)
        put("threadId", threadId)
        put("inReplyTo", inReplyTo)
        put("createdAtMs", createdAtMs)
    }

    companion object {
        fun fromJson(o: JSONObject): GmailDraft = GmailDraft(
            id = o.optString("id"),
            to = o.optString("to"),
            subject = o.optString("subject"),
            body = o.optString("body"),
            threadId = o.optString("threadId"),
            inReplyTo = o.optString("inReplyTo"),
            createdAtMs = o.optLong("createdAtMs", 0L)
        )
    }
}
