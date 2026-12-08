package org.eightv.webhid

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import rikka.shizuku.Shizuku
import java.util.Locale

class MainActivity : ComponentActivity() {
    companion object {
        private const val DEFAULT_URL = "https://launcher.keychron.com"
        private const val VIA_URL = "https://usevia.app"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36"
    }

    private lateinit var bridge: UsbHidBridge

    private data class PickerRequest(
        val allCandidates: List<HidInterfaceCandidate>,
        val filterJson: String,
        val onSelected: (List<HidInterfaceCandidate>) -> Unit,
    )

    private var activePicker by mutableStateOf<PickerRequest?>(null)
    private var shizukuStatus by mutableStateOf(ShizukuUsbHelper.Status.UNAVAILABLE)

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == ShizukuUsbHelper.REQUEST_CODE_SHIZUKU) {
                val granted = grantResult == PackageManager.PERMISSION_GRANTED
                shizukuStatus = ShizukuUsbHelper.getStatus()
                TelemetryLogger.info("Shizuku", "Shizuku permission ${if (granted) "granted" else "denied"}")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        TelemetryLogger.init(applicationContext)
        val wvPkg = WebViewCompat.getCurrentWebViewPackage(this)
        TelemetryLogger.info(
            "Startup",
            "WebHID Bridge v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) | " +
                "${Build.MANUFACTURER} ${Build.MODEL} SDK=${Build.VERSION.SDK_INT} | " +
                "WebView=${wvPkg?.packageName ?: "unknown"}:${wvPkg?.versionName ?: "?"}",
        )
        val initialCrash = TelemetryLogger.readLastCrash()
        if (initialCrash != null) {
            TelemetryLogger.error("CrashRecovery", "Previous uncaught crash loaded from last_crash.log")
        }

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        shizukuStatus = ShizukuUsbHelper.getStatus()
        if (shizukuStatus != ShizukuUsbHelper.Status.UNAVAILABLE) {
            TelemetryLogger.info("Shizuku", "Detected Shizuku status: $shizukuStatus")
        }

        bridge = UsbHidBridge(
            context = this,
            onShowDevicePicker = { candidates, filterJson, onSelected ->
                activePicker = PickerRequest(candidates, filterJson, onSelected)
            },
        )

        val shimScript = assets.open("webhid_shim.js").bufferedReader().use { it.readText() }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var showLogs by remember { mutableStateOf(initialCrash != null) }
                var showUrlBar by remember { mutableStateOf(false) }
                var verboseTelemetry by remember { mutableStateOf(TelemetryLogger.isVerboseEnabled) }
                var packetTrace by remember { mutableStateOf(TelemetryLogger.isPacketTraceEnabled) }
                var lastCrashText by remember { mutableStateOf(initialCrash) }
                var currentUrl by remember { mutableStateOf(DEFAULT_URL) }
                var urlDraft by remember { mutableStateOf(DEFAULT_URL) }
                var webViewRef by remember { mutableStateOf<WebView?>(null) }

                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF121212))
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .imePadding(),
                    containerColor = Color(0xFF121212),
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        // Top Control Bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF1E1E1E))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "WebHID Bridge",
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            if (shizukuStatus == ShizukuUsbHelper.Status.PERMISSION_REQUIRED) {
                                OutlinedButton(onClick = { ShizukuUsbHelper.requestPermission() }) {
                                    Text("Shizuku", fontSize = 12.sp)
                                }
                            } else if (shizukuStatus == ShizukuUsbHelper.Status.READY) {
                                Text("Shizuku OK", color = Color(0xFF4CAF50), fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { showUrlBar = !showUrlBar }) {
                                Text("URL", fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { bridge.scanAllHidInterfaces {} }) {
                                Text("Scan USB", fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { webViewRef?.reload() }) {
                                Text("Reload", fontSize = 12.sp)
                            }
                            Button(onClick = { showLogs = !showLogs }) {
                                Text(
                                    if (showLogs) "Hide Logs" else "Logs (${TelemetryLogger.entries.size})",
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        // Collapsible URL / Configurator Preset Bar
                        if (showUrlBar) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF181818))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedTextField(
                                        value = urlDraft,
                                        onValueChange = { urlDraft = it },
                                        singleLine = true,
                                        label = { Text("HTTPS WebHID Configurator URL") },
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(onClick = {
                                        val normalized = normalizeHttpsUrl(urlDraft)
                                        if (normalized != null) {
                                            currentUrl = normalized
                                            urlDraft = normalized
                                            webViewRef?.loadUrl(normalized)
                                        } else {
                                            TelemetryLogger.error("URL", "Only https:// URLs are allowed: $urlDraft")
                                        }
                                    }) {
                                        Text("Go")
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        currentUrl = DEFAULT_URL
                                        urlDraft = DEFAULT_URL
                                        webViewRef?.loadUrl(DEFAULT_URL)
                                    }) {
                                        Text("Keychron Launcher", fontSize = 12.sp)
                                    }
                                    OutlinedButton(onClick = {
                                        currentUrl = VIA_URL
                                        urlDraft = VIA_URL
                                        webViewRef?.loadUrl(VIA_URL)
                                    }) {
                                        Text("VIA", fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        // Main WebView
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    createConfiguredWebView(ctx, shimScript).also { wv ->
                                        webViewRef = wv
                                        bridge.attachWebView(wv)
                                        wv.loadUrl(currentUrl)
                                    }
                                },
                            )
                        }

                        // Toggleable Live Diagnostics Console
                        if (showLogs) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(240.dp)
                                    .background(Color(0xFF0A0A0A))
                                    .padding(8.dp),
                            ) {
                                if (lastCrashText != null) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF4A1414))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "Previous Crash Captured",
                                            color = Color(0xFFFFB4AB),
                                            fontSize = 11.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = {
                                            copyToClipboard("WebHID Crash", lastCrashText ?: "")
                                        }) { Text("Copy Crash", fontSize = 11.sp) }
                                        TextButton(onClick = {
                                            TelemetryLogger.clearLastCrash()
                                            lastCrashText = null
                                        }) { Text("Dismiss", fontSize = 11.sp) }
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Diagnostics", color = Color(0xFF4CAF50), fontSize = 12.sp)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Debug:", color = Color.LightGray, fontSize = 11.sp)
                                    Switch(
                                        checked = verboseTelemetry,
                                        onCheckedChange = {
                                            verboseTelemetry = it
                                            TelemetryLogger.setVerboseEnabled(it)
                                        },
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Packets:", color = Color.LightGray, fontSize = 11.sp)
                                    Switch(
                                        checked = packetTrace,
                                        onCheckedChange = {
                                            packetTrace = it
                                            TelemetryLogger.setPacketTraceEnabled(it)
                                        },
                                    )
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = {
                                        copyToClipboard("WebHID Logs", TelemetryLogger.exportText())
                                    }) { Text("Copy", fontSize = 12.sp) }
                                    TextButton(onClick = { TelemetryLogger.clear() }) {
                                        Text("Clear", fontSize = 12.sp)
                                    }
                                }
                                LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    items(TelemetryLogger.entries) { line ->
                                        val color = when {
                                            line.contains("[E]") || line.contains("ERROR") -> Color(0xFFFF6B6B)
                                            line.contains("[W]") || line.contains("WARN") -> Color(0xFFFFB74D)
                                            line.contains("[P]") -> Color(0xFF38BDF8)
                                            else -> Color(0xFFCCCCCC)
                                        }
                                        Text(
                                            text = line,
                                            color = color,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            lineHeight = 14.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Native HID Device Picker Dialog
                    activePicker?.let { req ->
                        DevicePickerDialog(
                            request = req,
                            onDismiss = {
                                req.onSelected(emptyList())
                                activePicker = null
                            },
                            onSelect = { chosenList ->
                                req.onSelected(chosenList)
                                activePicker = null
                            },
                        )
                    }
                }
            }
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        TelemetryLogger.info("UI", "Copied $label (${text.length} chars) to clipboard.")
    }

    private fun normalizeHttpsUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else if (!trimmed.contains("://")) {
            "https://$trimmed"
        } else {
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(ctx: Context, shimScript: String): WebView {
        return WebView(ctx).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                userAgentString = DESKTOP_UA
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            addJavascriptInterface(bridge, "AndroidHID")

            var docStartInjected = false
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(this, shimScript, setOf("*"))
                    docStartInjected = true
                    TelemetryLogger.info("WebView", "Injected webhid_shim.js via addDocumentStartJavaScript(*).")
                } catch (e: Exception) {
                    TelemetryLogger.error("WebView", "addDocumentStartJavaScript failed; falling back to onPageStarted", e)
                }
            } else {
                TelemetryLogger.warn("WebView", "DOCUMENT_START_SCRIPT unsupported; falling back to onPageStarted.")
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme?.lowercase(Locale.US)
                    if (scheme != "https") {
                        TelemetryLogger.warn("WebView", "Blocked non-HTTPS navigation to ${request.url}")
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    TelemetryLogger.verbose("WebView", "onPageStarted: $url")
                    if (!docStartInjected) {
                        view.evaluateJavascript(shimScript, null)
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    TelemetryLogger.verbose("WebView", "onPageFinished: $url")
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        TelemetryLogger.error(
                            "WebView",
                            "MainFrame error ${error.errorCode}: ${error.description} (${request.url})",
                        )
                    } else {
                        TelemetryLogger.verbose(
                            "WebView",
                            "Subresource error ${error.errorCode}: ${error.description} (${request.url})",
                        )
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame) {
                        TelemetryLogger.error(
                            "WebView",
                            "HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase} (${request.url})",
                        )
                    }
                }

                override fun onReceivedSslError(
                    view: WebView,
                    handler: SslErrorHandler,
                    error: SslError,
                ) {
                    TelemetryLogger.error("WebView", "SSL error ${error.primaryError} on ${error.url}; cancelling.")
                    handler.cancel()
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean {
                    TelemetryLogger.error(
                        "WebView",
                        "Render process gone (didCrash=${detail.didCrash()}, priority=${detail.rendererPriorityAtExit()})",
                    )
                    return false
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    val level = cm.messageLevel()
                    val msg = "${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})"
                    when {
                        level == ConsoleMessage.MessageLevel.ERROR -> TelemetryLogger.error("JS", msg)
                        level == ConsoleMessage.MessageLevel.WARNING && cm.message().startsWith("strict mode:") ->
                            TelemetryLogger.verbose("JS", msg)
                        level == ConsoleMessage.MessageLevel.WARNING -> TelemetryLogger.warn("JS", msg)
                        else -> TelemetryLogger.verbose("JS", msg)
                    }
                    return true
                }
            }
        }
    }

    @Composable
    private fun DevicePickerDialog(
        request: PickerRequest,
        onDismiss: () -> Unit,
        onSelect: (List<HidInterfaceCandidate>) -> Unit,
    ) {
        var showIndividual by remember { mutableStateOf(false) }
        val filtered = remember(request, showIndividual) {
            if (showIndividual) {
                request.allCandidates
            } else {
                request.allCandidates.filter { cand ->
                    HidFilterMatcher.matchesOptions(
                        HidFilterTarget(cand.vendorId, cand.productId, cand.collections),
                        request.filterJson,
                    )
                }
            }
        }
        val groupedByDevice = remember(filtered) {
            filtered.groupBy { it.usbDevice.deviceId }.values.toList()
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (showIndividual) "Select USB HID Interface" else "Select USB HID Device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = showIndividual, onCheckedChange = { showIndividual = it })
                        Text("Show individual interfaces (ignore filters)", fontSize = 12.sp)
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            "No matching HID devices found. Ensure the device or 2.4 GHz dongle is plugged into USB-C, or check 'Show individual interfaces'.",
                            fontSize = 13.sp,
                            color = Color(0xFFFFB74D),
                        )
                    } else if (!showIndividual) {
                        LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                            items(groupedByDevice) { group ->
                                val rep = group.first()
                                val pages = group.flatMap { it.collections }
                                    .joinToString(", ") { "0x%04X/0x%02X".format(it.usagePage, it.usage) }
                                    .ifEmpty { "none" }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelect(group) }
                                        .padding(vertical = 8.dp),
                                ) {
                                    Text(rep.productName, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "VID=0x%04X PID=0x%04X | ${group.size} interface(s) | Pages=[$pages]".format(
                                            rep.vendorId,
                                            rep.productId,
                                        ),
                                        fontSize = 11.sp,
                                        color = Color.LightGray,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                                }
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                            items(filtered) { item ->
                                val pages = item.collections.joinToString(", ") {
                                    "0x%04X/0x%02X".format(it.usagePage, it.usage)
                                }.ifEmpty { "none" }
                                val roleHint = if (item.isVendorInterface()) "Vendor/Config" else "Boot HID (Cursor/Keys)"
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelect(listOf(item)) }
                                        .padding(vertical = 8.dp),
                                ) {
                                    Text("${item.productName} [$roleHint]", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "ID=${item.id} | VID=0x%04X PID=0x%04X | Pages=[$pages]".format(
                                            item.vendorId,
                                            item.productId,
                                        ),
                                        fontSize = 11.sp,
                                        color = Color.LightGray,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            },
        )
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        bridge.detach()
        super.onDestroy()
    }
}
