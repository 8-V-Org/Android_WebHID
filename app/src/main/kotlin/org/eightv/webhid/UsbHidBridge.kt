package org.eightv.webhid

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread

data class HidInterfaceCandidate(
    val id: String,
    val usbDevice: UsbDevice,
    val usbInterface: UsbInterface,
    val vendorId: Int,
    val productId: Int,
    val productName: String,
    val collections: List<ParsedHidCollection>,
    val usesReportIds: Boolean,
    val maxInputReportBytes: Int = 64,
    val maxFeatureReportBytes: Int = 64,
) {
    fun isVendorInterface(): Boolean =
        collections.any { it.usagePage >= 0xFF00 } || usbInterface.interfaceProtocol == 0

    fun toWebHidJson(opened: Boolean): JSONObject = JSONObject().apply {
        put("id", id)
        put("vendorId", vendorId)
        put("productId", productId)
        put("productName", productName)
        put("opened", opened)
        put("collections", JSONArray().apply { collections.forEach { put(it.toJson()) } })
    }
}

class UsbHidBridge(
    private val context: Context,
    private val onShowDevicePicker: (
        candidates: List<HidInterfaceCandidate>,
        filterJson: String,
        onSelected: (List<HidInterfaceCandidate>) -> Unit,
    ) -> Unit,
) {
    companion object {
        const val ACTION_USB_PERMISSION = "org.eightv.webhid.USB_PERMISSION"
        private const val USB_TIMEOUT_MS = 1000
    }

    var debugTelemetryEnabled: Boolean
        get() = TelemetryLogger.isVerboseEnabled
        set(value) { TelemetryLogger.setVerboseEnabled(value) }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "UsbHidBridge-IO").apply { isDaemon = true }
    }
    private var webView: WebView? = null
    private var receiverRegistered = false

    private val knownCandidates = ConcurrentHashMap<String, HidInterfaceCandidate>()
    private val grantedIds = ConcurrentHashMap.newKeySet<String>()
    private val openSessions = ConcurrentHashMap<String, OpenHidSession>()
    private val pendingPermissionCallbacks = ConcurrentHashMap<Int, (Boolean) -> Unit>()

    private data class OpenHidSession(
        val candidate: HidInterfaceCandidate,
        val connection: UsbDeviceConnection,
        val inEndpoint: UsbEndpoint?,
        val outEndpoint: UsbEndpoint?,
        @Volatile var running: Boolean = true,
        var readThread: Thread? = null,
    )

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = getParcelableDevice(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    TelemetryLogger.info("USB", "USB permission result: device=${device?.productName} (id=${device?.deviceId}) granted=$granted")
                    if (device != null) {
                        pendingPermissionCallbacks.remove(device.deviceId)?.invoke(granted)
                    }
                }

                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = getParcelableDevice(intent) ?: return
                    TelemetryLogger.info("USB", "USB attached: ${device.productName} (VID=0x${device.vendorId.toHex4()} PID=0x${device.productId.toHex4()})")
                    ioExecutor.execute {
                        if (usbManager.hasPermission(device) || ShizukuUsbHelper.tryAutoGrantUsbPermission(context, usbManager, device)) {
                            val cands = inspectDeviceInterfaces(device)
                            cands.forEach { cand ->
                                knownCandidates[cand.id] = cand
                                if (grantedIds.contains(cand.id)) {
                                    dispatchJsEvent("window.__webhid_onConnect", cand.toWebHidJson(false))
                                }
                            }
                        }
                    }
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = getParcelableDevice(intent) ?: return
                    TelemetryLogger.info("USB", "USB detached: ${device.productName} (VID=0x${device.vendorId.toHex4()} PID=0x${device.productId.toHex4()})")
                    val prefix = "${device.deviceId}:"
                    knownCandidates.keys.filter { it.startsWith(prefix) }.forEach { id ->
                        closeSessionInternal(id)
                        knownCandidates.remove(id)
                        dispatchJsEvent("window.__webhid_onDisconnect", JSONObject().put("id", id))
                    }
                }
            }
        }
    }

    fun attachWebView(wv: WebView) {
        this.webView = wv
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(ACTION_USB_PERMISSION)
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(context, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
            TelemetryLogger.info("USB", "UsbHidBridge attached and BroadcastReceiver registered.")
        }
    }

    fun detach() {
        openSessions.keys.toList().forEach { closeSessionInternal(it) }
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(usbReceiver)
            } catch (e: IllegalArgumentException) {
                TelemetryLogger.warn("USB", "Receiver already unregistered: ${e.message}")
            }
            receiverRegistered = false
        }
        ioExecutor.shutdownNow()
    }

    fun scanAllHidInterfaces(onComplete: (List<HidInterfaceCandidate>) -> Unit) {
        ioExecutor.execute {
            val devices = usbManager.deviceList.values.toList()
            TelemetryLogger.info("USB", "Scanning ${devices.size} attached USB device(s)...")
            if (devices.isEmpty()) {
                onComplete(emptyList())
                return@execute
            }

            val hidDevices = devices.filter { dev ->
                (0 until dev.interfaceCount).any { dev.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_HID }
            }
            TelemetryLogger.info("USB", "Found ${hidDevices.size} USB device(s) exposing HID interfaces.")
            if (hidDevices.isEmpty()) {
                onComplete(emptyList())
                return@execute
            }

            fun processIndex(idx: Int, acc: MutableList<HidInterfaceCandidate>) {
                if (idx >= hidDevices.size) {
                    acc.forEach { knownCandidates[it.id] = it }
                    onComplete(acc)
                    return
                }
                val dev = hidDevices[idx]
                ensurePermission(dev) { granted ->
                    ioExecutor.execute {
                        if (granted) {
                            acc.addAll(inspectDeviceInterfaces(dev))
                        } else {
                            TelemetryLogger.error("USB", "Permission denied for ${dev.productName} (VID=0x${dev.vendorId.toHex4()} PID=0x${dev.productId.toHex4()})")
                        }
                        processIndex(idx + 1, acc)
                    }
                }
            }
            processIndex(0, mutableListOf())
        }
    }

    private fun ensurePermission(device: UsbDevice, callback: (Boolean) -> Unit) {
        if (usbManager.hasPermission(device)) {
            callback(true)
            return
        }
        if (ShizukuUsbHelper.tryAutoGrantUsbPermission(context, usbManager, device)) {
            callback(true)
            return
        }
        TelemetryLogger.info("USB", "Requesting Android USB permission for ${device.productName} (VID=0x${device.vendorId.toHex4()} PID=0x${device.productId.toHex4()})...")
        pendingPermissionCallbacks[device.deviceId] = callback
        val explicitIntent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getBroadcast(context, device.deviceId, explicitIntent, flags)
        usbManager.requestPermission(device, pendingIntent)
    }

    private fun inspectDeviceInterfaces(device: UsbDevice): List<HidInterfaceCandidate> {
        val results = mutableListOf<HidInterfaceCandidate>()
        val conn = usbManager.openDevice(device)
        if (conn == null) {
            TelemetryLogger.error("USB", "usbManager.openDevice() returned null for ${device.productName}")
            return results
        }
        try {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass != UsbConstants.USB_CLASS_HID) continue

                // Android blocks GET_DESCRIPTOR(0x22) on active Boot Keyboard (1) & Boot Mouse (2) interfaces.
                // Synthesize standard Boot HID collections directly so cursor/keys stay untouched with zero warnings.
                val parsed = when (intf.interfaceProtocol) {
                    1 -> ParsedHidDescriptor(
                        collections = listOf(ParsedHidCollection(0x0001, 0x0006, 1, emptyList(), emptyList(), emptyList())),
                        usesReportIds = false,
                    )
                    2 -> ParsedHidDescriptor(
                        collections = listOf(ParsedHidCollection(0x0001, 0x0002, 1, emptyList(), emptyList(), emptyList())),
                        usesReportIds = false,
                    )
                    else -> {
                        val descBuf = ByteArray(4096)
                        var descLen = conn.controlTransfer(
                            0x81,
                            0x06,
                            0x2200,
                            intf.id,
                            descBuf,
                            descBuf.size,
                            USB_TIMEOUT_MS,
                        )
                        if (descLen <= 0 && conn.claimInterface(intf, true)) {
                            descLen = conn.controlTransfer(
                                0x81,
                                0x06,
                                0x2200,
                                intf.id,
                                descBuf,
                                descBuf.size,
                                USB_TIMEOUT_MS,
                            )
                            conn.releaseInterface(intf)
                        }
                        if (descLen > 0) {
                            HidDescriptorParser.parse(descBuf.copyOfRange(0, descLen))
                        } else {
                            TelemetryLogger.warn("USB", "GET_DESCRIPTOR(0x22) returned $descLen on ${device.productName} if=${intf.id}")
                            ParsedHidDescriptor(emptyList(), false)
                        }
                    }
                }

                val candidate = HidInterfaceCandidate(
                    id = "${device.deviceId}:${intf.id}",
                    usbDevice = device,
                    usbInterface = intf,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    productName = device.productName
                        ?: "USB HID 0x${device.vendorId.toHex4()}:0x${device.productId.toHex4()}",
                    collections = parsed.collections,
                    usesReportIds = parsed.usesReportIds,
                    maxInputReportBytes = parsed.maxInputReportBytes,
                    maxFeatureReportBytes = parsed.maxFeatureReportBytes,
                )
                val pages = parsed.collections.joinToString(",") { "0x${it.usagePage.toHex4()}/0x${it.usage.toHex2()}" }
                TelemetryLogger.verbose(
                    "USB",
                    "HID [${candidate.id}]: ${candidate.productName} VID=0x${candidate.vendorId.toHex4()} PID=0x${candidate.productId.toHex4()} proto=${intf.interfaceProtocol} pages=[$pages] reportIds=${candidate.usesReportIds}",
                )
                results.add(candidate)
            }
        } finally {
            conn.close()
        }
        return results
    }

    // --- JavaScript Bridge API ---

    @JavascriptInterface
    fun getDevices(): String {
        val arr = JSONArray()
        grantedIds.forEach { id ->
            val cand = knownCandidates[id]
            if (cand != null) {
                arr.put(cand.toWebHidJson(openSessions.containsKey(id)))
            }
        }
        TelemetryLogger.verbose("USB", "JS -> getDevices() returning ${arr.length()} device(s)")
        return arr.toString()
    }

    @JavascriptInterface
    fun requestDevice(callbackId: String, optionsJson: String) {
        TelemetryLogger.info("USB", "JS -> requestDevice(cb=$callbackId, options=$optionsJson)")
        scanAllHidInterfaces { candidates ->
            mainHandler.post {
                onShowDevicePicker(candidates, optionsJson) { selectedList ->
                    val arr = JSONArray()
                    selectedList.forEach { selected ->
                        grantedIds.add(selected.id)
                        arr.put(selected.toWebHidJson(openSessions.containsKey(selected.id)))
                    }
                    if (selectedList.isNotEmpty()) {
                        TelemetryLogger.info(
                            "USB",
                            "Granted ${selectedList.size} HID interface(s): ${selectedList.joinToString { it.id }}",
                        )
                    } else {
                        TelemetryLogger.info("USB", "User cancelled device picker.")
                    }
                    resolveJsCallback(callbackId, arr.toString(), null)
                }
            }
        }
    }

    @JavascriptInterface
    fun openDevice(callbackId: String, deviceId: String) {
        ioExecutor.execute {
            TelemetryLogger.info("USB", "JS -> openDevice($deviceId)")
            val candidate = knownCandidates[deviceId]
            if (candidate == null) {
                resolveJsCallback(callbackId, null, "Unknown HID interface: $deviceId")
                return@execute
            }
            if (openSessions.containsKey(deviceId)) {
                resolveJsCallback(callbackId, "true", null)
                return@execute
            }
            val conn = usbManager.openDevice(candidate.usbDevice)
            if (conn == null) {
                resolveJsCallback(callbackId, null, "Failed to open UsbDeviceConnection for $deviceId")
                return@execute
            }
            val claimed = conn.claimInterface(candidate.usbInterface, true)
            if (!claimed) {
                conn.close()
                resolveJsCallback(callbackId, null, "claimInterface(${candidate.usbInterface.id}, true) failed")
                return@execute
            }

            var inEp: UsbEndpoint? = null
            var outEp: UsbEndpoint? = null
            for (e in 0 until candidate.usbInterface.endpointCount) {
                val ep = candidate.usbInterface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_INT) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep
                    if (ep.direction == UsbConstants.USB_DIR_OUT) outEp = ep
                }
            }
            TelemetryLogger.info(
                "USB",
                "Opened $deviceId: claimed if=${candidate.usbInterface.id}, IN=${inEp?.address} (max=${inEp?.maxPacketSize}), OUT=${outEp?.address} (max=${outEp?.maxPacketSize})",
            )

            val session = OpenHidSession(candidate, conn, inEp, outEp)
            openSessions[deviceId] = session

            if (inEp != null) {
                session.readThread = thread(name = "HID-IN-$deviceId", isDaemon = true) {
                    val bufSize = maxOf(inEp.maxPacketSize, candidate.maxInputReportBytes + 1, 64)
                    val buf = ByteArray(bufSize)
                    while (session.running && !Thread.currentThread().isInterrupted) {
                        val read = conn.bulkTransfer(inEp, buf, buf.size, 250)
                        if (read > 0) {
                            val (reportId, payload) = if (candidate.usesReportIds) {
                                (buf[0].toInt() and 0xFF) to buf.copyOfRange(1, read)
                            } else {
                                0 to buf.copyOfRange(0, read)
                            }
                            TelemetryLogger.packet("USB", "HID IN [$deviceId] id=$reportId len=${payload.size} hex=${payload.toHexPreview()}")
                            val evt = JSONObject().apply {
                                put("id", deviceId)
                                put("reportId", reportId)
                                put("data", Base64.encodeToString(payload, Base64.NO_WRAP))
                            }
                            dispatchJsEvent("window.__webhid_onInputReport", evt)
                        }
                    }
                }
            }
            resolveJsCallback(callbackId, "true", null)
        }
    }

    @JavascriptInterface
    fun closeDevice(callbackId: String, deviceId: String) {
        ioExecutor.execute {
            TelemetryLogger.info("USB", "JS -> closeDevice($deviceId)")
            closeSessionInternal(deviceId)
            resolveJsCallback(callbackId, "true", null)
        }
    }

    @JavascriptInterface
    fun forgetDevice(callbackId: String, deviceId: String) {
        ioExecutor.execute {
            TelemetryLogger.info("USB", "JS -> forgetDevice($deviceId)")
            closeSessionInternal(deviceId)
            grantedIds.remove(deviceId)
            resolveJsCallback(callbackId, "true", null)
        }
    }

    @JavascriptInterface
    fun sendReport(callbackId: String, deviceId: String, reportId: Int, dataBase64: String) {
        ioExecutor.execute {
            val session = openSessions[deviceId]
            if (session == null) {
                resolveJsCallback(callbackId, null, "Device $deviceId is not open")
                return@execute
            }
            val rawPayload = Base64.decode(dataBase64, Base64.DEFAULT)
            val packet = if (reportId != 0) byteArrayOf(reportId.toByte()) + rawPayload else rawPayload

            val sent = if (session.outEndpoint != null) {
                val maxPkt = session.outEndpoint.maxPacketSize
                val padded = if (packet.size < maxPkt) packet.copyOf(maxPkt) else packet
                session.connection.bulkTransfer(session.outEndpoint, padded, padded.size, USB_TIMEOUT_MS)
            } else {
                session.connection.controlTransfer(
                    0x21,
                    0x09,
                    (0x02 shl 8) or (reportId and 0xFF),
                    session.candidate.usbInterface.id,
                    packet,
                    packet.size,
                    USB_TIMEOUT_MS,
                )
            }

            TelemetryLogger.packet("USB", "HID OUT [$deviceId] id=$reportId len=${rawPayload.size}B sent=$sent hex=${rawPayload.toHexPreview()}")
            if (sent < 0) {
                TelemetryLogger.error("USB", "sendReport failed on $deviceId with code $sent")
                resolveJsCallback(callbackId, null, "sendReport failed with USB error code $sent")
            } else {
                resolveJsCallback(callbackId, "true", null)
            }
        }
    }

    @JavascriptInterface
    fun sendFeatureReport(callbackId: String, deviceId: String, reportId: Int, dataBase64: String) {
        ioExecutor.execute {
            val session = openSessions[deviceId]
            if (session == null) {
                resolveJsCallback(callbackId, null, "Device $deviceId is not open")
                return@execute
            }
            val rawPayload = Base64.decode(dataBase64, Base64.DEFAULT)
            val packet = if (reportId != 0) byteArrayOf(reportId.toByte()) + rawPayload else rawPayload

            val sent = session.connection.controlTransfer(
                0x21,
                0x09,
                (0x03 shl 8) or (reportId and 0xFF),
                session.candidate.usbInterface.id,
                packet,
                packet.size,
                USB_TIMEOUT_MS,
            )
            TelemetryLogger.packet("USB", "HID FEAT OUT [$deviceId] id=$reportId len=${packet.size}B sent=$sent hex=${packet.toHexPreview()}")
            if (sent < 0) {
                TelemetryLogger.error("USB", "sendFeatureReport failed on $deviceId with code $sent")
                resolveJsCallback(callbackId, null, "sendFeatureReport failed with USB error code $sent")
            } else {
                resolveJsCallback(callbackId, "true", null)
            }
        }
    }

    @JavascriptInterface
    fun receiveFeatureReport(callbackId: String, deviceId: String, reportId: Int) {
        ioExecutor.execute {
            val session = openSessions[deviceId]
            if (session == null) {
                resolveJsCallback(callbackId, null, "Device $deviceId is not open")
                return@execute
            }
            val bufSize = maxOf(65, session.candidate.maxFeatureReportBytes + 1, 256)
            val buf = ByteArray(bufSize)
            val received = session.connection.controlTransfer(
                0xA1,
                0x01,
                (0x03 shl 8) or (reportId and 0xFF),
                session.candidate.usbInterface.id,
                buf,
                buf.size,
                USB_TIMEOUT_MS,
            )
            if (received < 0) {
                TelemetryLogger.error("USB", "receiveFeatureReport failed on $deviceId with code $received")
                resolveJsCallback(callbackId, null, "receiveFeatureReport failed with USB error code $received")
            } else {
                val slice = buf.copyOfRange(0, received)
                TelemetryLogger.packet("USB", "HID FEAT IN [$deviceId] id=$reportId received=$received hex=${slice.toHexPreview()}")
                val b64 = Base64.encodeToString(slice, Base64.NO_WRAP)
                resolveJsCallback(callbackId, JSONObject.quote(b64), null)
            }
        }
    }

    private fun closeSessionInternal(deviceId: String) {
        val session = openSessions.remove(deviceId) ?: return
        session.running = false
        session.readThread?.interrupt()
        try {
            session.connection.releaseInterface(session.candidate.usbInterface)
            session.connection.close()
        } catch (e: Exception) {
            TelemetryLogger.warn("USB", "Error closing session $deviceId: ${e.message}")
        }
    }

    private fun resolveJsCallback(callbackId: String, resultJsLiteral: String?, errorMsg: String?) {
        val errArg = if (errorMsg != null) JSONObject.quote(errorMsg) else "null"
        val resArg = resultJsLiteral ?: "null"
        mainHandler.post {
            webView?.evaluateJavascript(
                "window.__webhid_resolve(${JSONObject.quote(callbackId)}, $resArg, $errArg);",
                null,
            )
        }
    }

    private fun dispatchJsEvent(fnName: String, payload: JSONObject) {
        mainHandler.post {
            webView?.evaluateJavascript("$fnName && $fnName($payload);", null)
        }
    }

    private fun getParcelableDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    private fun Int.toHex4(): String = String.format("%04X", this and 0xFFFF)
    private fun Int.toHex2(): String = String.format("%02X", this and 0xFF)
    private fun ByteArray.toHexPreview(limit: Int = 16): String {
        val n = minOf(size, limit)
        val hex = (0 until n).joinToString(" ") { String.format("%02X", this[it].toInt() and 0xFF) }
        return if (size > limit) "$hex ..." else hex
    }
}
