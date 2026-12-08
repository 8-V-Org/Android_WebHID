# Architecture — WebHID Bridge

## Topology
- **Source:** WebHID web application running inside `WebView` (`https://launcher.keychron.com`, `https://usevia.app`, or user-specified `https://` origin).
- **Bridge:** `assets/webhid_shim.js` injected at document start (`WebViewCompat.addDocumentStartJavaScript(..., setOf("https://*"))`) communicating with `UsbHidBridge` (`@JavascriptInterface` named `AndroidHID`).
- **Receiver / Sink:** Android `UsbManager` Host API (`android.hardware.usb.host`) communicating with the attached USB HID device's vendor interface.

## USB Host Flow
1. `navigator.hid.requestDevice(options)` -> `UsbHidBridge.requestDevice(callbackId, optionsJson)`.
2. `scanAllHidInterfaces()` enumerates `usbManager.deviceList`, filters for `USB_CLASS_HID`, and requests `PendingIntent.FLAG_MUTABLE` USB permission sequentially.
3. `inspectDeviceInterfaces()` reads `GET_DESCRIPTOR (0x22)` (temporarily claiming only non-boot `interfaceProtocol == 0` interfaces if required) and parses collections via `HidDescriptorParser`.
4. `HidFilterMatcher.matchesOptions()` applies `filters` and `exclusionFilters`.
5. `openDevice()` claims only the chosen `UsbInterface` on `ioExecutor`, starts a dedicated daemon `HID-IN` read thread on the interrupt IN endpoint, and dispatches `inputreport` events via `window.__webhid_onInputReport`.
6. `sendReport()`, `sendFeatureReport()`, and `receiveFeatureReport()` execute on `ioExecutor` using interrupt OUT endpoints or HID Class `SET_REPORT` / `GET_REPORT` control transfers.

## Security Boundaries
- `usesCleartextTraffic="false"` and `shouldOverrideUrlLoading` enforce `https://` only.
- `addDocumentStartJavaScript` is restricted to `setOf("https://*")`.
- `BroadcastReceiver` is registered with `ContextCompat.RECEIVER_NOT_EXPORTED` and explicit package-scoped `PendingIntent`.
- ProGuard/R8 keep rules preserve `UsbHidBridge` `@JavascriptInterface` methods in minified release builds.
