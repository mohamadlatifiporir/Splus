# RaspberryPy Android APK build

This branch contains a GitHub Actions build entry for the RaspberryPy project.

- Source archive: `RaspberryPy-1.0.0-source.tar.gz.b64`
- Workflow: `.github/workflows/raspberrypy-apk.yml`
- Output: `RaspberryPy-1.0.0-debug-apk` in the Actions run artifacts

The workflow first runs the Raspberry Pi API tests, then builds an installable Android debug APK using JDK 17, Android SDK 36, and Gradle. The Android app is a remote IDE/client; Python, pip, Bash, and persistent jobs execute on the Raspberry Pi.

Open the Actions tab for this repository and select **RaspberryPy Android APK** to view the build. The APK is an unsigned-for-release debug build intended for testing and sideload installation.

This build is isolated on branch `build/raspberrypy-apk`; the repository's `main` branch is not changed.
