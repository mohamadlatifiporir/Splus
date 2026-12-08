# PyGo Linux runtime

This module adds a Debian userland to PyGo using PRoot (no device root required).

- Debian ARM64 rootfs is downloaded on first launch from TermuxPRoot/root.images.
- The archive is verified against the repository's published SHA-512 before extraction.
- PRoot is a static upstream release and is staged into Android assets by the GitHub Actions workflow.
- pip is configured to use the Liara PyPI mirror by default.
- The terminal is an interactive Bash process with streaming stdout/stderr.

Important: PRoot provides a Linux userspace, not a Linux kernel. Kernel modules, systemd, and hardware features requiring root are not supported. Android storage is exposed only through the app's private workspace bind at /mnt/pygo; broader storage access must be granted separately through Android's Storage Access Framework.
