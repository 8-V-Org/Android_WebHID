# WebHID Bridge (`org.eightv.webhid`)

[![Android WebHID Build & Play Release](https://github.com/8-V-Org/Android_WebHID/actions/workflows/android-release.yml/badge.svg)](https://github.com/8-V-Org/Android_WebHID/actions/workflows/android-release.yml)

An open-source Android USB Host WebHID bridge built with Kotlin, Jetpack Compose, and `androidx.webkit`. Designed for Android tablets and phones (such as the **Samsung Galaxy Tab S9+** on Android 16) to enable browser-based WebHID hardware configurators (including **Keychron Launcher** and **VIA**) over USB-C or a 2.4 GHz USB dongle without requiring root or a PC.

## Key Features
- **Document-Start WebHID Polyfill (`navigator.hid`):** Injects `webhid_shim.js` via `WebViewCompat.addDocumentStartJavaScript` with HTTPS enforcement before page feature detection runs.
- **Grouped Device Picker & Per-Interface Claiming:** Groups matching HID interfaces by physical USB device (with an optional per-interface override) and claims only the vendor configuration interface (`0xFFxx`, e.g., `0xFFC1` / `0xFF60`) while leaving the boot mouse/keyboard interface untouched so cursor control remains active.
- **Optional Shizuku Auto-Grant:** Automatically grants Android USB Host permission via `IUsbManager.grantDevicePermission` when [Shizuku](https://shizuku.rikka.app/) is running and authorized, falling back to Android's standard USB prompt otherwise.
- **Full HID Report Descriptor Parsing:** Parses `GET_DESCRIPTOR (0x22)` including Global `PUSH`/`POP` state stacks, 4-byte extended usages, `USAGE_MINIMUM`, Report IDs, and report byte sizes.
- **W3C WebHID Filter & Exclusion Filter Support:** Accurately filters by `vendorId`, `productId`, `usagePage`, `usage`, and `exclusionFilters`.
- **Switchable Diagnostics & Crash Capture:** Persisted **Debug** and **Packets** toggles, full WebView error hooks, and automatic `last_crash.log` capture.

## Usage with a Keychron Mouse (or VIA Device)
1. Connect your Keychron mouse (via USB-C cable) or its **2.4 GHz USB receiver** to your Android tablet/phone. *(Bluetooth is not supported for editing by Keychron Launcher or unrooted Android.)*
2. Launch **WebHID Bridge** (`https://launcher.keychron.com` loads by default; tap **URL** to switch to `https://usevia.app` or another `https://` configurator).
3. Tap **Connect** inside the web configurator (or **Scan USB** in the top bar) and approve the USB permission prompt (or let Shizuku auto-grant).
4. Select your device in **Select USB HID Device**.
5. Remap buttons, DPI, polling rate, or macros—changes save directly to the device's onboard flash memory and persist even when you switch back to Bluetooth.

## Building Locally
```powershell
# Run unit tests
.\gradlew.bat testDebugUnitTest

# Build debug APK
.\gradlew.bat assembleDebug

# Build signed release APK and AAB (requires keystore.properties or WEBHID_* env vars)
.\gradlew.bat assembleRelease bundleRelease
```

## CI/CD & Agentic Issue Automation
- **CI & Protected Play Releases ([android-release.yml](.github/workflows/android-release.yml)):** Every PR and push to `main` runs unit tests and debug builds with zero secrets. Signed release builds and Google Play Console uploads run only on `main` / `v*` tags / `workflow_dispatch` inside the isolated `play-release` GitHub Environment.
- **Gemini CLI Agent ([gemini-agent.yml](.github/workflows/gemini-agent.yml)):** Maintainers can label an issue with `agent-fix` or comment `@gemini-cli <instructions>` to have `google-github-actions/run-gemini-cli` implement a fix, run `./gradlew testDebugUnitTest`, and open a **Draft PR** for human review.

## Contributing & Security
- Contributions are welcome! See [CONTRIBUTING.md](CONTRIBUTING.md).
- Licensed under [Apache-2.0](LICENSE).
- To report a security issue, see [SECURITY.md](SECURITY.md).
- Architecture & privacy details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | [docs/PRIVACY_POLICY.md](docs/PRIVACY_POLICY.md).
