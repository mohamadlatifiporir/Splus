package ir.latifipor.raspberrypy

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedWriter
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import android.system.ErrnoException
import android.system.OsConstants

internal object PyGoLinuxRuntime {
    private data class RootfsConfig(
        val abi: String,
        val fileName: String,
        val size: Long,
        val sha512: String,
        val loaderPaths: List<String>
    )

    private data class SymbolicLinkRecord(val archivePath: String, val rawTarget: String)
    private data class SymbolicLinkOutput(val physicalPath: String, val rawTarget: String)
    private data class HardLinkOutput(val physicalPath: String, val targetPath: String, val mode: Int)

    private const val PYPI_INDEX = "https://pypi.org/simple"
    private const val EXTRACTION_VERSION = "extract-v6"

    private val PIP_WRAPPER_SOURCE = """
        import os
        import subprocess
        import sys

        args = sys.argv[1:]

        def run(index=None):
            command = [sys.executable, "-m", "pip", *args]
            if index:
                command.extend(["--index-url", index])
            return subprocess.run(command).returncode

        if not args or args[0] != "install":
            raise SystemExit(run())

        explicit_index = any(
            arg in ("-i", "--index-url", "--extra-index-url", "--no-index")
            or arg.startswith("--index-url=")
            or arg.startswith("--extra-index-url=")
            or (arg.startswith("-i") and not arg.startswith("--"))
            for arg in args
        )
        if explicit_index:
            raise SystemExit(run())

        os.environ.setdefault("PIP_DEFAULT_TIMEOUT", "20")
        os.environ.setdefault("PIP_RETRIES", "1")
        indexes = (
            "https://pypi.org/simple",
            "https://mirror-pypi.runflare.com/simple",
            "https://mirror2.chabokan.net/pypi/simple/",
            "https://package-mirror.liara.ir/repository/pypi/simple",
        )
        last_code = 1
        for index in indexes:
            print("\\n[PyGo pip] Trying index: " + index, flush=True)
            last_code = run(index)
            if last_code == 0:
                raise SystemExit(0)
            print("[PyGo pip] Index failed; trying the next source.", flush=True)
        raise SystemExit(last_code)
    """.trimIndent()

    private val rootfsProfiles = mapOf(
        "arm64-v8a" to RootfsConfig(
            "arm64-v8a", "debian.aarch64.stable.tar.gz", 96810656L,
            "eb6ea1bb9bb48320b11f39eaeaef31c970722792a1c4d13a65b858d7c7a225a9b46d99118c1f76f8269ce11ef780a3001d560f8533968527c5259951d4ad6568",
            listOf("lib/ld-linux-aarch64.so.1", "lib64/ld-linux-aarch64.so.1",
                "usr/lib/ld-linux-aarch64.so.1", "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1")
        ),
        "armeabi-v7a" to RootfsConfig(
            "armeabi-v7a", "debian.armv7l.stable.tar.gz", 65347649L,
            "5789c9992a7263d8d64f3624b20b76c15407b9abbedac70fa10d8c6c8a5b45890b55b0884ea0e1ef154fc2f9e1677aa4fde3e9671362f3c521fc5465c55a8614",
            listOf("lib/ld-linux-armhf.so.3", "lib/ld-linux.so.3", "lib/ld-linux.so.2",
                "lib/arm-linux-gnueabihf/ld-linux-armhf.so.3")
        )
    )

    private val ui = Handler(Looper.getMainLooper())
    val lines = mutableStateListOf<String>()
    @Volatile var process: Process? = null
        private set
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var queuedPackage: String? = null
    @Volatile var preparing = false
        private set
    var shellReady by mutableStateOf(false)
        private set
    var pythonReady by mutableStateOf(false)
        private set
    var packageInstalling by mutableStateOf(false)
        private set
    var requestedPackageLabel by mutableStateOf("rubpy")
        private set
    var downloadProgress by mutableFloatStateOf(0f)
        private set
    var pipProgress by mutableFloatStateOf(0f)
        private set
    var pipProgressKnown by mutableStateOf(false)
        private set
    var pipProgressLabel by mutableStateOf("")
        private set

    private fun selectRootfsConfig(): RootfsConfig {
        for (abi in Build.SUPPORTED_ABIS) {
            rootfsProfiles[abi]?.let { return it }
        }
        throw IOException(
            "این گوشی در حال حاضر ریشهٔ Debian آماده ندارد. معماری‌های پشتیبانی‌شده: ARM64 و ARMv7. ABI دستگاه: " +
                Build.SUPPORTED_ABIS.joinToString()
        )
    }

    private fun rootfsUrls(config: RootfsConfig): List<String> {
        val raw = "https://raw.githubusercontent.com/TermuxPRoot/root.images/master/" + config.fileName
        val release = "https://github.com/mohamadlatifiporir/Splus/releases/download/pygo-linux-rootfs-v1/" + config.fileName
        return listOf(
            release, "https://ghfast.top/" + release, "https://ghproxy.net/" + release,
            "https://gh-proxy.com/" + release, raw,
            "https://ghfast.top/" + raw, "https://ghproxy.net/" + raw
        )
    }

    fun log(s: String) {
        ui.post { lines.add(s); if (lines.size > 4000) repeat(minOf(500, lines.size)) { lines.removeAt(0) } }
    }

    @Synchronized fun send(s: String) {
        try { writer?.write(s); writer?.newLine(); writer?.flush() }
        catch (e: Throwable) { log("ERROR: " + (e.message ?: e.javaClass.simpleName)) }
    }

    suspend fun start(context: Context) = withContext(Dispatchers.IO) {
        if (process?.isAlive == true) {
            log("محیط Debian از قبل فعال است.")
            return@withContext
        }
        check(!preparing) { "آماده‌سازی لینوکس در حال انجام است." }
        preparing = true
        shellReady = false
        pythonReady = false
        packageInstalling = false
        try {
            val config = selectRootfsConfig()
            val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
            check(proot.isFile && proot.canExecute()) {
                "فایل اجرایی PRoot برای معماری " + config.abi + " داخل nativeLibraryDir پیدا نشد."
            }

            val versionProbe = ProcessBuilder(proot.absolutePath, "--version").redirectErrorStream(true).apply {
                environment().remove("LD_PRELOAD")
                environment().remove("LD_AUDIT")
            }.start()
            val versionOutput = versionProbe.inputStream.bufferedReader().use { it.readText() }
            val versionExit = versionProbe.waitFor()
            check(versionExit == 0) { "آزمون اجرای PRoot شکست خورد (exit=" + versionExit + "): " + versionOutput }
            log("PRoot قابل اجراست: " + versionOutput.trim())
            log("معماری انتخاب‌شده Debian: " + config.abi)

            val dir = File(context.filesDir, "linux")
            if (!dir.exists() && !dir.mkdirs()) throw IOException("ساخت پوشه Linux ناموفق بود.")
            val root = File(dir, "debian-" + config.abi)
            val marker = File(root, ".pygo-rootfs-verified")
            val markerValue = config.sha512 + ":" + EXTRACTION_VERSION + ":" + config.abi
            val installed = try {
                val env = resolveInstalledPath(root, "usr/bin/env")
                val bash = resolveInstalledPath(root, "bin/bash")
                val hasLoader = config.loaderPaths.any { resolveInstalledPath(root, it).isFile }
                marker.isFile && marker.readText().trim() == markerValue &&
                    env.isFile && env.canExecute() && bash.isFile && bash.canExecute() && hasLoader
            } catch (_: Throwable) { false }

            if (!installed) {
                val archive = File(dir, config.fileName)
                download(archive, config)
                val temp = File(dir, "debian.extracting-" + config.abi)
                if (existsNoFollow(temp)) deleteTreeNoFollow(temp)
                if (!temp.mkdirs()) throw IOException("ساخت پوشهٔ استخراج Debian ناموفق بود.")
                log("SHA-512 تأیید شد؛ استخراج Debian شروع شد.")
                extract(archive, temp, config)
                File(temp, ".pygo-rootfs-verified").writeText(markerValue)
                if (existsNoFollow(root)) deleteTreeNoFollow(root)
                check(temp.renameTo(root)) { "انتقال Debian استخراج‌شده ناموفق بود." }
                archive.delete()
                log("Debian " + config.abi + " کامل استخراج و اعتبارسنجی شد.")
            } else {
                log("Debian " + config.abi + " نصب‌شده و معتبر است.")
            }

            configure(root)
            val prootTmp = File(context.cacheDir, "pygo-proot-tmp-" + config.abi).apply {
                if (!exists() && !mkdirs()) throw IOException("ساخت پوشه موقت PRoot ناموفق بود: " + absolutePath)
                Os.chmod(absolutePath, 0x1C0)
                check(canRead() && canWrite() && canExecute()) { "پوشه موقت PRoot دسترسی کامل ندارد: " + absolutePath }
            }

            val bashBinary = resolveInstalledPath(root, "bin/bash")
            check(bashBinary.isFile) { "فایل /bin/bash در Debian وجود ندارد." }
            Os.chmod(bashBinary.absolutePath, 0x1ED)
            check(bashBinary.canExecute()) { "مجوز اجرایی Bash پس از استخراج برقرار نیست." }

            val bashInterpreter = ensureExecutableElf(root, config, bashBinary, "/bin/bash")
            log("ELF /bin/bash → " + bashInterpreter)

            val rootTmp = resolveInstalledPath(root, "tmp")
            if (!rootTmp.exists() && !rootTmp.mkdirs()) throw IOException("ساخت /tmp داخل Debian ناموفق بود.")
            try { Os.chmod(rootTmp.absolutePath, 0x3FF) } catch (_: Throwable) {}

            fun runProotProbe(arguments: List<String>, marker: String, description: String) {
                fun execute(debug: Boolean): Pair<Int, String> {
                    val command = if (debug) {
                        listOf(proot.absolutePath, "--verbose=9") + arguments.drop(1)
                    } else arguments
                    val builder = ProcessBuilder(command).redirectErrorStream(true)
                    builder.environment().remove("LD_PRELOAD")
                    builder.environment().remove("LD_AUDIT")
                    builder.environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
                    builder.environment()["TMPDIR"] = prootTmp.absolutePath
                    builder.environment()["PROOT_NO_SECCOMP"] = "1"
                    val child = builder.start()
                    val output = child.inputStream.bufferedReader().use { it.readText() }
                    return Pair(child.waitFor(), output)
                }

                val first = execute(false)
                if (first.first == 0 && first.second.contains(marker)) {
                    log(description + " موفق شد.")
                    return
                }
                val diagnostic = execute(true)
                throw IOException(
                    description + " ناموفق شد (exit=" + first.first + ").\n" +
                        "خروجی PRoot:\n" + diagnostic.second.takeLast(12000)
                )
            }

            val baseProbeArgs = listOf(
                proot.absolutePath, "--link2symlink", "-0", "-r", root.absolutePath,
                "-w", "/root", "/bin/bash", "--noprofile", "--norc", "-c",
                "unset PROOT_TMP_DIR; export HOME=/root TMPDIR=/tmp PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; printf PYGO_PROOT_BASE_OK"
            )
            runProotProbe(baseProbeArgs, "PYGO_PROOT_BASE_OK", "آزمون پایه اجرای مستقیم Bash در PRoot")

            val mountProbeArgs = listOf(
                proot.absolutePath, "--link2symlink", "-0", "-r", root.absolutePath,
                "-b", "/dev", "-b", "/proc", "-b", prootTmp.absolutePath + ":/tmp",
                "-w", "/root", "/bin/bash", "--noprofile", "--norc", "-c",
                "unset PROOT_TMP_DIR; export HOME=/root TMPDIR=/tmp PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; printf PYGO_PROOT_MOUNT_OK"
            )
            runProotProbe(mountProbeArgs, "PYGO_PROOT_MOUNT_OK", "آزمون اجرای Bash با اتصال /dev و /proc")

            val sharedStorage = File(dir, "shared-storage")
            val storageMount = resolveInstalledPath(root, "mnt/storage")
            if (!storageMount.exists() && !storageMount.mkdirs()) throw IOException("ساخت مسیر /mnt/storage داخل Debian ناموفق بود.")

            val args = mutableListOf(
                proot.absolutePath, "--link2symlink", "-0", "-r", root.absolutePath,
                "-b", "/dev", "-b", "/proc",
                "-b", prootTmp.absolutePath + ":/tmp",
                "-b", context.filesDir.absolutePath + ":/mnt/pygo"
            )
            if (sharedStorage.isDirectory) {
                args.addAll(listOf("-b", sharedStorage.absolutePath + ":/mnt/storage"))
                log("پوشهٔ انتخاب‌شده در Debian با مسیر /mnt/storage متصل شد.")
            }
            args.addAll(listOf(
                "-w", "/root", "/bin/bash", "--noprofile", "--norc"
            ))

            val terminalBuilder = ProcessBuilder(args).redirectErrorStream(true)
            terminalBuilder.environment().remove("LD_PRELOAD")
            terminalBuilder.environment().remove("LD_AUDIT")
            terminalBuilder.environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
            terminalBuilder.environment()["TMPDIR"] = prootTmp.absolutePath
            terminalBuilder.environment()["PROOT_NO_SECCOMP"] = "1"
            val terminal = terminalBuilder.start()
            process = terminal
            writer = terminal.outputStream.bufferedWriter()

            Thread({
                try {
                    val reader = terminal.inputStream.bufferedReader()
                    val buffer = StringBuilder()
                    while (true) {
                        val ch = reader.read()
                        if (ch < 0) break
                        if (ch == 10 || ch == 13) {
                            if (buffer.isNotEmpty()) {
                                handleRuntimeOutput(buffer.toString())
                                buffer.setLength(0)
                            }
                        } else if (buffer.length < 8192) buffer.append(ch.toChar())
                    }
                    if (buffer.isNotEmpty()) handleRuntimeOutput(buffer.toString())
                } catch (error: Throwable) {
                    log("خروجی ترمینال: " + (error.message ?: error.javaClass.simpleName))
                }
            }, "PyGo-Linux-Output").apply { isDaemon = true; start() }

            log("Debian " + config.abi + " اجرا شد؛ در حال آماده‌سازی Python و ابزارهای توسعه…")
            send(
                "unset PROOT_TMP_DIR; export HOME=/root TMPDIR=/tmp TERM=xterm-256color LANG=C.UTF-8; " +
                    "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; " +
                    "export PIP_INDEX_URL='" + PYPI_INDEX + "'; unset PIP_EXTRA_INDEX_URL; " +
                    "export PIP_DEFAULT_TIMEOUT=20 PIP_RETRIES=1 PIP_PROGRESS_BAR=on PIP_NO_INPUT=1; " +
                    "if [ ! -f /root/.pygo-setup-complete ]; then " +
                    "(apt-get update && apt-get install -y --no-install-recommends " +
                    "ca-certificates python3 python3-venv python3-pip python3-dev build-essential " +
                    "git curl wget pkg-config cmake ninja-build libffi-dev libssl-dev zlib1g-dev " +
                    "libbz2-dev liblzma-dev libreadline-dev libsqlite3-dev libxml2-dev libxslt1-dev " +
                    "libjpeg62-turbo-dev libpng-dev libfreetype6-dev libopenblas-dev gfortran rustc cargo patchelf " +
                    "&& python3 -m venv /root/pygo-venv) " +
                    "|| echo 'PYGO_LINUX_SETUP_FAILED: apt یا آماده‌سازی Python ناموفق بود.'; " +
                    "fi; " +
                    "if [ -x /root/pygo-venv/bin/python ]; then " +
                    "for name in pip pip3 pygo-pip; do printf '%s\\n' '#!/bin/sh' 'exec /root/pygo-venv/bin/python /root/pygo-pip.py \"\$@\"' > /root/pygo-venv/bin/\$name; chmod 755 /root/pygo-venv/bin/\$name; done; " +
                    "if [ ! -f /root/.pygo-setup-complete ]; then " +
                    "/root/pygo-venv/bin/pygo-pip install --upgrade pip setuptools wheel meson ninja cmake && touch /root/.pygo-setup-complete && echo __PYGO_PYTHON_READY__ " +
                    "|| echo 'PYGO_LINUX_SETUP_FAILED: نصب ابزارهای Python ناموفق بود.'; " +
                    "else echo __PYGO_PYTHON_READY__; fi; " +
                    "else echo 'PYGO_LINUX_SETUP_FAILED: محیط مجازی Python ساخته نشد.'; fi; " +
                    "if [ -f /root/pygo-venv/bin/activate ]; then . /root/pygo-venv/bin/activate; fi; " +
                    "echo __PYGO_PROMPT_READY__"
            )
            log("آماده‌سازی Debian آغاز شد؛ نصب کتابخانه بعد از آماده‌شدن Python فعال می‌شود.")
        } finally {
            preparing = false
        }
    }

    private fun handleRuntimeOutput(line: String) {
        when {
            line == "__PYGO_PROMPT_READY__" -> ui.post {
                shellReady = true
                log("ترمینال Debian آمادهٔ دریافت دستور است.")
            }
            line == "__PYGO_PYTHON_READY__" -> ui.post {
                pythonReady = true
                log("Python لینوکس و pip آماده‌اند.")
                startQueuedPackageInstall()
            }
            line.startsWith("__PYGO_PIP_DONE__:") -> ui.post {
                packageInstalling = false
                pipProgressKnown = false
                pipProgress = 0f
                pipProgressLabel = ""
                val code = line.substringAfter(":").trim()
                if (code == "0") log("نصب کتابخانه با موفقیت پایان یافت.")
                else log("نصب کتابخانه ناموفق بود؛ کد خروجی pip: " + code)
                startQueuedPackageInstall()
            }
            else -> {
                val clean = line.replace(Regex("""\u001B\[[0-?]*[ -/]*[@-~]"""), "").trim()
                val progress = Regex("""(?i)([0-9]+(?:\.[0-9]+)?)\s*/\s*([0-9]+(?:\.[0-9]+)?)\s*(B|kB|MB|GB)""").find(clean)
                if (progress != null) {
                    val current = progress.groupValues[1].toFloatOrNull() ?: 0f
                    val total = progress.groupValues[2].toFloatOrNull() ?: 0f
                    if (total > 0f) ui.post {
                        pipProgress = (current / total).coerceIn(0f, 1f)
                        pipProgressKnown = true
                        pipProgressLabel = clean.take(180)
                    }
                }
                log(clean.ifBlank { line })
            }
        }
    }

    fun installPackages(rawSpecs: String): Boolean {
        if (!pythonReady || process?.isAlive != true) {
            log("ابتدا منتظر آماده‌شدن Python لینوکس بمان.")
            return false
        }
        if (packageInstalling) {
            log("یک نصب pip در حال اجراست.")
            return false
        }
        val specs = rawSpecs.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        requestedPackageLabel = rawSpecs.trim()
        val allowed = Regex("""^(?:[A-Za-z0-9][A-Za-z0-9._!<>=~:+,@/\-\[\]%#?&]*|--?[A-Za-z0-9][A-Za-z0-9._!<>=~:+,@/\-\[\]%#?&]*)$""")
        if (specs.isEmpty() || specs.any { !allowed.matches(it) }) {
            log("نام کتابخانه نامعتبر است؛ نمونه: rubpy یا requests>=2.31")
            return false
        }
        val quoted = specs.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
        packageInstalling = true
        pipProgressKnown = false
        pipProgress = 0f
        pipProgressLabel = ""
        send(
            "/root/pygo-venv/bin/pygo-pip install --progress-bar on --prefer-binary " +
                quoted + "; __PYGO_RC=\$?; echo __PYGO_PIP_DONE__:\$__PYGO_RC"
        )
        return true
    }

    fun queuePackageInstall(rawSpec: String) {
        val spec = rawSpec.trim()
        if (spec.isBlank()) {
            log("نام کتابخانه را وارد کن.")
            return
        }
        queuedPackage = spec
        requestedPackageLabel = spec
        if (pythonReady) startQueuedPackageInstall()
    }

    private fun startQueuedPackageInstall() {
        if (!pythonReady || packageInstalling || process?.isAlive != true) return
        val spec = queuedPackage ?: return
        queuedPackage = null
        if (!installPackages(spec)) {
            log("درخواست نصب کتابخانه اجرا نشد؛ نام بسته یا نسخه را بررسی کن.")
        }
    }

    private fun download(dest: File, config: RootfsConfig) {
        val size = config.size
        val expectedHash = config.sha512
        val urls = rootfsUrls(config)
        downloadProgress = 0f
        if (dest.isFile && dest.length() == size && hash(dest) == expectedHash) {
            downloadProgress = 1f
            return
        }

        val part = File(dest.parentFile, dest.name + ".part")
        if (dest.isFile && dest.length() < size && !part.exists()) {
            if (!dest.renameTo(part) && !dest.delete()) throw IOException("پاک‌کردن فایل ناقص Debian ناموفق بود.")
        } else if (dest.exists() && !dest.delete()) {
            throw IOException("پاک‌کردن آرشیو Debian خراب ناموفق بود.")
        }

        if (part.exists() && part.length() == size) {
            if (hash(part) == expectedHash) {
                check(part.renameTo(dest)) { "ذخیرهٔ Debian دانلودشده ناموفق بود." }
                downloadProgress = 1f
                return
            }
            if (!part.delete()) throw IOException("پاک‌کردن آرشیو Debian با SHA نامعتبر ناموفق بود.")
        }

        var last: Throwable? = null
        for (round in 1..3) {
            for ((index, address) in urls.withIndex()) {
                var connection: HttpURLConnection? = null
                try {
                    var offset = if (part.exists()) part.length() else 0L
                    if (offset > size) {
                        if (!part.delete()) throw IOException("پاک‌کردن فایل ناقص ناموفق بود.")
                        offset = 0L
                    }
                    val totalMb = String.format(java.util.Locale.US, "%.1f", size / 1048576.0)
                    log("دانلود Debian " + config.abi + " · منبع " + (index + 1) + "/" + urls.size)
                    connection = URL(address).openConnection() as HttpURLConnection
                    connection.connectTimeout = 25000
                    connection.readTimeout = 180000
                    connection.instanceFollowRedirects = true
                    connection.setRequestProperty("User-Agent", "PyGo-Android/3.8")
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-")

                    val status = connection.responseCode
                    if (status !in 200..299) throw IOException("HTTP " + status)
                    val append = offset > 0 && status == HttpURLConnection.HTTP_PARTIAL
                    if (append) {
                        val range = connection.getHeaderField("Content-Range") ?: ""
                        if (!range.startsWith("bytes " + offset + "-")) throw IOException("Range نامعتبر: " + range)
                    } else if (offset > 0) {
                        log("سرور ادامهٔ دانلود را پشتیبانی نکرد؛ دریافت از ابتدا شروع می‌شود.")
                        offset = 0
                    }

                    val contentLength = connection.contentLengthLong
                    if (contentLength > 0 && !append && contentLength != size) {
                        throw IOException("حجم نادرست سرور: " + contentLength)
                    }

                    var lastFiveMb = -1L
                    connection.inputStream.use { input ->
                        FileOutputStream(part, append).use { output ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                val now = part.length()
                                if (now > size) throw IOException("فایل از اندازهٔ مورد انتظار بزرگ‌تر شد.")
                                downloadProgress = (now.toDouble() / size.toDouble()).toFloat().coerceIn(0f, 1f)
                                val marker = now / (5L * 1024 * 1024)
                                if (marker != lastFiveMb && now < size) {
                                    lastFiveMb = marker
                                    val currentMb = String.format(java.util.Locale.US, "%.1f", now / 1048576.0)
                                    log("دریافت Debian: " + currentMb + " / " + totalMb + " MB")
                                }
                            }
                            output.fd.sync()
                        }
                    }

                    if (part.length() != size) {
                        throw EOFException("دانلود ناقص: " + part.length() + " از " + size + " بایت.")
                    }
                    if (hash(part) != expectedHash) {
                        part.delete()
                        throw IOException("SHA-512 فایل Debian نادرست است.")
                    }
                    check(part.renameTo(dest)) { "ذخیرهٔ فایل Debian دانلودشده ناموفق بود." }
                    downloadProgress = 1f
                    log("دانلود Debian کامل و SHA-512 معتبر است.")
                    return
                } catch (error: Throwable) {
                    last = error
                    log("منبع " + (index + 1) + " ناموفق: " + (error.message ?: error.javaClass.simpleName))
                } finally {
                    connection?.disconnect()
                }
            }
        }
        throw IOException("دانلود Debian کامل نشد. فایل ناقص برای تلاش بعدی نگه داشته شد.", last)
    }

    private fun hash(file: File): String {
        val md = MessageDigest.getInstance("SHA-512")
        file.inputStream().use { input ->
            val b = ByteArray(128 * 1024)
            while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun normalizeRootfsPath(raw: String, base: String = ""): String {
        val parts = mutableListOf<String>()
        if (!raw.startsWith("/")) parts.addAll(base.split('/').filter { it.isNotBlank() })
        raw.replace('\\', '/').split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    // Relative links such as ../../lib inside usr/share are valid.
                    // Pop one guest path segment and reject only an actual escape
                    // above the Debian root (an empty segment stack).
                    if (parts.isEmpty()) {
                        throw IOException("پیوند یا مسیر آرشیو تلاش می‌کند از ریشهٔ Debian خارج شود: " + raw)
                    }
                    parts.removeAt(parts.lastIndex)
                }
                else -> {
                    if (segment.indexOf('\u0000') >= 0) throw IOException("مسیر نامعتبر در آرشیو Debian.")
                    parts.add(segment)
                }
            }
        }
        return parts.joinToString("/")
    }

    private fun resolveMappedPath(rawPath: String, symlinks: Map<String, String>, followFinal: Boolean = true): String {
        var path = normalizeRootfsPath(rawPath)
        repeat(64) {
            val segments = path.split('/').filter { it.isNotBlank() }
            var replaced = false
            for (index in segments.indices) {
                val key = segments.take(index + 1).joinToString("/")
                val target = symlinks[key] ?: continue
                if (index == segments.lastIndex && !followFinal) continue
                val remainder = segments.drop(index + 1).joinToString("/")
                path = normalizeRootfsPath(if (remainder.isBlank()) target else target + "/" + remainder)
                replaced = true
                break
            }
            if (!replaced) return path
        }
        throw IOException("حلقهٔ پیوند نمادین یا مسیر بیش از حد طولانی در Debian: " + rawPath)
    }

    private fun resolveInstalledPath(root: File, rawPath: String): File {
        var relative = normalizeRootfsPath(rawPath)
        val rootAbsolute = root.absoluteFile
        repeat(64) {
            val segments = relative.split('/').filter { it.isNotBlank() }
            var replaced = false
            for (index in segments.indices) {
                val prefix = segments.take(index + 1).joinToString("/")
                val candidate = File(rootAbsolute, prefix)
                if (!isSymbolicLinkNoFollow(candidate)) continue
                val rawTarget = try { Os.readlink(candidate.absolutePath) } catch (error: ErrnoException) {
                    throw IOException("خواندن پیوند نمادین Debian ناموفق بود: " + candidate.absolutePath, error)
                }
                val parent = segments.take(index).joinToString("/")
                val target = normalizeRootfsPath(rawTarget, parent)
                val remainder = segments.drop(index + 1).joinToString("/")
                relative = normalizeRootfsPath(if (remainder.isBlank()) target else target + "/" + remainder)
                replaced = true
                break
            }
            if (!replaced) return File(rootAbsolute, relative)
        }
        throw IOException("پیوند نمادین حلقه‌ای در مسیر Debian: " + rawPath)
    }

    private fun verifyRootfsPathNormalization() {
        check(normalizeRootfsPath("../../lib", "usr/share/doc") == "usr/lib") {
            "مسیر نسبی معتبر داخل Debian درست نرمال‌سازی نشد."
        }
        check(normalizeRootfsPath("../..", "usr/share/doc") == "usr") {
            "مسیر والد معتبر داخل Debian درست نرمال‌سازی نشد."
        }
        val escapeRejected = runCatching { normalizeRootfsPath("../../../etc", "usr") }.isFailure
        check(escapeRejected) { "مسیر خارج از ریشهٔ Debian باید رد شود." }
    }

    private fun extract(archive: File, root: File, config: RootfsConfig) {
        verifyRootfsPathNormalization()
        val symbolicRecords = mutableListOf<SymbolicLinkRecord>()

        // First pass: index every symlink before extracting payload files. The host
        // Android filesystem must never interpret a guest absolute symlink as /bin.
        TarArchiveInputStream(GzipCompressorInputStream(archive.inputStream())).use { tar ->
            var entry = tar.nextTarEntry
            while (entry != null) {
                val name = normalizeRootfsPath(entry.name)
                if (entry.isSymbolicLink && name.isNotBlank()) {
                    symbolicRecords.add(SymbolicLinkRecord(name, entry.linkName))
                }
                entry = tar.nextTarEntry
            }
        }

        val symlinkMap = LinkedHashMap<String, String>()
        val symlinkOutputs = mutableListOf<SymbolicLinkOutput>()
        symbolicRecords.sortedBy { it.archivePath.count { ch -> ch == '/' } }.forEach { link ->
            val parent = link.archivePath.substringBeforeLast('/', "")
            val leaf = link.archivePath.substringAfterLast('/')
            val physicalParent = resolveMappedPath(parent, symlinkMap, true)
            val physicalPath = if (physicalParent.isBlank()) leaf else physicalParent + "/" + leaf
            val guestTarget = normalizeRootfsPath(link.rawTarget, physicalParent)
            if (physicalPath == guestTarget) throw IOException("پیوند نمادین به خودش در Debian: " + link.archivePath)
            symlinkMap[physicalPath] = guestTarget
            symlinkOutputs.add(SymbolicLinkOutput(physicalPath, link.rawTarget))
        }

        val hardLinks = mutableListOf<HardLinkOutput>()
        val directoryModes = LinkedHashMap<String, Int>()
        var count = 0

        // Second pass: write every file at its physical path inside the Debian tree.
        // Entries under bin/lib/usr-merge symlink aliases are redirected using our
        // guest-path map, never File.canonicalFile or a host absolute symlink target.
        TarArchiveInputStream(GzipCompressorInputStream(archive.inputStream())).use { tar ->
            var entry = tar.nextTarEntry
            while (entry != null) {
                val archivePath = normalizeRootfsPath(entry.name)
                if (archivePath.isNotBlank()) {
                    when {
                        entry.isSymbolicLink -> Unit
                        entry.isLink -> {
                            val destination = resolveMappedPath(archivePath, symlinkMap, true)
                            val targetArchive = normalizeRootfsPath(entry.linkName)
                            val target = resolveMappedPath(targetArchive, symlinkMap, true)
                            hardLinks.add(HardLinkOutput(destination, target, entry.mode.toInt() and 0xFFF))
                        }
                        entry.isDirectory -> {
                            val relative = resolveMappedPath(archivePath, symlinkMap, true)
                            val output = File(root, relative)
                            if (!output.exists() && !output.mkdirs()) throw IOException("ساخت پوشهٔ Debian ناموفق بود: " + archivePath)
                            val directoryMode = entry.mode.toInt() and 0xFFF
                            directoryModes[relative] = if (directoryMode == 0) 0x1ED else directoryMode
                        }
                        entry.isFile -> {
                            val relative = resolveMappedPath(archivePath, symlinkMap, true)
                            val output = File(root, relative)
                            output.parentFile?.let {
                                if (!it.exists() && !it.mkdirs()) throw IOException("ساخت پوشهٔ والد Debian ناموفق بود: " + archivePath)
                            }
                            FileOutputStream(output, false).use { tar.copyTo(it) }
                            val fileMode = entry.mode.toInt() and 0xFFF
                            Os.chmod(output.absolutePath, if (fileMode == 0) 0x1A4 else fileMode)
                        }
                    }
                }
                count++
                if (count % 5000 == 0) log("استخراج Debian " + config.abi + ": " + count + " ورودی")
                entry = tar.nextTarEntry
            }
        }

        // Recreate Debian's original symlink target strings after all regular paths.
        symlinkOutputs.sortedBy { it.physicalPath.count { ch -> ch == '/' } }.forEach { link ->
            val output = File(root, link.physicalPath)
            output.parentFile?.let { if (!it.exists() && !it.mkdirs()) throw IOException("ساخت والد پیوند Debian ناموفق بود.") }
            if (existsNoFollow(output)) {
                throw IOException("تداخل مسیر هنگام ساخت پیوند Debian: " + link.physicalPath)
            }
            Os.symlink(link.rawTarget, output.absolutePath)
        }

        // Resolve deferred hardlinks inside the guest root. Copy is the safe fallback
        // for filesystems that do not permit hard links in app-private storage.
        val pending = hardLinks.toMutableList()
        var attempts = 0
        while (pending.isNotEmpty() && attempts <= hardLinks.size) {
            attempts++
            val iterator = pending.iterator()
            var completed = 0
            while (iterator.hasNext()) {
                val link = iterator.next()
                val target = File(root, link.targetPath)
                if (!target.isFile) continue
                val output = File(root, link.physicalPath)
                output.parentFile?.let { if (!it.exists()) it.mkdirs() }
                try {
                    Os.link(target.absolutePath, output.absolutePath)
                } catch (_: Throwable) {
                    target.inputStream().use { input ->
                        FileOutputStream(output, false).use { destination -> input.copyTo(destination) }
                    }
                    Os.chmod(output.absolutePath, link.mode)
                }
                iterator.remove()
                completed++
            }
            if (completed == 0) break
        }
        if (pending.isNotEmpty()) throw IOException("هدف پیوند سخت Debian وجود ندارد: " + pending.first().targetPath)

        directoryModes.entries.sortedByDescending { it.key.count { ch -> ch == '/' } }.forEach { (relative, mode) ->
            val directory = File(root, relative)
            if (directory.exists()) Os.chmod(directory.absolutePath, mode)
        }

        val env = resolveInstalledPath(root, "usr/bin/env")
        val bash = resolveInstalledPath(root, "bin/bash")
        check(env.isFile) { "فایل /usr/bin/env پس از استخراج موجود نیست." }
        check(bash.isFile) { "فایل /bin/bash پس از استخراج موجود نیست." }
        Os.chmod(env.absolutePath, 0x1ED)
        Os.chmod(bash.absolutePath, 0x1ED)
        check(env.canExecute() && bash.canExecute()) { "مجوز اجرایی env یا bash پس از استخراج برقرار نشد." }

        val loader = config.loaderPaths.map { resolveInstalledPath(root, it) }.firstOrNull { it.isFile }
        check(loader != null) { "ELF loader معماری " + config.abi + " در Debian موجود نیست." }
        check(countEntries(root) > 1000) { "آرشیو Debian خالی یا ناقص است." }
    }

    private data class ElfRuntimeInfo(val machine: Int, val interpreter: String?)

    private fun inspectElfRuntime(file: File): ElfRuntimeInfo {
        val bytes = file.readBytes()
        if (bytes.size < 64 || bytes[0] != 0x7f.toByte() ||
            bytes[1] != 'E'.code.toByte() || bytes[2] != 'L'.code.toByte() ||
            bytes[3] != 'F'.code.toByte()) {
            throw IOException("فایل اجرایی ELF معتبر نیست: " + file.absolutePath)
        }
        val elfClass = bytes[4].toInt() and 0xff
        val dataEncoding = bytes[5].toInt() and 0xff
        if (elfClass != 1 && elfClass != 2) throw IOException("نوع ELF پشتیبانی نمی‌شود: " + file.absolutePath)
        if (dataEncoding != 1 && dataEncoding != 2) throw IOException("ترتیب بایت ELF نامعتبر است: " + file.absolutePath)
        val buffer = ByteBuffer.wrap(bytes).order(
            if (dataEncoding == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        )
        val machine = buffer.getShort(18).toInt() and 0xffff
        val is64 = elfClass == 2
        val phoff = if (is64) buffer.getLong(32) else (buffer.getInt(28).toLong() and 0xffffffffL)
        val phentsize = buffer.getShort(if (is64) 54 else 42).toInt() and 0xffff
        val phnum = buffer.getShort(if (is64) 56 else 44).toInt() and 0xffff
        if (phoff < 0L || phentsize <= 0 || phnum <= 0 ||
            phoff + phentsize.toLong() * phnum.toLong() > bytes.size.toLong()) {
            throw IOException("جدول ELF program header نامعتبر است: " + file.absolutePath)
        }
        for (index in 0 until phnum) {
            val base = (phoff + index.toLong() * phentsize.toLong()).toInt()
            val type = buffer.getInt(base)
            if (type != 3) continue
            val offset = if (is64) buffer.getLong(base + 8)
                else (buffer.getInt(base + 4).toLong() and 0xffffffffL)
            val length = if (is64) buffer.getLong(base + 32)
                else (buffer.getInt(base + 16).toLong() and 0xffffffffL)
            if (offset < 0L || length <= 1L || length > 4096L ||
                offset + length > bytes.size.toLong()) {
                throw IOException("مسیر PT_INTERP در ELF نامعتبر است: " + file.absolutePath)
            }
            val end = (offset + length).toInt()
            var cursor = offset.toInt()
            while (cursor < end && bytes[cursor] != 0.toByte()) cursor++
            val interpreter = String(bytes, offset.toInt(), cursor - offset.toInt(), Charsets.UTF_8)
            if (!interpreter.startsWith("/")) {
                throw IOException("مسیر لودر ELF باید مطلق باشد: " + interpreter)
            }
            return ElfRuntimeInfo(machine, interpreter)
        }
        throw IOException("فایل ELF مسیر PT_INTERP ندارد: " + file.absolutePath)
    }

    private fun ensureExecutableElf(
        root: File,
        config: RootfsConfig,
        binary: File,
        guestBinaryPath: String
    ): String {
        val info = inspectElfRuntime(binary)
        val expectedMachine = if (config.abi == "arm64-v8a") 183 else 40
        check(info.machine == expectedMachine) {
            "معماری ELF برای " + guestBinaryPath + " اشتباه است؛ machine=" + info.machine +
                " و معماری مورد انتظار " + config.abi
        }
        val interpreter = info.interpreter
            ?: throw IOException("ELF interpreter برای " + guestBinaryPath + " مشخص نشده است.")
        val interpreterGuestPath = normalizeRootfsPath(interpreter)
        var loader = resolveInstalledPath(root, interpreterGuestPath)

        if (!loader.isFile) {
            val fallback = config.loaderPaths.map { resolveInstalledPath(root, it) }.firstOrNull { it.isFile }
                ?: throw IOException("لودر دقیق " + interpreter + " پیدا نشد و هیچ لودر جایگزینی در Debian وجود ندارد.")
            val parentGuestPath = interpreterGuestPath.substringBeforeLast('/', "")
            val parent = if (parentGuestPath.isBlank()) root else resolveInstalledPath(root, parentGuestPath)
            if (!parent.exists() && !parent.mkdirs()) {
                throw IOException("ساخت پوشهٔ لودر ELF ناموفق بود: " + parent.absolutePath)
            }
            val link = File(parent, interpreterGuestPath.substringAfterLast('/'))
            if (existsNoFollow(link)) {
                if (!isSymbolicLinkNoFollow(link)) {
                    throw IOException("مسیر لودر وجود دارد اما فایل/پیوند معتبر نیست: " + interpreter)
                }
                if (!link.delete()) throw IOException("اصلاح پیوند لودر ELF ناموفق بود: " + interpreter)
            }
            val rootPrefix = root.absolutePath.trimEnd(File.separatorChar) + File.separator
            check(fallback.absolutePath.startsWith(rootPrefix)) {
                "لودر جایگزین خارج از ریشهٔ Debian قرار گرفته است."
            }
            val fallbackGuestPath = fallback.absolutePath.removePrefix(rootPrefix)
                .replace(File.separatorChar, '/')
            Os.symlink("/" + fallbackGuestPath, link.absolutePath)
            loader = resolveInstalledPath(root, interpreterGuestPath)
            log("پیوند لودر ELF ترمیم شد: " + interpreter + " → /" + fallbackGuestPath)
        }

        check(loader.isFile) { "لودر ELF قابل دسترسی نیست: " + interpreter }
        var directory = loader.parentFile
        val rootPath = root.absolutePath
        while (directory != null &&
            (directory.absolutePath == rootPath ||
                directory.absolutePath.startsWith(rootPath + File.separator))) {
            if (directory.isDirectory) Os.chmod(directory.absolutePath, 0x1ED)
            if (directory.absolutePath == rootPath) break
            directory = directory.parentFile
        }
        Os.chmod(loader.absolutePath, 0x1ED)
        check(loader.canRead() && loader.canExecute()) {
            "لودر ELF مجوز خواندن/اجرا ندارد: " + loader.absolutePath
        }
        Os.chmod(binary.absolutePath, 0x1ED)
        check(binary.canRead() && binary.canExecute()) {
            "فایل اجرایی مجوز خواندن/اجرا ندارد: " + binary.absolutePath
        }
        return interpreter
    }

    private fun isSymbolicLinkNoFollow(file: File): Boolean {
        return try {
            (Os.lstat(file.absolutePath).st_mode and OsConstants.S_IFMT) == OsConstants.S_IFLNK
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT) false
            else throw IOException("بررسی مسیر Debian ناموفق بود: " + file.absolutePath, error)
        }
    }

    private fun existsNoFollow(file: File): Boolean {
        return try {
            Os.lstat(file.absolutePath)
            true
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT) false
            else throw IOException("بررسی مسیر Debian ناموفق بود: " + file.absolutePath, error)
        }
    }

    private fun deleteTreeNoFollow(file: File) {
        val stat = try {
            Os.lstat(file.absolutePath)
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT) return
            throw IOException("بررسی مسیر هنگام پاک‌سازی Debian ناموفق بود: " + file.absolutePath, error)
        }
        val type = stat.st_mode and OsConstants.S_IFMT
        if (type == OsConstants.S_IFDIR) {
            try { Os.chmod(file.absolutePath, 0x1C0) } catch (_: Throwable) {}
            file.listFiles()?.forEach { child -> deleteTreeNoFollow(child) }
        }
        if (!file.delete() && existsNoFollow(file)) {
            throw IOException("پاک‌کردن مسیر موقت Debian ناموفق بود: " + file.absolutePath)
        }
    }

    private fun countEntries(root: File): Int {
        var count = 0
        val stack = java.util.ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty() && count <= 1000) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                count++
                if (child.isDirectory && !isSymbolicLinkNoFollow(child)) stack.add(child)
                if (count > 1000) break
            }
        }
        return count
    }

    private fun configure(root: File) {
        val files = mutableListOf(File(root, "etc/apt/sources.list"))
        File(root, "etc/apt/sources.list.d").listFiles()
            ?.filter { it.extension == "list" || it.extension == "sources" }?.let { files.addAll(it) }
        files.filter { it.isFile }.forEach { f ->
            val old = f.readText()
            val next = old.replace("deb.debian.org/debian", "mirror.famaserver.com/debian")
                .replace("ftp.debian.org/debian", "mirror.famaserver.com/debian")
            if (old != next) f.writeText(next)
        }
        File(root, "etc/pip.conf").apply {
            parentFile?.mkdirs()
            writeText("[global]\nindex-url = " + PYPI_INDEX + "\ntimeout = 20\nretries = 1\nprefer-binary = true\n")
        }
        File(root, "root/pygo-pip.py").apply {
            parentFile?.mkdirs()
            writeText(PIP_WRAPPER_SOURCE + "\n")
            Os.chmod(absolutePath, 0x1ED)
        }
        File(root, "root/.bashrc").apply {
            parentFile?.mkdirs()
            writeText("export PIP_INDEX_URL='" + PYPI_INDEX + "'\n" +
                "unset PIP_EXTRA_INDEX_URL\n" +
                "export PIP_DEFAULT_TIMEOUT=20\nexport PIP_RETRIES=1\nexport PIP_PROGRESS_BAR=on\nexport PIP_NO_INPUT=1\n")
        }
        File(root, "root/.bash_profile").writeText("if [ -f ~/.bashrc ]; then . ~/.bashrc; fi\n" +
            "if [ -f /root/pygo-venv/bin/activate ]; then . /root/pygo-venv/bin/activate; fi\n")
    }

    fun stop() {
        try { writer?.write("exit\n"); writer?.flush() } catch (_: Throwable) {}
        try { process?.destroy() } catch (_: Throwable) {}
        process = null
        writer = null
        shellReady = false
        pythonReady = false
        packageInstalling = false
        pipProgressKnown = false
        pipProgress = 0f
        pipProgressLabel = ""
        log("Debian متوقف شد.")
    }
}

@Composable
fun LinuxTerminalScreen(currentFile: String? = null, initialPackage: String? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var command by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var packageSpec by remember(PyGoLinuxRuntime.requestedPackageLabel, initialPackage) { mutableStateOf(initialPackage?.takeIf { it.isNotBlank() } ?: PyGoLinuxRuntime.requestedPackageLabel) }
    var storageBusy by remember { mutableStateOf(false) }
    var storageMessage by remember { mutableStateOf("") }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            storageBusy = true
            scope.launch {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    context.getSharedPreferences("pygo_linux", 0).edit()
                        .putString("storage_tree_uri", uri.toString()).apply()
                    val copied = withContext(Dispatchers.IO) {
                        val document = DocumentFile.fromTreeUri(context, uri)
                            ?: throw IOException("پوشهٔ انتخاب‌شده قابل خواندن نیست.")
                        val target = File(context.filesDir, "linux/shared-storage")
                        if (target.exists() && !target.deleteRecursively()) {
                            throw IOException("پاک‌کردن نسخهٔ قبلی پوشه ناموفق بود.")
                        }
                        if (!target.mkdirs()) throw IOException("ساخت پوشهٔ داخلی PyGo ناموفق بود.")
                        copyDocumentTree(context, document, target, 0)
                    }
                    storageMessage = "پوشه متصل شد؛ " + copied + " مورد در /mnt/storage"
                    PyGoLinuxRuntime.log(storageMessage)
                    if (PyGoLinuxRuntime.process?.isAlive == true) {
                        PyGoLinuxRuntime.log("در حال اتصال پوشه و راه‌اندازی مجدد Debian…")
                        withContext(Dispatchers.IO) {
                            PyGoLinuxRuntime.stop()
                            PyGoLinuxRuntime.start(context)
                        }
                        storageMessage = "پوشه متصل شد و Debian دوباره راه‌اندازی شد."
                    }
                } catch (failure: Throwable) {
                    storageMessage = "دسترسی پوشه ناموفق بود: " + (failure.message ?: failure.javaClass.simpleName)
                    PyGoLinuxRuntime.log("ERROR: " + storageMessage)
                } finally {
                    storageBusy = false
                }
            }
        }
    }

    LaunchedEffect(PyGoLinuxRuntime.lines.size) {
        if (PyGoLinuxRuntime.lines.isNotEmpty()) listState.animateScrollToItem(PyGoLinuxRuntime.lines.lastIndex)
    }
    Column(Modifier.fillMaxSize().background(Color(0xFF18121F)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Linux · Debian", color = Color.White, fontSize = 19.sp)
                Text("Python · pip · apt · compiler · ARM64 / ARMv7", color = Color(0xFFBDB3C8), fontSize = 11.sp)
            }
            IconButton(onClick = { help = !help }) { Icon(Icons.Filled.Terminal, contentDescription = "راهنما", tint = Color(0xFFD0BCFF)) }
        }
        if (busy) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("دانلود و استخراج Debian", color = Color(0xFFE7DFF0), fontSize = 12.sp)
                    Text((PyGoLinuxRuntime.downloadProgress * 100).toInt().toString() + "٪", color = Color(0xFFD0BCFF), fontSize = 12.sp)
                }
                LinearProgressIndicator(
                    progress = PyGoLinuxRuntime.downloadProgress,
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFFD0BCFF),
                    trackColor = Color(0xFF45394F)
                )
            }
        }
        if (help) ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF2C2335))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("نصب کتابخانهٔ دلخواه: rubpy، requests، numpy و ...", color = Color(0xFFD0BCFF), fontSize = 12.sp)
                Text("نصب با pip داخل Debian انجام می‌شود؛ Liara منبع اصلی و PyPI منبع جایگزین است. بسته‌های نیازمند سخت‌افزار یا امکانات خاص کرنل ممکن است سازگار نباشند.", color = Color(0xFFCEC4D6), fontSize = 11.sp)
                Text("پوشهٔ انتخاب‌شده از مسیر /mnt/storage در لینوکس در دسترس خواهد بود.", color = Color(0xFFCEC4D6), fontSize = 11.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = {
                busy = true
                scope.launch {
                    try { PyGoLinuxRuntime.start(context) }
                    catch (e: Throwable) { PyGoLinuxRuntime.log("ERROR: " + (e.message ?: e.javaClass.simpleName)) }
                    finally { busy = false }
                }
            }, enabled = !busy && PyGoLinuxRuntime.process?.isAlive != true) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("راه‌اندازی Debian")
            }
            OutlinedButton(onClick = { PyGoLinuxRuntime.stop() }, enabled = PyGoLinuxRuntime.process?.isAlive == true) { Text("توقف") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { PyGoLinuxRuntime.lines.clear() }) {
                Icon(Icons.Filled.Refresh, contentDescription = null); Text("پاک‌کردن")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { folderPicker.launch(null) }, enabled = !storageBusy) {
                if (storageBusy) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                else Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text("انتخاب پوشه حافظه")
            }
            if (storageMessage.isNotBlank()) {
                Text(storageMessage, color = Color(0xFFCEC4D6), fontSize = 10.sp, modifier = Modifier.weight(1f))
            }
        }
        ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF2C2335))) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("نصب کتابخانه دلخواه با pip", color = Color(0xFFE7DFF0), fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        packageSpec,
                        { packageSpec = it },
                        Modifier.weight(1f).background(Color(0xFF100C14), RoundedCornerShape(10.dp)).padding(11.dp),
                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                        singleLine = true,
                        decorationBox = { inner ->
                            Box {
                                if (packageSpec.isEmpty()) Text("rubpy یا requests>=2.0", color = Color(0xFF9A8DA5), fontSize = 11.sp)
                                inner()
                            }
                        }
                    )
                    Button(
                        onClick = {
                            if (PyGoLinuxRuntime.installPackages(packageSpec)) packageSpec = ""
                        },
                        enabled = PyGoLinuxRuntime.pythonReady && !PyGoLinuxRuntime.packageInstalling && packageSpec.isNotBlank()
                    ) { Text("نصب") }
                }
                if (!PyGoLinuxRuntime.pythonReady) {
                    Text("پس از آماده‌شدن Python لینوکس، امکان نصب فعال می‌شود.", color = Color(0xFFCEC4D6), fontSize = 10.sp)
                }
                if (PyGoLinuxRuntime.packageInstalling) {
                    if (PyGoLinuxRuntime.pipProgressKnown) {
                        LinearProgressIndicator(progress = PyGoLinuxRuntime.pipProgress, modifier = Modifier.fillMaxWidth(), color = Color(0xFFD0BCFF), trackColor = Color(0xFF45394F))
                        Text((PyGoLinuxRuntime.pipProgress * 100).toInt().toString() + "٪ · " + PyGoLinuxRuntime.pipProgressLabel, color = Color(0xFFD0BCFF), fontSize = 10.sp)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("pip در حال دریافت اطلاعات و وابستگی‌هاست…", color = Color(0xFFD0BCFF), fontSize = 11.sp)
                    }
                }
            }
        }
        ElevatedCard(Modifier.weight(1f).fillMaxWidth(), colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF100C14)), shape = RoundedCornerShape(18.dp)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(PyGoLinuxRuntime.lines) { line ->
                    Text(line, color = if (line.startsWith("ERROR")) Color(0xFFFF8A80) else Color(0xFFE7DFF0),
                        fontSize = 11.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        if (currentFile != null) {
            OutlinedButton(onClick = {
                try {
                    val base = context.filesDir.canonicalFile
                    val f = File(currentFile).canonicalFile
                    if (f.path.startsWith(base.path + File.separator) && f.isFile) {
                        val relative = f.relativeTo(base).invariantSeparatorsPath.replace("'", "'\\''")
                        PyGoLinuxRuntime.send("python3 '/mnt/pygo/" + relative + "'")
                    } else PyGoLinuxRuntime.log("ERROR: فایل فعال داخل فضای کاری PyGo نیست.")
                } catch (e: Throwable) { PyGoLinuxRuntime.log("ERROR: " + (e.message ?: e.javaClass.simpleName)) }
            }, enabled = PyGoLinuxRuntime.process?.isAlive == true, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("اجرای فایل فعلی با Python لینوکس")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(command, { command = it }, Modifier.weight(1f).background(Color(0xFF2C2335), RoundedCornerShape(14.dp)).padding(13.dp),
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace), singleLine = true,
                decorationBox = { inner -> Box { if (command.isEmpty()) Text("pip install rubpy  |  دستور لینوکس…", color = Color(0xFF9A8DA5), fontSize = 12.sp); inner() } })
            Button(onClick = { val c = command.trim(); if (c.isNotEmpty()) { PyGoLinuxRuntime.send(c); command = "" } },
                enabled = PyGoLinuxRuntime.shellReady && PyGoLinuxRuntime.process?.isAlive == true && command.isNotBlank()) { Text("اجرا") }
        }
    }
}

private fun copyDocumentTree(context: Context, source: DocumentFile, destination: File, depth: Int): Int {
    if (depth > 32) throw IOException("عمق پوشه بیش از حد مجاز است.")
    if (!source.isDirectory) throw IOException("مسیر انتخاب‌شده پوشه نیست.")
    var copied = 0
    source.listFiles().forEach { child ->
        val rawName = child.name ?: "unnamed"
        val safeName = rawName.replace(Regex("""[\\\\/:*?"<>|]"""), "_").take(120).ifBlank { "unnamed" }
        val output = File(destination, safeName)
        if (child.isDirectory) {
            if (!output.exists() && !output.mkdirs()) throw IOException("ساخت پوشه ناموفق بود: " + safeName)
            copied += copyDocumentTree(context, child, output, depth + 1)
        } else if (child.isFile) {
            output.parentFile?.let { if (!it.exists()) it.mkdirs() }
            context.contentResolver.openInputStream(child.uri)?.use { input ->
                FileOutputStream(output, false).use { target -> input.copyTo(target) }
            } ?: throw IOException("خواندن فایل از حافظه ناموفق بود: " + safeName)
            copied++
        }
    }
    return copied
}

class LinuxTerminalActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(24, 16, 29)
        window.navigationBarColor = android.graphics.Color.rgb(24, 16, 29)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Color(0xFFD0BCFF), secondary = Color(0xFFCCC2DC),
                    background = Color(0xFF18121F), surface = Color(0xFF211A29)),
                typography = PyGoUiEnhancements.typography
            ) { LinuxTerminalScreen() }
        }
    }
}
