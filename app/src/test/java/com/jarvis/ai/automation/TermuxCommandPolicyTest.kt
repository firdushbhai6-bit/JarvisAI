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

    // ---- Round 2 FIX 2: verified bypass regressions ----

    @Test
    fun `bare dollar expansion and IFS field splitting are rejected`() {
        rejected("echo \$HOME")                    // env disclosure
        rejected("echo \"\$HOME\"")                // double quotes still expand in bash
        rejected("rm\$IFSfile.txt")                // AUDIT BYPASS: field-split into `rm file.txt`
        rejected("cat\$IFS/etc/passwd")            // AUDIT BYPASS variant
        rejected("echo \$1")
        rejected("ls \$HOME")
    }

    @Test
    fun `literal dollar via single quotes or escaping still works`() {
        allowed("echo '\$HOME'")
        allowed("echo \\\$HOME")
        allowed("echo 'price is \$5'")
    }

    @Test
    fun `command and builtin wrappers cannot invoke blocked executables`() {
        rejected("command rm file.txt")           // AUDIT BYPASS
        rejected("command chmod 777 file")
        rejected("builtin cd /tmp")
        rejected("setsid rm file.txt")
        rejected("script -qec id /dev/null")
        rejected("watch rm file.txt")
    }

    @Test
    fun `build tools require confirmation because recipes execute arbitrary code`() {
        needsConfirmation("make")
        needsConfirmation("make -j4 release")
        needsConfirmation("cmake --build build")
        needsConfirmation("ninja")
        needsConfirmation("gradle assembleDebug")
        needsConfirmation("mvn package")
    }

    @Test
    fun `awk execution escape requires confirmation`() {
        needsConfirmation("awk 'BEGIN{print}' notes.txt")   // AUDIT BYPASS: awk system()
        needsConfirmation("gawk '{print}' notes.txt")
        needsConfirmation("mawk '{print}' notes.txt")
    }

    @Test
    fun `sed in-place variants and script write-execute commands are gated, plain sed still works`() {
        needsConfirmation("sed --in-place -e 's/a/b/' file.txt")  // AUDIT BYPASS
        needsConfirmation("sed --in-place=.bak 's/a/b/' file.txt")
        needsConfirmation("sed -ni '1p' file.txt")                // AUDIT BYPASS: clustered -ni
        needsConfirmation("sed -n '1,5w out.txt' in.txt")
        needsConfirmation("sed 'e echo hi' in.txt")
        allowed("sed -n '1p' notes.txt")
        allowed("sed 's/foo/bar/' notes.txt")
    }

    @Test
    fun `cp truncate and rsync destruction routes are handled`() {
        needsConfirmation("cp a.txt b.txt")        // silent overwrite: gated
        rejected("truncate -s 0 victim.txt")       // AUDIT BYPASS: zeroing == rm
        needsConfirmation("rsync -a src/ dst/")
        needsConfirmation("rsync -a --delete src/ dst/")
    }


    // ---- Round 3 (P1-1): default-allow long tail ----

    @Test
    fun `compressors that delete originals require confirmation`() {
        needsConfirmation("gzip notes.txt")            // replaces file, deletes original
        needsConfirmation("gzip -d notes.txt.gz")
        needsConfirmation("bzip2 notes.txt")
        needsConfirmation("xz notes.txt")
        // Stdout-only decompressors stay friction-free:
        allowed("zcat notes.txt.gz")
        allowed("bzcat notes.txt.bz2")
        allowed("xzcat notes.txt.xz")
    }

    @Test
    fun `find file-writing actions require confirmation`() {
        needsConfirmation("find . -fprintf out.txt %p")
        needsConfirmation("find . -fls out.txt")
        allowed("find . -name '*.kt'")
        rejected("find . -delete") // existing outright rejection preserved
    }

    @Test
    fun `network file-transfer and shell tools require confirmation`() {
        needsConfirmation("scp notes.txt remote:/tmp/")
        needsConfirmation("ssh user@examplehost")
        needsConfirmation("sftp user@examplehost")
    }

    @Test
    fun `environment disclosure commands require confirmation`() {
        needsConfirmation("printenv")
        needsConfirmation("export FOO=bar")
        needsConfirmation("set")
        needsConfirmation("declare -x")
    }

    @Test
    fun `unlisted interpreters are gated by name and by default posture`() {
        needsConfirmation("tclsh script.tcl")
        needsConfirmation("bun run dev")
        needsConfirmation("wish script.tcl")
        needsConfirmation("expect script.exp")
        // Not named anywhere: the fail-closed default must still gate it.
        needsConfirmation("guile script.scm")
    }

    @Test
    fun `android mutation and input-injection tools require confirmation`() {
        needsConfirmation("settings put global airplane_mode_on 1")
        needsConfirmation("pm uninstall com.example.app")
        needsConfirmation("am start -a android.intent.action.VIEW")
        needsConfirmation("input tap 100 200")
        needsConfirmation("cmd clipboard set -t text hello")
    }

    @Test
    fun `unknown executables are gated not silently allowed`() {
        needsConfirmation("frobnicate --fast")
        needsConfirmation("history")
        needsConfirmation("getprop ro.product.model")
        needsConfirmation("logcat -d")
    }

    @Test
    fun `explicitly approved safe commands still run without confirmation`() {
        allowed("wc -l notes.txt")
        allowed("sort notes.txt")
        needsConfirmation("sort -o out.txt notes.txt") // -o overwrites files
        allowed("printf hi")
        allowed("uname -a")
        allowed("true")
        allowed("test -f notes.txt")
        allowed("tail -5 app.log")
        allowed("sha256sum notes.txt")
    }

}
