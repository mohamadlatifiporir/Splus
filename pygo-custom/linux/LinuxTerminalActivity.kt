package ir.latifipor.raspberrypy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.security.MessageDigest
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

class LinuxTerminalActivity : ComponentActivity() {
    private val lines = mutableStateListOf<String>()
    private var process: Process? = null
    private var writer: java.io.BufferedWriter? = null
    private val mirror = "https://package-mirror.liara.ir/repository/pypi/simple"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(24, 16, 29)
        window.navigationBarColor = android.graphics.Color.rgb(24, 16, 29)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFD0BCFF),
                secondary = Color(0xFFCCC2DC),
                background = Color(0xFF18121F),
                surface = Color(0xFF211A29)
            )) {
                var command by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxSize().background(Color(0xFF18121F)).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("PyGo Linux", fontSize = 21.sp, color = Color.White)
                            Text("Debian · PRoot · ARM64", fontSize = 12.sp, color = Color(0xFFBDB3C8))
                        }
                        Button(onClick = { if (!busy) { busy = true; lifecycleScope.launch { try { startLinux(); busy = false } catch (e: Throwable) { append("ERROR: " + (e.message ?: e.javaClass.simpleName)); busy = false } } } }, enabled = !busy) {
                            Text(if (busy) "در حال آماده‌سازی…" else "راه‌اندازی")
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF100C14), RoundedCornerShape(18.dp)).padding(12.dp)) {
                        items(lines) { line -> Text(line, color = if (line.startsWith("ERROR")) Color(0xFFFF8A80) else Color(0xFFE7DFF0), fontSize = 12.sp, lineHeight = 18.sp) }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(value = command, onValueChange = { command = it }, modifier = Modifier.weight(1f).background(Color(0xFF2C2335), RoundedCornerShape(16.dp)).padding(14.dp), textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp), singleLine = true, decorationBox = { inner -> Box { if (command.isEmpty()) Text("دستور لینوکس…", color = Color.Gray); inner() } })
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { val c = command; command = ""; send(c) }, enabled = process?.isAlive == true && command.isNotBlank()) { Text("اجرا") }
                    }
                    Text("pip از میرور لیارا استفاده می‌کند", color = Color(0xFFBDB3C8), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        append("برای شروع، «راه‌اندازی» را بزن.")
    }

    private fun append(s: String) { runOnUiThread { lines.add(s); if (lines.size > 3000) lines.removeAt(0) } }

    private suspend fun startLinux() = withContext(Dispatchers.IO) {
        val root = File(filesDir, "linux/debian")
        val proot = File(filesDir, "linux/proot")
        if (!proot.exists()) {
            check(android.os.Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) { "نسخهٔ فعلی محیط لینوکس فقط برای ARM64 آماده شده است." }
            assets.open("proot/aarch64").use { input ->
                proot.parentFile?.mkdirs()
                FileOutputStream(proot).use { input.copyTo(it) }
            }
            proot.setExecutable(true)
        }
        if (!File(root, "bin/bash").exists()) {
            append("دانلود Debian… (بار اول ممکن است چند دقیقه طول بکشد)")
            val archive = File(filesDir, "linux/debian-rootfs.tar.gz")
            archive.parentFile?.mkdirs()
            URL("https://raw.githubusercontent.com/TermuxPRoot/root.images/master/debian.aarch64.stable.tar.gz").openStream().use { input ->
                FileOutputStream(archive).use { output ->
                    val buffer = ByteArray(128 * 1024); var count: Int; var total = 0L
                    while (input.read(buffer).also { count = it } >= 0) { output.write(buffer, 0, count); total += count; if (total % (8L * 1024 * 1024) < 131072) append("دریافت: ${total / (1024 * 1024)} MB") }
                }
            }
            val expected = "eb6ea1bb9bb48320b11f39eaeaef31c970722792a1c4d13a65b858d7c7a225a9b46d99118c1f76f8269ce11ef780a3001d560f8533968527c5259951d4ad6568"
            val md = MessageDigest.getInstance("SHA-512")
            archive.inputStream().use { stream ->
                val buffer = ByteArray(128 * 1024)
                while (true) { val n = stream.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
            }
            val digest = md.digest().joinToString("") { "%02x".format(it) }
            check(digest == expected) { "اعتبارسنجی فایل Debian ناموفق بود" }
            append("استخراج Debian…")
            root.mkdirs()
            TarArchiveInputStream(GzipCompressorInputStream(archive.inputStream())).use { tar ->
                var entry = tar.nextTarEntry
                val base = root.canonicalPath + File.separator
                while (entry != null) {
                    val out = File(root, entry.name).canonicalFile
                    check(out.path == root.canonicalPath || out.path.startsWith(base)) { "مسیر نامعتبر در آرشیو" }
                    when {
                        entry.isDirectory -> out.mkdirs()
                        entry.isSymbolicLink -> { out.parentFile?.mkdirs(); try { Os.symlink(entry.linkName, out.absolutePath) } catch (_: Throwable) {} }
                        entry.isFile -> { out.parentFile?.mkdirs(); FileOutputStream(out).use { tar.copyTo(it) }; out.setExecutable(entry.mode and 73 != 0) }
                    }
                    entry = tar.nextTarEntry
                }
            }
            archive.delete()
            File(root, "etc/pip.conf").apply {
                parentFile?.mkdirs()
                writeText(
                    "[global]\n" +
                    "index-url = $mirror\n" +
                    "extra-index-url = https://pypi.org/simple\n" +
                    "timeout = 45\n" +
                    "retries = 3\n" +
                    "prefer-binary = true\n"
                )
            }
            File(root, "root/.bashrc").apply {
                parentFile?.mkdirs()
                appendText(
                    "\nexport PIP_INDEX_URL='$mirror'\n" +
                    "export PIP_EXTRA_INDEX_URL='https://pypi.org/simple'\n" +
                    "export PIP_DEFAULT_TIMEOUT=45\n" +
                    "export PIP_RETRIES=3\n"
                )
            }
            File(root, "root/.bash_profile").apply {
                writeText(
                    "if [ -f ~/.bashrc ]; then . ~/.bashrc; fi\n" +
                    "if [ -f /root/pygo-venv/bin/activate ]; then . /root/pygo-venv/bin/activate; fi\n"
                )
            }
        }
        val appFiles = filesDir.absolutePath
        val command = listOf(
            proot.absolutePath, "--link2symlink", "-0", "-r", root.absolutePath,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "$appFiles:/mnt/pygo", "-w", "/root",
            "/usr/bin/env", "-i", "HOME=/root", "TERM=xterm-256color",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "PIP_INDEX_URL=$mirror", "PIP_DEFAULT_TIMEOUT=30", "/bin/bash", "-l"
        )
        process = ProcessBuilder(command).redirectErrorStream(true).start()
        writer = process!!.outputStream.bufferedWriter()
        append("Debian ARM64 اجرا شد؛ در حال آماده‌سازی ابزارهای توسعه و Python…")
        val setupMarker = File(root, "root/.pygo-setup-complete")
        if (!setupMarker.exists()) {
            val bootstrap = """
                export DEBIAN_FRONTEND=noninteractive
                export PIP_INDEX_URL='$mirror'
                export PIP_EXTRA_INDEX_URL='https://pypi.org/simple'
                apt-get update &&
                apt-get install -y --no-install-recommends ca-certificates python3 python3-venv python3-pip python3-dev build-essential git curl wget pkg-config libffi-dev libssl-dev &&
                python3 -m venv /root/pygo-venv &&
                /root/pygo-venv/bin/python -m pip install --upgrade pip setuptools wheel &&
                touch /root/.pygo-setup-complete &&
                echo 'PYGO_LINUX_READY: Python, pip, venv, Git, compiler and development headers installed.' ||
                echo 'PYGO_LINUX_SETUP_FAILED: check apt/pip output above and retry setup manually.'
            """.trimIndent()
            writer?.apply { write(bootstrap); newLine(); flush() }
        } else {
            append("محیط لینوکس آماده است؛ Python و pip در دسترس‌اند.")
        }
        Thread {
            process?.inputStream?.bufferedReader()?.useLines { seq -> seq.forEach { append(it) } }
        }.start()
    }

    private fun send(value: String) {
        try { writer?.apply { write(value); newLine(); flush() } } catch (e: Throwable) { append("ERROR: " + e.message) }
    }

    override fun onDestroy() {
        try { writer?.close() } catch (_: Throwable) {}
        super.onDestroy()
    }
}
