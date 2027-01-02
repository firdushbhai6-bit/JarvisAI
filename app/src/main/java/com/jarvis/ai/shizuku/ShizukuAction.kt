package com.jarvis.ai.shizuku

/**
 * Explicitly-defined Shizuku actions.
 *
 * Security model (by construction): there is deliberately **no**
 * arbitrary-command entry point anywhere in this integration — no
 * `runCommand(String)`, nothing that accepts AI/model-generated shell
 * text. Anything Shizuku may ever do for JARVIS must first exist here as
 * a named, validated, permission-checked action type, implemented by
 * [ShizukuManager.execute]. Untrusted text (model output, web pages,
 * emails, screen content) can never become an action by itself.
 *
 * This integration phase defines exactly one action — a binder health
 * probe that runs no shell command and changes nothing on the device.
 * Real system-control actions are intentionally NOT implemented yet;
 * each future addition must be a new entry here plus its own validation
 * and, where sensitive, the app's existing confirmation gates.
 */
sealed interface ShizukuAction {

    /** Binder health probe: reports uid/API version, executes nothing. */
    data object PingService : ShizukuAction
}
