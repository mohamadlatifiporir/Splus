from pathlib import Path
import re, sys
root=Path(sys.argv[1])
p=root/'app/src/main/java/ir/latifipor/raspberrypy/MainActivity.kt'
s=p.read_text(encoding='utf-8')
def rep(old,new,label):
 global s
 n=s.count(old)
 if n!=1: raise SystemExit(f'{label}: expected 1, found {n}')
 s=s.replace(old,new,1)
rep('import android.content.Intent\n','import android.content.Intent\nimport android.provider.OpenableColumns\n','OpenableColumns')
rep('import androidx.activity.compose.setContent\n','import androidx.activity.compose.setContent\nimport androidx.activity.compose.rememberLauncherForActivityResult\nimport androidx.documentfile.provider.DocumentFile\n','activity result launcher')
rep('import androidx.compose.material.icons.filled.PlayArrow\n','import androidx.compose.material.icons.filled.PlayArrow\nimport androidx.compose.material.icons.filled.Palette\nimport androidx.compose.material.icons.filled.FileOpen\nimport androidx.compose.material.icons.filled.FolderOpen\nimport androidx.compose.material.icons.filled.CreateNewFolder\nimport androidx.compose.material.icons.filled.Refresh\n','icons')
rep('import androidx.compose.material3.NavigationBarItem\n','import androidx.compose.material3.NavigationBarItem\nimport androidx.compose.material3.RadioButton\n','RadioButton')
rep('import androidx.compose.material3.darkColorScheme\n','import androidx.compose.material3.darkColorScheme\nimport androidx.compose.material3.dynamicDarkColorScheme\nimport androidx.compose.material3.dynamicLightColorScheme\n','dynamic color imports')
rep('import androidx.compose.ui.platform.LocalContext\n','import androidx.compose.ui.platform.LocalContext\nimport androidx.compose.foundation.isSystemInDarkTheme\n','system theme')
rep('''    var darkMode by rememberSaveable { mutableStateOf(preferences.getBoolean("dark_mode", false)) }
''','''    var themeChoice by rememberSaveable { mutableStateOf(preferences.getString("theme_mode", "system") ?: "system") }
    var showThemePicker by rememberSaveable { mutableStateOf(false) }
    val systemDarkMode = isSystemInDarkTheme()
    val darkMode = when (themeChoice) { "dark" -> true; "system" -> systemDarkMode; else -> false }
''','theme preference')
s,n=re.subn(r'    val typography = Typography\(\)\.copy\([\s\S]*?\n    \)\n','    val typography = PyGoUiEnhancements.typography\n',s,count=1)
if n!=1: raise SystemExit(f'typography block expected 1, found {n}')
rep('''    val colors = if (darkMode) PyGoDarkColors else PyGoLightColors
''','''    val colors = when (themeChoice) {
        "system" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { if (darkMode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context) } else if (darkMode) PyGoDarkColors else PyGoLightColors
        "dark" -> PyGoDarkColors
        "ocean" -> lightColorScheme(primary = Color(0xFF006A78), onPrimary = Color.White, primaryContainer = Color(0xFFB2EBF2), onPrimaryContainer = Color(0xFF002F36), secondary = Color(0xFF41666D), tertiary = Color(0xFF52617C))
        "rose" -> lightColorScheme(primary = Color(0xFF9C405D), onPrimary = Color.White, primaryContainer = Color(0xFFFFD9E2), onPrimaryContainer = Color(0xFF3E001B), secondary = Color(0xFF76565F), tertiary = Color(0xFF755B8E))
        else -> PyGoLightColors
    }
''','theme color schemes')
rep('''                onToggleTheme = {
                    darkMode = !darkMode
                    preferences.edit().putBoolean("dark_mode", darkMode).apply()
                },''','''                onToggleTheme = { showThemePicker = true },''','theme dialog callback')
rep('''                onRequestBackgroundPermission = onRequestBackgroundPermission
            )
        }
''','''                onRequestBackgroundPermission = onRequestBackgroundPermission
            )
            if (showThemePicker) ThemePickerDialog(
                selected = themeChoice, english = english,
                onSelect = { choice ->
                    themeChoice = choice
                    val selectedDark = when (choice) { "dark" -> true; "system" -> systemDarkMode; else -> false }
                    preferences.edit().putString("theme_mode", choice).putBoolean("dark_mode", selectedDark).apply()
                    showThemePicker = false
                },
                onDismiss = { showThemePicker = false }
            )
        }
''','theme dialog placement')
rep('''    val snackbars = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {''','''    val snackbars = remember { SnackbarHostState() }
    val externalFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "imported.py"
                val safeName = displayName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "imported.py" }
                val target = safeWorkspaceFile(workspace, safeName)
                target.parentFile?.mkdirs()
                context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                    ?: throw IllegalStateException("Unable to read the selected file")
                activeFile = safeName
                code = target.readText(Charsets.UTF_8)
                files = listPythonFiles(workspace)
                tab = AppTab.EDITOR
                scope.launch { snackbars.showSnackbar(msg("فایل از حافظه گوشی وارد شد", "File imported from device storage", english)) }
            } catch (failure: Throwable) {
                scope.launch { snackbars.showSnackbar(msg("بازکردن فایل ناموفق بود", "Could not open file", english)) }
            }
        }
    }

    LaunchedEffect(Unit) {''','SAF file import')
rep('''                    }, onOpenFiles = { tab = AppTab.FILES }
''','''                    }, onOpenFiles = { tab = AppTab.FILES },
                    onOpenExternalFile = { externalFilePicker.launch(arrayOf("*/*")) },
                    onOpenLinuxTerminal = { context.startActivity(Intent(context, LinuxTerminalActivity::class.java)) }
''','external file callback')
rep('''    onStop: () -> Unit,
    onOpenFiles: () -> Unit
) {''','''    onStop: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenExternalFile: () -> Unit,
    onOpenLinuxTerminal: () -> Unit
) {''','editor signature')
rep('''            IconButton(onClick = onOpenFiles) { Icon(Icons.Filled.Folder, contentDescription = tr("فایل‌ها", "Files")) }
''','''            Row {
                IconButton(onClick = onOpenExternalFile) { Icon(Icons.Filled.FileOpen, contentDescription = tr("بازکردن فایل از حافظه گوشی", "Open file from device storage")) }
                IconButton(onClick = onOpenFiles) { Icon(Icons.Filled.Folder, contentDescription = tr("فایل‌های PyGo", "PyGo files")) }
                TextButton(onClick = onOpenLinuxTerminal) { Text("Linux") }
            }
''','external file button')
rep('textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = Color(0xFFEAE4F2)),',
    'textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp, color = Color(0xFFEAE4F2)),\n                         visualTransformation = PythonSyntaxTransformation(),',
    'syntax highlighting')
s += '''

@Composable
private fun ThemePickerDialog(selected: String, english: Boolean, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(
        "system" to msg("هماهنگ با تنظیمات گوشی", "System default", english),
        "light" to msg("روشن", "Light", english),
        "dark" to msg("تاریک", "Dark", english),
        "violet" to msg("بنفش PyGo", "PyGo violet", english),
        "ocean" to msg("آبی اقیانوسی", "Ocean blue", english),
        "rose" to msg("صورتی رز", "Rose pink", english)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(msg("ظاهر و رنگ‌بندی", "Appearance and colors", english)) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onSelect(value) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected == value, onClick = { onSelect(value) })
                        Text(label, modifier = Modifier.padding(start = 9.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(msg("بستن", "Close", english)) } }
    )
}
'''
rep('''                    IconButton(onClick = onToggleTheme) {
                        Icon(if (darkMode) Icons.Filled.LightMode else Icons.Filled.DarkMode, contentDescription = tr("تغییر پوسته", "Toggle theme"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
''','''                    IconButton(onClick = onToggleTheme) {
                        Icon(Icons.Filled.Palette, contentDescription = tr("انتخاب تم", "Choose theme"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
''','theme palette icon')
# Reduce non-essential explanatory copy while keeping controls and errors.
for old in [
    '                        Text("استودیوی پایتون روی گوشی", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)\n',
    '                Text("محیط محلی · بدون نیاز به رزبری‌پای", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)\n',
    '            Text("Android Shell + Python REPL + pip", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)\n',
    '            Text("پکیج‌های آماده + نصب آنلاین کتابخانه‌های سازگار با Android", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)\n',
    '                Text("نام کتابخانه را وارد کن؛ نصب و وابستگی‌ها خودکار مدیریت می‌شوند. اینترنت فقط هنگام دانلود پکیج لازم است.", color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .88f), fontSize = 12.sp)\n',
    '            Text("ذخیره‌شده در فضای خصوصی برنامه", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)\n',
    '            Text("نکته: پکیج‌های دارای کد native باید wheel مخصوص Android و معماری گوشی داشته باشند؛ اگر چنین wheelای در مخزن‌ها موجود نباشد، pip پیام خطای سازگاری نشان می‌دهد.", modifier = Modifier.padding(15.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)\n'
]:
    s=s.replace(old, '')
# Use Liara PyPI as the primary index; keep PyPI and Chaquopy as fallbacks.
runtime_path = root/'app/src/main/python/runtime.py'
runtime = runtime_path.read_text(encoding='utf-8')
old_pip = '''        "--only-binary=:all:",
        "--target", str(PACKAGE_DIR),
        "--extra-index-url", "https://chaquo.com/pypi-17.2/",
'''
new_pip = '''        "--only-binary=:all:",
        "--target", str(PACKAGE_DIR),
        "--index-url", "https://package-mirror.liara.ir/repository/pypi/simple",
        "--extra-index-url", "https://chaquo.com/pypi-17.2/",
        "--timeout", "10",
        "--retries", "1",
        "--prefer-binary",
'''
if runtime.count(old_pip) != 1:
    raise SystemExit(f"Liara pip mirror patch expected 1 match, found {runtime.count(old_pip)}")
runtime_path.write_text(runtime.replace(old_pip, new_pip, 1), encoding='utf-8')
# Add Android's Storage Access Framework helper for user-selected folders.
# Add a compact new-folder action in the PyGo workspace root.
rep('''    var deleteTarget by remember { mutableStateOf<String?>(null) }
''','''    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by rememberSaveable { mutableStateOf("NewFolder") }
    val context = LocalContext.current
    var selectedStorageTree by rememberSaveable {
        mutableStateOf(context.getSharedPreferences("pygo_storage", 0).getString("tree_uri", null))
    }
    val storageTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                selectedStorageTree = uri.toString()
                context.getSharedPreferences("pygo_storage", 0).edit().putString("tree_uri", uri.toString()).apply()
            } catch (_: Throwable) { }
        }
    }
''','workspace folder state')
rep('''                IconButton(onClick = onRefresh) { Icon(Icons.Filled.CheckCircle, contentDescription = tr("تازه‌سازی", "Refresh")) }
                IconButton(onClick = onNewFile) { Icon(Icons.Filled.Add, contentDescription = tr("فایل جدید", "New file")) }
''','''                IconButton(onClick = { storageTreePicker.launch(null) }) { Icon(Icons.Filled.FolderOpen, contentDescription = tr("انتخاب پوشه حافظه", "Choose storage folder")) }
                IconButton(onClick = { showNewFolderDialog = true }) { Icon(Icons.Filled.CreateNewFolder, contentDescription = tr("پوشه جدید", "New folder")) }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = tr("تازه‌سازی", "Refresh")) }
                IconButton(onClick = onNewFile) { Icon(Icons.Filled.Add, contentDescription = tr("فایل جدید", "New file")) }
''','workspace folder button')
rep('''    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(tr("حذف فایل", "Delete file")) },
            text = { Text(if (LocalEnglish.current) "Delete ${deleteTarget}?" else "فایل ${deleteTarget} حذف شود؟") },
            confirmButton = { TextButton(onClick = { deleteTarget?.let(onDelete); deleteTarget = null }) { Text(tr("حذف", "Delete")) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(tr("لغو", "Cancel")) } }
        )
    }
''','''    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(tr("حذف فایل", "Delete file")) },
            text = { Text(if (LocalEnglish.current) "Delete ${deleteTarget}?" else "فایل ${deleteTarget} حذف شود؟") },
            confirmButton = { TextButton(onClick = { deleteTarget?.let(onDelete); deleteTarget = null }) { Text(tr("حذف", "Delete")) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(tr("لغو", "Cancel")) } }
        )
    }
    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(tr("پوشه جدید", "New folder")) },
            text = { OutlinedTextField(value = newFolderName, onValueChange = { newFolderName = it }, singleLine = true, label = { Text(tr("نام پوشه", "Folder name")) }) },
            confirmButton = {
                TextButton(onClick = {
                    val name = newFolderName.trim()
                    if (name.isNotBlank() && name !in listOf(".", "..") && !name.contains("/") && !name.contains("\\\\")) {
                        val selectedTree = selectedStorageTree?.let { androidx.documentfile.provider.DocumentFile.fromTreeUri(context, android.net.Uri.parse(it)) }
                        if (selectedTree != null) selectedTree.createDirectory(name) else File(workspace, name).mkdirs()
                        onRefresh()
                    }
                    showNewFolderDialog = false
                }) { Text(tr("ایجاد", "Create")) }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text(tr("لغو", "Cancel")) } }
        )
    }
''','workspace folder dialog')
gradle_path = root/'app/build.gradle.kts'
gradle_text = gradle_path.read_text(encoding='utf-8')
dependency = '    implementation("androidx.documentfile:documentfile:1.0.1")'
if dependency not in gradle_text:
    gradle_text = gradle_text.replace('dependencies {', 'dependencies {\n'+dependency, 1)
    gradle_path.write_text(gradle_text, encoding='utf-8')

# Add the optional Debian/PRoot Linux terminal activity.
linux_source = Path("pygo-custom/linux/LinuxTerminalActivity.kt")
if not linux_source.is_file():
    raise SystemExit("Missing PyGo Linux terminal source")
linux_target = root / "app/src/main/java/ir/latifipor/raspberrypy/LinuxTerminalActivity.kt"
linux_target.parent.mkdir(parents=True, exist_ok=True)
linux_target.write_text(linux_source.read_text(encoding="utf-8"), encoding="utf-8")

linux_gradle = root / "app/build.gradle.kts"
linux_build = linux_gradle.read_text(encoding="utf-8")
linux_dependency = '    implementation("org.apache.commons:commons-compress:1.27.1")'
if linux_dependency not in linux_build:
    linux_build = linux_build.replace("dependencies {", "dependencies {\\n" + linux_dependency, 1)
    linux_gradle.write_text(linux_build, encoding="utf-8")

manifest_path = root / "app/src/main/AndroidManifest.xml"
manifest = manifest_path.read_text(encoding="utf-8")
activity_line = '        <activity android:name=".LinuxTerminalActivity" android:exported="false" android:screenOrientation="unspecified" />'
if activity_line not in manifest:
    if "</application>" not in manifest:
        raise SystemExit("Android manifest application closing tag missing")
    manifest = manifest.replace("</application>", activity_line + "\\n    </application>", 1)
    manifest_path.write_text(manifest, encoding="utf-8")

p.write_text(s,encoding='utf-8')
sp=root/'app/src/main/java/ir/latifipor/raspberrypy/PythonRunnerService.kt'
svc=sp.read_text(encoding='utf-8')
if 'import android.app.PendingIntent' not in svc:
 svc=svc.replace('import android.app.NotificationManager\n','import android.app.NotificationManager\nimport android.app.PendingIntent\n')
old='''    private fun buildNotification(message: String, ongoing: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("PyGo")
            .setContentText(message)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
'''
new='''    private fun buildNotification(message: String, ongoing: Boolean): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (ongoing) "PyGo · اجرای فعال پایتون" else "PyGo · اجرای پایان‌یافته")
            .setContentText(message)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (ongoing) {
            val stopIntent = Intent(this, PythonRunnerService::class.java).apply { action = ACTION_STOP }
            val pending = PendingIntent.getService(this, 7313, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(android.R.drawable.ic_media_pause, "توقف اجرا", pending)
        }
        return builder.build()
    }
'''
if svc.count(old)!=1: raise SystemExit(f'notification builder expected 1, found {svc.count(old)}')
sp.write_text(svc.replace(old,new,1),encoding='utf-8')
print('PyGo Material 3 enhancements applied.')

# Release policy: verified APK publication does not depend on hosted emulator availability.

# Liara mirrors PyPI; Chaquopy remains the Android-wheel fallback. Keep network retries bounded.
