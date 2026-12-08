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
