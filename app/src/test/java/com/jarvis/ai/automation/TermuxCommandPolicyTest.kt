package com.jarvis.ai.automation

import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxCommandPolicyTest {

    private fun verdict(cmd: String) = TermuxCommandPolicy.classify(cmd)
    private fun rejected(cmd: String) =
        assertTrue("expected Rejected for: $cmd -> ${verdict(cmd)}", verdict(cmd) is TermuxCommandPolicy.Verdict.Rejected)
    private fun allowed(cmd: String) =
        assertTrue("expected Allowed for: $cmd -> ${verdict(cmd)}", verdict(cmd) is TermuxCommandPolicy.Verdict.Allowed)
    private fun needsConfirmation(cmd: String) =
        assertTrue(
            "expected RequiresConfirmation for: $cmd -> ${verdict(cmd)}",
            verdict(cmd) is TermuxCommandPolicy.Verdict.RequiresConfirmation
        )

    // ---- Required bypass tests ----

    @Test
    fun `quoted dangerous commands are rejected`() {
        rejected("\"rm\" -rf /data/local/tmp/x")
        rejected("'rm' file.txt")
        rejected("/usr/bin/rm file.txt")
        rejected("./rm file.txt")
    }

    @Test
    fun `environment variable and wrapper bypasses are rejected`() {
        rejected("FOO=bar rm file.txt")
        rejected("env rm file.txt")
        rejected("timeout 10 rm file.txt")
        rejected("nice rm file.txt")
        rejected("nohup rm file.txt")
        rejected("xargs rm")
        rejected("sudo apt update")
        rejected("bash -c 'ls'")
        rejected("sh -c ls")
        rejected("eval ls")
    }

    @Test
    fun `chained dangerous commands are rejected`() {
        rejected("ls; rm file.txt")
        rejected("ls && rm file.txt")
        rejected("ls | head")
        rejected("cat file > out.txt")
        rejected("echo hi >> file.txt")
        rejected("ls || echo failed")
        rejected("echo \$(rm file.txt)")
        rejected("echo `id`")
        rejected("cat \${HOME}/file")
    }

    @Test
    fun `uninspectable commands are rejected`() {
        rejected("echo 'unterminated")
        rejected("echo \"unterminated")
        rejected("\$CMD args")
        rejected("ls\necho hi")
    }

    @Test
    fun `destructive executables are rejected outright`() {
        rejected("rm -rf storage")
        rejected("dd if=/dev/zero of=/dev/block/x")
        rejected("shred secret.txt")
        rejected("mkfs.ext4 /dev/block/x")
        rejected("reboot")
        rejected("git reset --hard HEAD")
        rejected("find . -delete")
        rejected("find . -exec rm {} \\;")
    }

    // ---- Legitimate functionality preserved ----

    @Test
    fun `safe read-only commands remain functional`() {
        allowed("ls -la")
        allowed("pwd")
        allowed("df -h")
        allowed("du -sh .")
        allowed("echo hello world")
        allowed("cat notes.txt")
        allowed("head -20 file.log")
        allowed("grep -r TODO src")
        allowed("find . -name '*.kt'")
        allowed("git status")
        allowed("git log --oneline -5")
        allowed("whoami")
        allowed("date")
    }

    @Test
    fun `quoted operators are literal arguments not chaining`() {
        allowed("echo \"a; rm x\"")
        allowed("echo 'a | b'")
        allowed("grep \"a|b\" file.txt")
    }

    @Test
    fun `sensitive commands require confirmation not outright rejection`() {
        needsConfirmation("mv old.txt new.txt")
        needsConfirmation("python3 script.py")
        needsConfirmation("pip install requests")
        needsConfirmation("apt update")
        needsConfirmation("curl https://example.com/file")
        needsConfirmation("kill 1234")
        needsConfirmation("git push origin main")
        needsConfirmation("./my_tool.sh")
    }

    @Test
    fun `chmod is never silently allowed`() {
        val v = verdict("chmod 777 /data/data/com.termux/files/home/x")
        assertTrue(v is TermuxCommandPolicy.Verdict.RequiresConfirmation || v is TermuxCommandPolicy.Verdict.Rejected)
    }
}
