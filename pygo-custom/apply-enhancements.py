from pathlib import Path
import sys
root=Path(sys.argv[1])
p=root/"app/src/main/java/ir/latifipor/raspberrypy/MainActivity.kt"
s=p.read_text(encoding="utf-8")
def rep(old,new,label):
    global s
    n=s.count(old)
    if n!=1: raise SystemExit(f"{label}: expected 1, found {n}")
    s=s.replace(old,new,1)

rep("import android.content.Intent\n","import android.content.Intent\nimport android.provider.OpenableColumns\n","OpenableColumns")
rep("import androidx.activity.compose.setContent\n","import androidx.activity.compose.setContent\nimport androidx.activity.compose.rememberLauncherForActivityResult\n","launcher")
rep("import androidx.compose.material.icons.filled.PlayArrow\n","import androidx.compose.material.icons.filled.PlayArrow\nimport androidx.compose.material.icons.filled.Palette\nimport androidx.compose.material.icons.filled.FileOpen\n","icons")
rep("import androidx.compose.material3.NavigationBarItem\n","import androidx.compose.material3.NavigationBarItem\nimport androidx.compose.material3.RadioButton\n","RadioButton")
rep("import androidx.compose.ui.platform.LocalContext\n","import androidx.compose.ui.platform.LocalContext\nimport androidx.compose.foundation.isSystemInDarkTheme\n","system theme")

old='''    val context = LocalContext.current
    var darkMode by rememberSaveable { mutableStateOf(true) }
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkMode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (darkMode) {
        darkColorScheme(
            primary = Color(0xFFD0BCFF),
            onPrimary = Color(0xFF381E72),
            primaryContainer = Color(0xFF4F378B),
            onPrimaryContainer = Color(0xFFEADDFF),
            secondary = Color(0xFFCCC2DC),
            tertiary = Color(0xFFEFB8C8),
            background = Color(0xFF101118),
            surface = Color(0xFF171821),
            surfaceVariant = Color(0xFF292A35)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF6750A4),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFEADDFF),
            onPrimaryContainer = Color(0xFF21005D),
            secondary = Color(0xFF625B71),
            tertiary = Color(0xFF7D5260)
        )
    }
'''
new='''    val context = LocalContext.current
    var themeChoice by rememberSaveable { mutableStateOf("system") }
    var showThemePicker by rememberSaveable { mutableStateOf(false) }
    val darkMode = when (themeChoice) { "dark" -> true; "system" -> isSystemInDarkTheme(); else -> false }
    val colors = when (themeChoice) {
        "system" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (darkMode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else if (darkMode) darkColorScheme(primary = Color(0xFFD0BCFF), onPrimary = Color(0xFF381E72), primaryContainer = Color(0xFF4F378B), onPrimaryContainer = Color(0xFFEADDFF), secondary = Color(0xFFCCC2DC), tertiary = Color(0xFFEFB8C8), background = Color(0xFF101118), surface = Color(0xFF171821), surfaceVariant = Color(0xFF292A35))
        else lightColorScheme(primary = Color(0xFF6750A4), onPrimary = Color.White, primaryContainer = Color(0xFFEADDFF), onPrimaryContainer = Color(0xFF21005D), secondary = Color(0xFF625B71), tertiary = Color(0xFF7D5260))
        "dark" -> darkColorScheme(primary = Color(0xFFD0BCFF), onPrimary = Color(0xFF381E72), primaryContainer = Color(0xFF4F378B), onPrimaryContainer = Color(0xFFEADDFF), secondary = Color(0xFFCCC2DC), tertiary = Color(0xFFEFB8C8), background = Color(0xFF101118), surface = Color(0xFF171821), surfaceVariant = Color(0xFF292A35))
        "ocean" -> lightColorScheme(primary = Color(0xFF006A78), onPrimary = Color.White, primaryContainer = Color(0xFFB2EBF2), onPrimaryContainer = Color(0xFF002F36), secondary = Color(0xFF41666D), tertiary = Color(0xFF52617C))
        "rose" -> lightColorScheme(primary = Color(0xFF9C405D), onPrimary = Color.White, primaryContainer = Color(0xFFFFD9E2), onPrimaryContainer = Color(0xFF3E001B), secondary = Color(0xFF76565F), tertiary = Color(0xFF755B8E))
        else -> lightColorScheme(primary = Color(0xFF6750A4), onPrimary = Color.White, primaryContainer = Color(0xFFEADDFF), onPrimaryContainer = Color(0xFF21005D), secondary = Color(0xFF625B71), tertiary = Color(0xFF7D5260))
    }
'''
rep(old,new,"theme palette")
rep('''    androidx.compose.material3.MaterialTheme(colorScheme = colors) {
        androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            PyGoShell(darkMode = darkMode, onToggleTheme = { darkMode = !darkMode }, onRequestBackgroundPermission = onRequestBackgroundPermission)
        }
    }
''','''    androidx.compose.material3.MaterialTheme(colorScheme = colors, typography = PyGoUiEnhancements.typography) {
        androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            PyGoShell(darkMode = darkMode, onOpenThemeSettings = { showThemePicker = true }, onRequestBackgroundPermission = onRequestBackgroundPermission)
            if (showThemePicker) ThemePickerDialog(selected = themeChoice, onSelect = { themeChoice = it; showThemePicker = false }, onDismiss = { showThemePicker = false })
        }
    }
''',"MaterialTheme")
rep("private fun PyGoShell(darkMode: Boolean, onToggleTheme: () -> Unit, onRequestBackgroundPermission: () -> Unit)","private fun PyGoShell(darkMode: Boolean, onOpenThemeSettings: () -> Unit, onRequestBackgroundPermission: () -> Unit)","shell callback")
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
                    ?: throw IllegalStateException("امکان خواندن فایل انتخاب‌شده وجود ندارد")
                activeFile = safeName
                code = target.readText(Charsets.UTF_8)
                files = listPythonFiles(workspace)
                tab = AppTab.EDITOR
                scope.launch { snackbars.showSnackbar("فایل از حافظه گوشی وارد شد") }
            } catch (failure: Throwable) {
                scope.launch { snackbars.showSnackbar("بازکردن فایل ناموفق بود: \${failure.message ?: failure.javaClass.simpleName}") }
            }
        }
    }

    LaunchedEffect(Unit) {''',"SAF picker")
rep('''                    IconButton(onClick = onToggleTheme) {
                        Icon(
                            if (darkMode) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                            contentDescription = if (darkMode) "حالت روشن" else "حالت تاریک",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }''','''                    IconButton(onClick = onOpenThemeSettings) {
                        Icon(Icons.Filled.Palette, contentDescription = "انتخاب تم و رنگ‌بندی", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }''',"theme button")
rep('''                    onStop = {
                        scope.launch { withContext(Dispatchers.IO) { PythonRuntime.cancel() }; snackbars.showSnackbar("درخواست توقف ارسال شد") }
                    },
                    onOpenFiles = { tab = AppTab.FILES }
''','''                    onStop = {
                        scope.launch { withContext(Dispatchers.IO) { PythonRuntime.cancel() }; snackbars.showSnackbar("درخواست توقف ارسال شد") }
                    },
                    onOpenFiles = { tab = AppTab.FILES },
                    onOpenExternalFile = { externalFilePicker.launch(arrayOf("*/*")) }
''',"external picker callback")
rep('''    onRunBackground: () -> Unit,
    onStop: () -> Unit,
    onOpenFiles: () -> Unit
)''','''    onRunBackground: () -> Unit,
    onStop: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenExternalFile: () -> Unit
)''',"editor signature")
rep('''            IconButton(onClick = onOpenFiles) { Icon(Icons.Filled.Folder, contentDescription = "فایل‌ها") }
''','''            Row {
                IconButton(onClick = onOpenExternalFile) { Icon(Icons.Filled.FileOpen, contentDescription = "بازکردن فایل از حافظه گوشی") }
                IconButton(onClick = onOpenFiles) { Icon(Icons.Filled.Folder, contentDescription = "فایل‌های برنامه") }
            }
''',"editor open actions")
rep('''                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = Color(0xFFE1DDF3)),
                        placeholder = { Text("# write your Python code...", color = Color(0xFF77798C), fontFamily = FontFamily.Monospace) },
''','''                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp, color = Color(0xFFE1DDF3)),
                        visualTransformation = PythonSyntaxTransformation(),
                        placeholder = { Text("# write your Python code...", color = Color(0xFF77798C), fontFamily = FontFamily.Monospace) },
''',"syntax highlighting")

s += '''

@Composable
private fun ThemePickerDialog(selected: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf("system" to "هماهنگ با تنظیمات گوشی", "light" to "روشن", "dark" to "تاریک", "violet" to "بنفش PyGo", "ocean" to "آبی اقیانوسی", "rose" to "صورتی رز")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ظاهر و رنگ‌بندی") },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onSelect(value) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected == value, onClick = { onSelect(value) })
                        Text(label, modifier = Modifier.padding(start = 9.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } }
    )
}
'''
p.write_text(s,encoding="utf-8")

sp=root/"app/src/main/java/ir/latifipor/raspberrypy/PythonRunnerService.kt"
svc=sp.read_text(encoding="utf-8")
if "import android.app.PendingIntent" not in svc:
    svc=svc.replace("import android.app.NotificationManager\n","import android.app.NotificationManager\nimport android.app.PendingIntent\n")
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
if svc.count(old)!=1: raise SystemExit(f"notification builder: expected 1, found {svc.count(old)}")
sp.write_text(svc.replace(old,new,1),encoding="utf-8")
print("PyGo Material 3 enhancements applied.")
