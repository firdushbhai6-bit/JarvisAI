package com.jarvis.ai.assistant

/**
 * Pure routing decision for the Power-Button/Default-Assistant gesture.
 *
 * The gesture must NEVER open the full MainActivity/chat screen. It goes:
 * AssistantEntryActivity (transparent) -> existing JarvisFloatingService
 * -> its existing popup -> voice interaction. This decision only chooses
 * whether the service must be started first; showing the popup itself is
 * idempotent inside the service (existing bubble/panel are reused, never
 * duplicated).
 */
object AssistantRoute {

    enum class Decision {
        /** Service not running: start the one floating FGS and show its popup. */
        START_SERVICE_AND_SHOW,

        /** Service running: just bring the existing popup to the front. */
        SHOW_EXISTING_POPUP
    }

    fun decide(serviceRunning: Boolean): Decision =
        if (serviceRunning) Decision.SHOW_EXISTING_POPUP else Decision.START_SERVICE_AND_SHOW
}
