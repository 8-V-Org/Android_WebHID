# Privacy Policy — WebHID Bridge

**Effective Date:** December 5, 2026  
**Developer:** 8V Org (`home@8-v.org`)  
**Canonical URL:** https://www.8-v.org/privacy

WebHID Bridge does **not** collect, store, transmit, or share any personal data, analytics, crash reports, or USB device telemetry with the developer or third parties.

- **USB HID Communication:** All USB Host enumeration and HID report transfers occur locally on your device between the Android OS `UsbManager` and the HTTPS WebHID configurator you choose to load (such as `https://launcher.keychron.com`).
- **Diagnostics Console:** Diagnostic logs are kept strictly in volatile memory for on-screen troubleshooting and are discarded when the app closes.
- **Permissions:** The app uses `INTERNET` (to load HTTPS WebHID web configurators) and `android.hardware.usb.host` (to communicate with connected USB HID peripherals).
