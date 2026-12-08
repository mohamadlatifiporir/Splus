# PyGo Linux runtime

This module adds a Debian userland to PyGo using PRoot (no device root required).

- Debian ARM64 and ARMv7 root filesystems are downloaded on first launch and verified against their published SHA-512 hashes before extraction.
- PRoot is staged as an architecture-specific native library by the Android build workflow.
- **PyPI (`https://pypi.org/simple`) is the default package index.**
- PyGo's package installer retries failed installs sequentially against Runflare, Chabokan, and Liara mirrors. It does not configure all mirrors as simultaneous extra indexes.
- Explicit pip index options such as `-i`, `--index-url`, `--extra-index-url`, and `--no-index` are respected and are never replaced by automatic fallback.
- The interactive Debian terminal exposes `pip`, `pip3`, and `pygo-pip` launchers with the same PyPI-first fallback behavior. Direct `python -m pip` commands use the configured PyPI default and continue to honor pip's explicit command-line options.
- pip uses bounded network settings (20-second timeout and one retry per index) so a dead mirror does not stall the installer for several minutes.
- The terminal is an interactive Bash process with streaming stdout/stderr.

Important: PRoot provides a Linux userspace, not a Linux kernel. Kernel modules, systemd, and hardware features requiring root are not supported. Android storage is exposed only through the app's private workspace bind at `/mnt/pygo`; broader storage access must be granted separately through Android's Storage Access Framework.
