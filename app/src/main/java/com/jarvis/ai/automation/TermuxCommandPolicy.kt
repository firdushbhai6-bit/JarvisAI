package com.jarvis.ai.automation

/**
 * Structured Termux command policy (single simple command only).
 *
 * Termux execution dispatches through `bash -lc <string>`, so the raw
 * string is lexed here before anything runs:
 *  - shell operators, substitutions, redirections, env-var prefixes and
 *    line breaks OUTSIDE quotes are rejected outright;
 *  - wrapper/interpreter indirection that hides the real executable
 *    (env/timeout/nice/nohup/xargs/eval/exec/su/sudo/bash -c…) is rejected;
 *  - destructive executables are rejected outright, never executed;
 *  - sensitive executables (interpreters, installers, kill, mv, git
 *    mutations…) require the P0-1 ConfirmationGate;
 *  - read-only everyday commands run without friction ONLY via the explicit
 *    SAFE_READONLY allowlist; every other bare executable (unknown tools,
 *    unlisted interpreters, network/Android utilities) is confirmation-gated
 *    by default (Round 3 fail-closed posture).
 *
 * Quoting is honored: `echo "a; rm x"` is a literal argument, not chaining.
 * Commands that cannot be lexed reliably (unterminated quotes, control
 * characters) are rejected as uninspectable.
 */
object TermuxCommandPolicy {

    sealed interface Verdict {
        /** Safe to execute without confirmation. */
        data object Allowed : Verdict

        /** Executable only after real user confirmation (ConfirmationGate). */
        data class RequiresConfirmation(val reason: String) : Verdict

        /** Never executable through the assistant. */
        data class Rejected(val reason: String) : Verdict
    }

    sealed interface LexResult {
        data class Tokens(val tokens: List<String>) : LexResult
        data class OperatorsFound(val reason: String) : LexResult
        data class Uninspectable(val reason: String) : LexResult
    }

    const val MAX_COMMAND_LENGTH = 8192

    /** Executables rejected outright (destructive / privilege); confirmation never suffices. */
    private val DESTRUCTIVE = setOf(
        "rm", "rmdir", "shred", "dd", "wipe", "truncate",
        "chmod", "chown", "chroot", "mount", "umount",
        "reboot", "shutdown", "halt", "poweroff"
    )

    /** Wrappers that hide/replace the real executable — always rejected. */
    private val WRAPPERS = setOf(
        "env", "timeout", "nice", "nohup", "xargs", "ionice", "stdbuf",
        "sudo", "su", "doas", "busybox", "eval", "exec",
        // Round 2: these also run an arbitrary program named by later args.
        "command", "builtin", "setsid", "script", "watch", "parallel",
        "bash", "sh", "zsh", "dash", "ash", "ksh"
    )

    /** Require confirmation (interpreter/privilege-adjacent/writing operations). */
    private val SENSITIVE = setOf(
        "mv", "ln", "tee", "install",
        "kill", "killall", "pkill",
        "apt", "apt-get", "pkg", "pip", "pip2", "pip3", "npm", "yarn", "pnpm", "gem", "cargo",
        "curl", "wget",
        "python", "python2", "python3", "node", "deno", "ruby", "perl", "php", "lua",
        // Round 2: awk can execute via system()/getline; build tools run
        // arbitrary recipes from project files; cp/rsync overwrite files.
        "awk", "gawk", "mawk", "nawk",
        "make", "gmake", "cmake", "ninja", "gradle", "mvn", "ant", "bazel",
        "cp", "rsync",
        "tar", "unzip", "gunzip", "7z", "7za",
        // Round 3 (P1-1): compressors delete originals; scp/ssh move data and
        // open connections; env dumpers disclose variables (the $-expansion
        // route is closed, these are the builtin route); remaining
        // interpreters execute scripts; Android tooling mutates device state
        // or injects input outside the confirmation-fingerprinted tools.
        "gzip", "bzip2", "xz",
        "scp", "ssh", "sftp",
        "printenv", "export", "set", "declare",
        "tclsh", "bun", "wish", "expect",
        "pm", "am", "settings", "cmd", "input"
    )

    /**
     * Round 3: the ONLY bare executables allowed to run without confirmation.
     * Stdout-only/read-only utilities with no file-mutation, network, env or
     * code-execution capability. find/sed appear here but only *after* their
     * mutating forms have been rejected/gated above. Everything else —
     * including unlisted interpreters — falls to the fail-closed default.
     */
    private val SAFE_READONLY = setOf(
        "ls", "pwd", "df", "du", "echo", "printf", "cat", "head", "tail",
        "grep", "egrep", "fgrep", "find", "sed",
        "whoami", "id", "date", "hostname", "uname", "arch", "uptime", "free", "ps",
        "wc", "stat", "file", "readlink", "realpath", "basename", "dirname",
        "true", "false", "test", "[", "seq", "sleep", "tty", "which", "type",
        "sort", "uniq", "cut", "tr", "rev", "tac", "nl", "fold", "comm", "cmp", "diff",
        "md5sum", "sha1sum", "sha256sum", "sha512sum", "cksum", "sum",
        "hexdump", "xxd", "od", "strings", "base64", "zcat", "bzcat", "xzcat"
    )

    /** git subcommands that do not mutate working tree/history/remote. */
    private val GIT_READONLY = setOf(
        "status", "log", "diff", "show", "branch", "remote", "rev-parse", "blame", "stash" // stash list handled below
    )

    fun classify(command: String): Verdict {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return Verdict.Rejected("Command cannot be empty.")
        if (trimmed.length > MAX_COMMAND_LENGTH) {
            return Verdict.Rejected("Command exceeds the maximum allowed length.")
        }
        if (trimmed.any { it.isISOControl() && it != '\t' }) {
            return Verdict.Rejected("Control characters and multiline commands are not allowed.")
        }

        val tokens = when (val lexed = tokenize(trimmed)) {
            is LexResult.Tokens -> lexed.tokens
            is LexResult.OperatorsFound -> return Verdict.Rejected(lexed.reason)
            is LexResult.Uninspectable -> return Verdict.Rejected(lexed.reason)
        }
        if (tokens.isEmpty()) return Verdict.Rejected("Command cannot be empty.")

        // Environment-variable prefix (FOO=bar cmd …) hides the real environment.
        val first = tokens.first()
        if (ENV_PREFIX.matches(first)) {
            return Verdict.Rejected(
                "Environment-variable prefixes are not allowed; run the plain command instead."
            )
        }
        if (first.startsWith("$")) {
            return Verdict.Rejected("Commands starting with a variable expansion are not inspectable.")
        }

        val executablePath = first
        val executable = executablePath.substringAfterLast('/').lowercase()
        if (executable.isBlank()) return Verdict.Rejected("Invalid executable.")

        if (executable in WRAPPERS) {
            return Verdict.Rejected(
                "Wrapper/interpreter commands ('$executable') are not allowed because the real executable cannot be inspected. Run the underlying command directly."
            )
        }
        if (executable in DESTRUCTIVE || executable.startsWith("mkfs") || executable.startsWith("termux-reset")) {
            return Verdict.Rejected("Blocked potentially destructive command: '$executable'.")
        }

        // find mutating flags
        if (executable == "find" && tokens.any { it == "-delete" || it == "-exec" || it == "-execdir" || it == "-ok" || it == "-okdir" }) {
            return Verdict.Rejected("find with -delete/-exec is blocked as destructive/indirect execution.")
        }
        // Round 3: find can also WRITE files via -fprintf/-fls redirection.
        if (executable == "find" && tokens.any { it == "-fprintf" || it == "-fls" }) {
            return Verdict.RequiresConfirmation("find -fprintf/-fls writes output to a file, which can overwrite data.")
        }
        // sed -i writes files in place; also catch --in-place, clustered
        // short flags containing i (e.g. -ni), and w/e script commands
        // (write-to-file / execute-shell) which hide inside the script arg.
        if (executable == "sed") {
            val inPlace = tokens.any {
                it == "--in-place" || it.startsWith("--in-place=") ||
                    it.startsWith("-i") || Regex("^-([A-Za-z]*i[A-Za-z]*)\$").matches(it)
            }
            if (inPlace) {
                return Verdict.RequiresConfirmation("sed in-place editing modifies files.")
            }
            if (tokens.any { sedScriptMayWriteOrExecute(it) }) {
                return Verdict.RequiresConfirmation(
                    "sed script contains write/execute (w/e) commands that run outside the inspected command."
                )
            }
        }
        // git: read-only subcommands allowed, mutations require confirmation
        if (executable == "git") {
            val sub = tokens.getOrNull(1)?.lowercase() ?: return Verdict.Rejected("git command needs a subcommand.")
            val isReadOnly = sub in GIT_READONLY && !(sub == "stash" && tokens.getOrNull(2) == "push")
            val destructiveGit = sub == "reset" && tokens.getOrNull(2) == "--hard"
            val destructiveClean = sub == "clean" && tokens.any { it.startsWith("-f") || it == "--force" }
            if (destructiveGit || destructiveClean) {
                return Verdict.Rejected("Destructive git operation ('git $sub') is blocked.")
            }
            return if (isReadOnly) Verdict.Allowed
            else Verdict.RequiresConfirmation("git $sub can modify the repository.")
        }

        // sort is allowlisted for stdout use, but its -o option overwrites files.
        if (executable == "sort" && tokens.any {
                it.startsWith("-") && !it.startsWith("--") && it.length > 1 && it.drop(1).contains('o')
            }) {
            return Verdict.RequiresConfirmation("sort -o writes/overwrites an output file.")
        }

        if (executable in SENSITIVE) {
            return Verdict.RequiresConfirmation("'$executable' can modify state or execute code.")
        }

        // Path-qualified executables (./script, ~/bin/x, /abs/path): code execution.
        if (executablePath.contains('/')) {
            return Verdict.RequiresConfirmation("Running '$executablePath' executes a local program.")
        }

        // Round 3 fail-closed default: unrecognized bare executables never
        // run unrestricted. Only SAFE_READONLY commands execute directly.
        if (executable in SAFE_READONLY) return Verdict.Allowed
        return Verdict.RequiresConfirmation(
            "Unknown command '$executable' requires confirmation before execution " +
                "(only explicitly approved read-only commands run automatically)."
        )
    }

    /**
     * Heuristic sed script inspection: true when any ';'-separated segment,
     * after an optional address (digits/commas/$/ /regex/), starts with the
     * `w` (write file) or `e` (execute shell command) command letter, or a
     * substitution carries the `w` flag. False positives only ever *gate*.
     */
    private fun sedScriptMayWriteOrExecute(token: String): Boolean {
        val substitutionWrite = Regex("s/.*/w(\\s|\$)").containsMatchIn(token)
        if (substitutionWrite) return true
        for (rawSegment in token.split(';')) {
            var rest = rawSegment.trimStart()
            if (rest.startsWith("s/")) continue // substitution: 'w' flag handled above
            var i = 0
            while (i < rest.length && (rest[i].isDigit() || rest[i] == ',' || rest[i] == '$' || rest[i] == ' ')) i++
            if (i < rest.length && rest[i] == '/') {
                val end = rest.indexOf('/', i + 1)
                if (end >= 0) i = end + 1
            }
            rest = rest.substring(i.coerceAtMost(rest.length)).trimStart()
            if (rest == "e" || rest.startsWith("e ") || rest == "w" || rest.startsWith("w ")) {
                return true
            }
        }
        return false
    }

    private val ENV_PREFIX = Regex("^[A-Za-z_][A-Za-z0-9_]*=.*")

    /**
     * Shell-ish lexer honoring single/double quotes and backslash escapes.
     * Returns OperatorsFound for unquoted ; | & > < ` $( ${ ( ) { } and
     * newlines; Uninspectable for unterminated quotes/dangling escapes.
     */
    fun tokenize(input: String): LexResult {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var hasCurrent = false
        var i = 0
        var state = 0 // 0 unquoted, 1 single-quoted, 2 double-quoted

        fun flush() {
            if (hasCurrent) {
                tokens.add(current.toString())
                current.clear()
                hasCurrent = false
            }
        }

        while (i < input.length) {
            val c = input[i]
            when (state) {
                0 -> when {
                    c == ' ' || c == '\t' -> flush()
                    c == '\n' || c == '\r' -> return LexResult.OperatorsFound(
                        "Multiline/chained commands are not allowed; run a single simple command."
                    )
                    c == ';' || c == '|' || c == '&' || c == '>' || c == '<' ||
                        c == '(' || c == ')' || c == '{' || c == '}' ->
                        return LexResult.OperatorsFound(
                            "Shell chaining, redirection and subshells are not allowed; run a single simple command."
                        )
                    c == '`' -> return LexResult.OperatorsFound(
                        "Command substitution (backticks) is not allowed."
                    )
                    c == '$' -> return LexResult.OperatorsFound(
                        "Dollar expansion is not allowed: bare variables and field-splitting (for example IFS) cannot be inspected safely. Use single quotes for literal text."
                    )
                    c == '\'' -> { state = 1; hasCurrent = true }
                    c == '"' -> { state = 2; hasCurrent = true }
                    c == '\\' -> {
                        if (i + 1 >= input.length) return LexResult.Uninspectable("Dangling escape at end of command.")
                        current.append(input[i + 1]); hasCurrent = true; i++
                    }
                    else -> { current.append(c); hasCurrent = true }
                }
                1 -> when {
                    c == '\'' -> state = 0
                    else -> current.append(c)
                }
                else -> when {
                    c == '"' -> state = 0
                    c == '`' -> return LexResult.OperatorsFound("Command substitution (backticks) is not allowed.")
                    c == '$' -> return LexResult.OperatorsFound(
                        "Dollar expansion is not allowed: bare variables and field-splitting (for example IFS) cannot be inspected safely. Use single quotes for literal text."
                    )
                    c == '\\' -> {
                        if (i + 1 >= input.length) return LexResult.Uninspectable("Dangling escape at end of command.")
                        val next = input[i + 1]
                        // In double quotes backslash only escapes " \ $ ` — keep it simple/safe:
                        if (next == '"' || next == '\\' || next == '$' || next == '`') {
                            current.append(next); i++
                        } else {
                            current.append('\\')
                        }
                    }
                    else -> current.append(c)
                }
            }
            i++
        }
        if (state != 0) return LexResult.Uninspectable("Unterminated quote — command cannot be inspected safely.")
        flush()
        return LexResult.Tokens(tokens)
    }
}
