from pathlib import Path
import re
import sys

root = Path(sys.argv[1])
main_path = root / "app/src/main/java/ir/latifipor/raspberrypy/MainActivity.kt"
source = main_path.read_text(encoding="utf-8")

def once(old, new, label):
    global source
    count = source.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected exactly one match, got {count}")
    source = source.replace(old, new, 1)

once(
    "private enum class AppTab { HOME, EDITOR, TERMINAL, PACKAGES, FILES }",
    "private enum class AppTab { HOME, EDITOR, TERMINAL, PACKAGES, FILES, LINUX }",
    "Linux navigation destination"
)
once(
    "AppTab.FILES -> Icon(Icons.Filled.Folder, contentDescription = null)",
    "AppTab.FILES -> Icon(Icons.Filled.Folder, contentDescription = null)\n                                AppTab.LINUX -> Icon(Icons.Filled.Terminal, contentDescription = null)",
    "Linux navigation icon"
)
once(
    '    AppTab.FILES -> msg("فایل‌ها", "Files", english)\n',
    '    AppTab.FILES -> msg("فایل‌ها", "Files", english)\n    AppTab.LINUX -> "Linux"\n',
    "Linux navigation title"
)
once(
    "                AppTab.FILES -> FilesScreen(",
    "                AppTab.LINUX -> LinuxTerminalScreen(currentFile = File(workspace, activeFile).absolutePath)\n                AppTab.FILES -> FilesScreen(",
    "Linux screen route"
)
once(
    "            LocalLayoutDirection provides if (english) LayoutDirection.Ltr else LayoutDirection.Rtl\n",
    "            LocalLayoutDirection provides if (english) LayoutDirection.Ltr else LayoutDirection.Rtl,\n"
    "            androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.bodyMedium.copy(fontFamily = PyGoUiEnhancements.fontFamily)\n",
    "global Vazirmatn text style"
)
run_package_old = """    fun runPackageInstall(spec: String) {
        if (!engineReady || packageBusy) return
        packageBusy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { PythonRuntime.installPackage(spec) }
            output = formatPythonResult(result, english)
            packageBusy = false
            packageCatalog = withContext(Dispatchers.IO) { PythonRuntime.getPackageCatalog() }
            snackbars.showSnackbar(if (result.optBoolean("success")) msg("نصب کتابخانه تمام شد", "Package installation completed", english) else msg("نصب کتابخانه ناموفق بود", "Package installation failed", english))
        }
    }"""
run_package_new = """    fun runPackageInstall(spec: String) {
        if (!engineReady || packageBusy) return
        val requirement = spec.trim()
        if (requirement.isBlank()) return
        packageBusy = true
        tab = AppTab.LINUX
        output = msg("در حال آماده‌سازی Debian برای نصب کتابخانه…", "Preparing Debian to install this package…", english)
        PyGoLinuxRuntime.queuePackageInstall(requirement)
        scope.launch {
            try {
                if (PyGoLinuxRuntime.process?.isAlive != true) {
                    withContext(Dispatchers.IO) { PyGoLinuxRuntime.start(context) }
                }
            } catch (failure: Throwable) {
                val message = failure.message ?: failure.javaClass.simpleName
                PyGoLinuxRuntime.log("ERROR: " + message)
                snackbars.showSnackbar(msg("راه‌اندازی Debian ناموفق بود: $message", "Could not start Debian: $message", english))
            } finally {
                packageBusy = false
            }
        }
    }"""
once(run_package_old, run_package_new, "Debian-native package installation callback")

terminal_pip_old = """                                            command.startsWith("python ") || command.startsWith("python3 ") || command.startsWith("pip ") -> PythonRuntime.runTerminalCommand(command)"""
terminal_pip_new = """                                            command.startsWith("pip install ") -> {
                                                val spec = command.removePrefix("pip install ").trim()
                                                PyGoLinuxRuntime.queuePackageInstall(spec)
                                                if (PyGoLinuxRuntime.process?.isAlive != true) PyGoLinuxRuntime.start(context)
                                                JSONObject().put("success", true).put("output", msg("نصب در Debian لینوکس در صف اجرا قرار گرفت.", "Package installation queued in Debian Linux.", english)).toString()
                                            }
                                            command.startsWith("python ") || command.startsWith("python3 ") || command.startsWith("pip ") -> PythonRuntime.runTerminalCommand(command)"""
once(terminal_pip_old, terminal_pip_new, "Linux pip command routing")

package_caption_old = """Text(tr("مدیریت پکیج‌های آماده و نصب با pip", "Manage built-in packages and install with pip"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)"""
package_caption_new = """Text(tr("نصب در Debian لینوکس؛ پشتیبانی از وابستگی‌های native و ARM64", "Install in Debian Linux, including native ARM64 dependencies"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)"""
if package_caption_old in source:
    once(package_caption_old, package_caption_new, "Linux package manager caption")

main_path.write_text(source, encoding="utf-8")

gradle_path = root / "app/build.gradle.kts"
gradle = gradle_path.read_text(encoding="utf-8")
packaging = '''    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
'''
if "useLegacyPackaging" not in gradle:
    marker = "}\n\nchaquopy {"
    if gradle.count(marker) != 1:
        raise SystemExit("Could not locate Android Gradle block to enable native library extraction")
    gradle = gradle.replace(marker, packaging + "}\n\nchaquopy {", 1)
    gradle_path.write_text(gradle, encoding="utf-8")

manifest_path = root / "app/src/main/AndroidManifest.xml"
manifest = manifest_path.read_text(encoding="utf-8")
if 'android:extractNativeLibs="true"' not in manifest:
    manifest, changed = re.subn(r"<application\b", '<application android:extractNativeLibs="true"', manifest, count=1)
    if changed != 1:
        raise SystemExit("Could not enable native library extraction in AndroidManifest.xml")
    manifest_path.write_text(manifest, encoding="utf-8")

assert "AppTab.LINUX -> LinuxTerminalScreen" in main_path.read_text(encoding="utf-8")
assert "useLegacyPackaging = true" in gradle_path.read_text(encoding="utf-8")
print("PyGo Linux tab, native PRoot extraction and global Vazirmatn style configured.")
gradle_path = root / "app/build.gradle.kts"
gradle = gradle_path.read_text(encoding="utf-8")
document_file_dependency = '    implementation("androidx.documentfile:documentfile:1.0.1")'
commons_dependency = '    implementation("org.apache.commons:commons-compress:1.27.1")'
if "dependencies {" not in gradle:
    raise SystemExit("Could not locate app Gradle dependencies block")
for dependency in (document_file_dependency, commons_dependency):
    if dependency not in gradle:
        gradle = gradle.replace("dependencies {", "dependencies {\n" + dependency, 1)
gradle_path.write_text(gradle, encoding="utf-8")

linux_source = Path("pygo-custom/linux/LinuxTerminalActivity.kt")
if not linux_source.is_file():
    raise SystemExit("Missing PyGo Linux terminal source")
linux_target = root / "app/src/main/java/ir/latifipor/raspberrypy/LinuxTerminalActivity.kt"
linux_target.parent.mkdir(parents=True, exist_ok=True)
linux_target.write_text(linux_source.read_text(encoding="utf-8"), encoding="utf-8")

manifest_path = root / "app/src/main/AndroidManifest.xml"
manifest = manifest_path.read_text(encoding="utf-8")
activity_line = '        <activity android:name=".LinuxTerminalActivity" android:exported="false" android:screenOrientation="unspecified" />'
if activity_line not in manifest:
    if "</application>" not in manifest:
        raise SystemExit("Android manifest application closing tag missing")
    manifest = manifest.replace("</application>", activity_line + "\n    </application>", 1)
    manifest_path.write_text(manifest, encoding="utf-8")

assert document_file_dependency in gradle_path.read_text(encoding="utf-8")
assert commons_dependency in gradle_path.read_text(encoding="utf-8")
assert linux_target.is_file()
assert activity_line in manifest_path.read_text(encoding="utf-8")
print("PyGo Linux terminal, Debian extraction dependencies and storage folder permissions configured.")

