package ir.latifipor.raspberrypy
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import java.security.MessageDigest

private object PyGoLinuxRuntime {
    private const val SIZE = 96810656L
    private const val HASH = "eb6ea1bb9bb48320b11f39eaeaef31c970722792a1c4d13a65b858d7c7a225a9b46d99118c1f76f8269ce11ef780a3001d560f8533968527c5259951d4ad6568"
    private const val LIARA = "https://package-mirror.liara.ir/repository/pypi/simple"
    private val ui = Handler(Looper.getMainLooper())
    val lines = mutableStateListOf<String>()
    @Volatile var process: Process? = null
        private set
    @Volatile private var writer: BufferedWriter? = null
    @Volatile var preparing = false
        private set
    var downloadProgress by mutableFloatStateOf(0f)
        private set

    private val urls = listOf(
        "https://github.com/mohamadlatifiporir/Splus/releases/download/pygo-linux-rootfs-v1/debian.aarch64.stable.tar.gz",
        "https://ghfast.top/https://github.com/mohamadlatifiporir/Splus/releases/download/pygo-linux-rootfs-v1/debian.aarch64.stable.tar.gz",
        "https://ghproxy.net/https://github.com/mohamadlatifiporir/Splus/releases/download/pygo-linux-rootfs-v1/debian.aarch64.stable.tar.gz",
        "https://gh-proxy.com/https://github.com/mohamadlatifiporir/Splus/releases/download/pygo-linux-rootfs-v1/debian.aarch64.stable.tar.gz",
        "https://raw.githubusercontent.com/TermuxPRoot/root.images/master/debian.aarch64.stable.tar.gz",
        "https://ghfast.top/https://raw.githubusercontent.com/TermuxPRoot/root.images/master/debian.aarch64.stable.tar.gz",
        "https://ghproxy.net/https://raw.githubusercontent.com/TermuxPRoot/root.images/master/debian.aarch64.stable.tar.gz"
    )

    fun log(s: String) {
        ui.post { lines.add(s); if (lines.size > 4000) repeat(minOf(500, lines.size)) { lines.removeAt(0) } }
    }

    @Synchronized fun send(s: String) {
        try { writer?.write(s); writer?.newLine(); writer?.flush() }
        catch (e: Throwable) { log("ERROR: " + (e.message ?: e.javaClass.simpleName)) }
    }

    suspend fun start(context: Context) = withContext(Dispatchers.IO) {
        if (process?.isAlive == true) { log("محیط Debian از قبل فعال است."); return@withContext }
        check(!preparing) { "آماده‌سازی لینوکس در حال انجام است." }
        preparing = true
        try {
            check(android.os.Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) { "Debian فعلی برای ARM64 است." }
            val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
            check(proot.isFile && proot.canExecute()) { "PRoot در nativeLibraryDir استخراج نشده است؛ بسته‌بندی native باید فعال باشد." }
            val prootVersionProbe = ProcessBuilder(proot.absolutePath, "--version").redirectErrorStream(true).start()
            val prootVersionOutput = prootVersionProbe.inputStream.bufferedReader().use { it.readText() }
            val prootVersionExit = prootVersionProbe.waitFor()
            check(prootVersionExit == 0) { "اجرای آزمایشی PRoot شکست خورد (exit=" + prootVersionExit + "): " + prootVersionOutput }
            log("PRoot قابل اجراست: " + prootVersionOutput.trim())
            val dir = File(context.filesDir, "linux")
            val root = File(dir, "debian")
            val marker = File(root, ".pygo-rootfs-verified")
            if (!marker.isFile || marker.readText().trim() != HASH + ":extract-v2" || !File(root, "bin/bash").isFile || !File(root, "usr/bin/env").isFile) {
                val archive = File(dir, "debian-rootfs.tar.gz")
                dir.mkdirs()
                download(archive)
                val temp = File(dir, "debian.extracting")
                if (temp.exists()) temp.deleteRecursively()
                temp.mkdirs()
                log("SHA-512 تأیید شد؛ استخراج Debian شروع شد.")
                extract(archive, temp)
                check(File(temp, "bin/bash").isFile && File(temp, "usr/bin/env").isFile) { "فایل‌های اصلی Debian ناقص هستند." }
                File(temp, ".pygo-rootfs-verified").writeText(HASH + ":extract-v2")
                if (root.exists() && !root.deleteRecursively()) throw IOException("پاک‌کردن نصب ناقص Debian ناموفق بود.")
                check(temp.renameTo(root)) { "انتقال Debian استخراج‌شده ناموفق بود." }
                archive.delete()
                log("Debian کامل استخراج شد.")
            } else log("Debian نصب‌شده و تأییدشده است.")

            configure(root)
            val prootTmp = File(context.cacheDir, "pygo-proot-tmp").apply {
                if (!exists() && !mkdirs()) throw IOException("ساخت پوشه موقت PRoot ناموفق بود: " + absolutePath)
                setReadable(true, true); setWritable(true, true); setExecutable(true, true)
                check(canRead() && canWrite() && canExecute()) { "مسیر موقت PRoot دسترسی کامل ندارد: " + absolutePath }
            }
            val envBinary = File(root, "usr/bin/env")
            check(envBinary.isFile) { "فایل /usr/bin/env در Debian وجود ندارد." }
            envBinary.setExecutable(true, false)
            val loaderCandidates = listOf(
                File(root, "lib/ld-linux-aarch64.so.1"),
                File(root, "lib64/ld-linux-aarch64.so.1"),
                File(root, "usr/lib/ld-linux-aarch64.so.1")
            )
            check(loaderCandidates.any { it.exists() }) {
                "لودر ARM64 در Debian پیدا نشد؛ استخراج ریشه ناقص است. Debian را دوباره راه‌اندازی کن."
            }
            val probeArgs = listOf(
                proot.absolutePath, "--link2symlink", "-0", "-r", root.absolutePath,
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", prootTmp.absolutePath + ":/tmp",
                "-w", "/root", "/usr/bin/env", "-i", "HOME=/root",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TMPDIR=/tmp", "/bin/bash", "-c", "printf PYGO_PROOT_OK"
            )
            val probe = ProcessBuilder(probeArgs).redirectErrorStream(true).apply {
                environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
                environment()["TMPDIR"] = prootTmp.absolutePath
            }.start()
            val probeOutput = probe.inputStream.bufferedReader().use { it.readText() }
            val probeExit = probe.waitFor()
            check(probeExit == 0 && probeOutput.contains("PYGO_PROOT_OK")) {
                "آزمون اجرای واقعی Debian ناموفق شد (exit=" + probeExit + "). مسیر موقت: " +
                    prootTmp.absolutePath + "\\n" + probeOutput
            }
            log("آزمون PRoot، /usr/bin/env و /bin/bash موفق بود.")
            val args = listOf(
                proot.absolutePath, "--link2symlink", "-0", "-r", root.absolutePath,
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", prootTmp.absolutePath + ":/tmp",
                "-b", context.filesDir.absolutePath + ":/mnt/pygo", "-w", "/root",
                "/usr/bin/env", "-i", "HOME=/root", "TERM=xterm-256color", "LANG=C.UTF-8",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TMPDIR=/tmp", "PROOT_TMP_DIR=/tmp",
                "PIP_INDEX_URL=" + LIARA, "PIP_DEFAULT_TIMEOUT=60", "/bin/bash", "--noprofile", "--norc"
            )
            val p = ProcessBuilder(args).redirectErrorStream(true).apply {
                environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
                environment()["TMPDIR"] = prootTmp.absolutePath
            }.start()
            process = p
            writer = p.outputStream.bufferedWriter()
            Thread({
                try { p.inputStream.bufferedReader().useLines { it.forEach { line -> log(line) } } }
                catch (e: Throwable) { log("خروجی ترمینال: " + (e.message ?: e.javaClass.simpleName)) }
            }, "PyGo-Linux-Output").apply { isDaemon = true; start() }
            log("Debian ARM64 اجرا شد؛ در حال آماده‌سازی Python و ابزارهای توسعه…")
            send("export HOME=/root; export PIP_INDEX_URL='" + LIARA + "'; export PIP_DEFAULT_TIMEOUT=60; export PIP_RETRIES=5; if [ ! -f /root/.pygo-setup-complete ]; then (apt-get update && apt-get install -y --no-install-recommends ca-certificates python3 python3-venv python3-pip python3-dev build-essential git curl wget pkg-config cmake ninja-build libffi-dev libssl-dev zlib1g-dev libbz2-dev liblzma-dev libreadline-dev libsqlite3-dev libxml2-dev libxslt1-dev libjpeg62-turbo-dev libpng-dev libfreetype6-dev libopenblas-dev gfortran rustc cargo patchelf && python3 -m venv /root/pygo-venv && /root/pygo-venv/bin/python -m pip install --upgrade pip setuptools wheel meson ninja cmake && touch /root/.pygo-setup-complete && echo 'PYGO_LINUX_READY') || echo 'PYGO_LINUX_SETUP_FAILED: apt/pip خروجی خطا را بررسی کن.'; else echo 'PYGO_LINUX_READY'; fi; if [ -f /root/pygo-venv/bin/activate ]; then . /root/pygo-venv/bin/activate; fi; export PIP_EXTRA_INDEX_URL='https://mirror-pypi.runflare.com/simple https://mirror2.chabokan.net/pypi/simple/ https://pypi.iranserver.com/repository/pypi/simple https://pypi.chrepo.ir/simple https://pypi.devneeds.ir/simple/ https://mirror.rasanegaar.com/pypi/simple/ https://pypi.org/simple'; echo 'PYGO_PROMPT_READY'")
            log("آماده‌سازی اولیه در جریان است؛ منتظر پیام PYGO_LINUX_READY بمان.")
        } finally { preparing = false }
    }

    private fun download(dest: File) {
        downloadProgress = 0f
        if (dest.isFile && dest.length() == SIZE && hash(dest) == HASH) { downloadProgress = 1f; return }
        val part = File(dest.parentFile, dest.name + ".part")
        // Migrate a partial archive left by the older downloader so it can be resumed.
        if (dest.isFile && dest.length() < SIZE && !part.exists()) {
            if (!dest.renameTo(part)) {
                if (!dest.delete()) throw IOException("پاک‌کردن فایل ناقص Debian ناموفق بود.")
            }
        } else if (dest.exists()) {
            if (!dest.delete()) throw IOException("پاک‌کردن آرشیو Debian خراب ناموفق بود.")
        }
        if (part.exists() && part.length() == SIZE) {
            if (hash(part) == HASH) { check(part.renameTo(dest)); return } else part.delete()
        }
        var last: Throwable? = null
        for (round in 1..3) for ((i, address) in urls.withIndex()) {
            var c: HttpURLConnection? = null
            try {
                var offset = if (part.exists()) part.length() else 0L
                if (offset > SIZE) { part.delete(); offset = 0L }
                log("دانلود Debian · مسیر " + (i + 1) + "/" + urls.size + " · " +
                    String.format(java.util.Locale.US, "%.1f", offset / 1048576.0) + "/92.3 MB")
                c = URL(address).openConnection() as HttpURLConnection
                c.connectTimeout = 25000
                c.readTimeout = 180000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "PyGo-Android/3.7")
                c.setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-")
                val status = c.responseCode
                if (status !in 200..299) throw IOException("HTTP " + status)
                val append = offset > 0 && status == HttpURLConnection.HTTP_PARTIAL
                if (append) {
                    val range = c.getHeaderField("Content-Range") ?: ""
                    if (!range.startsWith("bytes " + offset + "-")) throw IOException("Range نامعتبر: " + range)
                } else if (offset > 0) {
                    log("سرور Range را نپذیرفت؛ دریافت از ابتدا شروع می‌شود.")
                    offset = 0
                }
                val contentLength = c.contentLengthLong
                if (contentLength > 0 && !append && contentLength != SIZE) throw IOException("حجم نادرست سرور: " + contentLength)
                var lastMb = -1L
                c.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            val now = part.length()
                            downloadProgress = (now.toDouble() / SIZE.toDouble()).toFloat().coerceIn(0f, 1f)
                            if (now > SIZE) throw IOException("فایل از اندازهٔ مورد انتظار بزرگ‌تر شد.")
                            val mb = now / (5L * 1024 * 1024)
                            if (mb != lastMb && now < SIZE) {
                                lastMb = mb
                                log("دریافت: " + String.format(java.util.Locale.US, "%.1f", now / 1048576.0) + " / 92.3 MB")
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (part.length() != SIZE) throw EOFException("دانلود ناقص: " + part.length() + " از " + SIZE + " بایت؛ ادامه در تلاش بعدی.")
                if (hash(part) != HASH) { part.delete(); throw IOException("SHA-512 فایل Debian نادرست است.") }
                check(part.renameTo(dest)) { "ذخیرهٔ فایل دانلودشده ناموفق بود." }
                downloadProgress = 1f
                log("دانلود Debian کامل و SHA-512 معتبر است.")
                return
            } catch (e: Throwable) {
                last = e
                log("مسیر " + (i + 1) + " ناموفق: " + (e.message ?: e.javaClass.simpleName))
            } finally { c?.disconnect() }
        }
        throw IOException("دانلود Debian کامل نشد. فایل ناقص نگه داشته شد تا دفعهٔ بعد از همان‌جا ادامه یابد.", last)
    }

    private fun hash(file: File): String {
        val md = MessageDigest.getInstance("SHA-512")
        file.inputStream().use { input ->
            val b = ByteArray(128 * 1024)
            while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun extract(archive: File, root: File) {
        val rootPath = root.canonicalFile.toPath()
        val deferredLinks = mutableListOf<Pair<File, File>>()
        val deferredModes = mutableListOf<Pair<File, Int>>()
        TarArchiveInputStream(GzipCompressorInputStream(archive.inputStream())).use { tar ->
            var entry = tar.nextTarEntry
            var count = 0
            while (entry != null) {
                val lexical = rootPath.resolve(entry.name).normalize()
                check(lexical.startsWith(rootPath)) { "مسیر ناامن در آرشیو: " + entry.name }
                val out = lexical.toFile()
                val parent = out.parentFile
                if (parent != null) {
                    parent.mkdirs()
                    val realParent = parent.canonicalFile.toPath()
                    check(realParent.startsWith(rootPath)) { "مسیر والد خارج از Debian است: " + entry.name }
                }
                when {
                    entry.isDirectory -> {
                        if (!out.exists()) out.mkdirs()
                        deferredModes.add(out to (entry.mode.toInt() and 0x1FF))
                    }
                    entry.isSymbolicLink -> {
                        if (out.exists() || try { Os.readlink(out.absolutePath); true } catch (_: Throwable) { false }) {
                            try { Os.remove(out.absolutePath) } catch (_: Throwable) {}
                        }
                        Os.symlink(entry.linkName, out.absolutePath)
                    }
                    entry.isLink -> {
                        val targetPath = rootPath.resolve(entry.linkName).normalize()
                        check(targetPath.startsWith(rootPath)) { "پیوند سخت‌افزاری ناامن در آرشیو." }
                        deferredLinks.add(out to targetPath.toFile())
                    }
                    entry.isFile -> {
                        FileOutputStream(out).use { tar.copyTo(it) }
                        Os.chmod(out.absolutePath, (entry.mode.toInt() and 0x1FF).coerceAtLeast(0x124))
                    }
                }
                count++
                if (count % 5000 == 0) log("استخراج Debian: " + count + " ورودی")
                entry = tar.nextTarEntry
            }
        }
        deferredLinks.forEach { (out, target) ->
            check(target.exists()) { "هدف پیوند سخت‌افزاری Debian پیدا نشد: " + target.absolutePath }
            if (!out.exists()) {
                try { Os.link(target.absolutePath, out.absolutePath) }
                catch (_: Throwable) {
                    target.inputStream().use { input -> FileOutputStream(out).use { output -> input.copyTo(output) } }
                    Os.chmod(out.absolutePath, if (target.canExecute()) 0x1ED else 0x1A4)
                }
            }
        }
        deferredModes.forEach { (dir, mode) ->
            try { Os.chmod(dir.absolutePath, mode.coerceAtLeast(0x1ED)) } catch (_: Throwable) {}
        }
        val env = File(root, "usr/bin/env")
        val bash = File(root, "bin/bash")
        check(env.isFile) { "فایل /usr/bin/env پس از استخراج موجود نیست." }
        check(bash.isFile) { "فایل /bin/bash پس از استخراج موجود نیست." }
        // Android's File permission helpers are unreliable for rootfs mode bits.
        // Set executable bits explicitly on the real target, including symlink targets.
        try { Os.chmod(env.canonicalPath, 0x1ED) } catch (e: Throwable) {
            throw IOException("تنظیم مجوز اجرایی /usr/bin/env ناموفق بود: " + (e.message ?: "unknown"))
        }
        try { Os.chmod(bash.canonicalPath, 0x1ED) } catch (e: Throwable) {
            throw IOException("تنظیم مجوز اجرایی /bin/bash ناموفق بود: " + (e.message ?: "unknown"))
        }
        check(env.canExecute() && bash.canExecute()) {
            "مجوز اجرایی فایل‌های اصلی Debian پس از استخراج برقرار نشد."
        }
        check(countEntries(root) > 1000) { "آرشیو Debian خالی یا ناقص است." }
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
                if (child.isDirectory && !java.nio.file.Files.isSymbolicLink(child.toPath())) stack.add(child)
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
            writeText("[global]\nindex-url = " + LIARA + "\n" +
                "extra-index-url = https://mirror-pypi.runflare.com/simple\n" +
                "    https://mirror2.chabokan.net/pypi/simple/\n" +
                "    https://pypi.iranserver.com/repository/pypi/simple\n" +
                "    https://pypi.chrepo.ir/simple\n" +
                "    https://pypi.devneeds.ir/simple/\n" +
                "    https://mirror.rasanegaar.com/pypi/simple/\n" +
                "    https://pypi.org/simple\n" +
                "timeout = 60\nretries = 5\nprefer-binary = true\n")
        }
        File(root, "root/.bashrc").apply {
            parentFile?.mkdirs()
            writeText("export PIP_INDEX_URL='" + LIARA + "'\n" +
                "export PIP_EXTRA_INDEX_URL='https://mirror-pypi.runflare.com/simple https://mirror2.chabokan.net/pypi/simple/ https://pypi.iranserver.com/repository/pypi/simple https://pypi.chrepo.ir/simple https://pypi.devneeds.ir/simple/ https://mirror.rasanegaar.com/pypi/simple/ https://pypi.org/simple'\n" +
                "export PIP_DEFAULT_TIMEOUT=60\nexport PIP_RETRIES=5\n")
        }
        File(root, "root/.bash_profile").writeText("if [ -f ~/.bashrc ]; then . ~/.bashrc; fi\n" +
            "if [ -f /root/pygo-venv/bin/activate ]; then . /root/pygo-venv/bin/activate; fi\n")
    }

    fun stop() {
        try { writer?.write("exit\n"); writer?.flush() } catch (_: Throwable) {}
        try { process?.destroy() } catch (_: Throwable) {}
        process = null; writer = null
        log("Debian متوقف شد.")
    }
}

@Composable
fun LinuxTerminalScreen(currentFile: String? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var command by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }

    LaunchedEffect(PyGoLinuxRuntime.lines.size) {
        if (PyGoLinuxRuntime.lines.isNotEmpty()) listState.animateScrollToItem(PyGoLinuxRuntime.lines.lastIndex)
    }
    Column(Modifier.fillMaxSize().background(Color(0xFF18121F)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Linux · Debian", color = Color.White, fontSize = 19.sp)
                Text("Python · pip · apt · compiler · ARM64", color = Color(0xFFBDB3C8), fontSize = 11.sp)
            }
            IconButton(onClick = { help = !help }) { Icon(Icons.Filled.Terminal, contentDescription = "راهنما", tint = Color(0xFFD0BCFF)) }
        }
        if (busy && PyGoLinuxRuntime.downloadProgress > 0f && PyGoLinuxRuntime.downloadProgress < 1f) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("دریافت Debian", color = Color(0xFFE7DFF0), fontSize = 12.sp)
                    Text((PyGoLinuxRuntime.downloadProgress * 100).toInt().toString() + "٪", color = Color(0xFFD0BCFF), fontSize = 12.sp)
                }
                LinearProgressIndicator(progress = PyGoLinuxRuntime.downloadProgress, modifier = Modifier.fillMaxWidth(), color = Color(0xFFD0BCFF), trackColor = Color(0xFF45394F))
            }
        }
        if (help) ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF2C2335))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("pip install rubpy", color = Color(0xFFD0BCFF), fontSize = 12.sp)
                Text("pip install maxrubika", color = Color(0xFFD0BCFF), fontSize = 12.sp)
                Text("پکیج‌های Linux wheel و بسیاری از بسته‌های native با ابزار ساخت از سورس پشتیبانی می‌شوند. بسته‌های وابسته به کرنل یا سخت‌افزار خاص محدودیت دارند.", color = Color(0xFFCEC4D6), fontSize = 11.sp)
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
                enabled = PyGoLinuxRuntime.process?.isAlive == true && command.isNotBlank()) { Text("اجرا") }
        }
    }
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
