package org.eightv.webhid

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Centralized, switchable telemetry & crash-capture logger for WebHID Bridge.
 * - Verbose USB/WebView/JS telemetry is controlled by [isVerboseEnabled] (persisted in SharedPreferences).
 * - Errors, warnings, and uncaught exceptions are ALWAYS logged and written to `last_crash.log`.
 */
object TelemetryLogger {
    private const val TAG = "WebHIDTelemetry"
    private const val PREFS_NAME = "webhid_telemetry_prefs"
    private const val KEY_VERBOSE = "debug_telemetry_enabled"
    private const val KEY_PACKET_TRACE = "packet_trace_enabled"
    private const val CRASH_FILE = "last_crash.log"
    private const val MAX_ENTRIES = 1000

    val entries = mutableStateListOf<String>()

    @Volatile
    var isVerboseEnabled: Boolean = true
        private set

    @Volatile
    var isPacketTraceEnabled: Boolean = false
        private set

    private var appContext: Context? = null
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        isVerboseEnabled = prefs.getBoolean(KEY_VERBOSE, true)
        isPacketTraceEnabled = prefs.getBoolean(KEY_PACKET_TRACE, false)
        installCrashHandler(ctx)
    }

    fun setVerboseEnabled(enabled: Boolean) {
        isVerboseEnabled = enabled
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_VERBOSE, enabled)
            ?.apply()
        info("Telemetry", "Verbose debug telemetry switched ${if (enabled) "ON" else "OFF"}")
    }

    fun setPacketTraceEnabled(enabled: Boolean) {
        isPacketTraceEnabled = enabled
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_PACKET_TRACE, enabled)
            ?.apply()
        info("Telemetry", "Raw HID packet trace switched ${if (enabled) "ON" else "OFF"}")
    }

    fun packet(category: String, msg: String) {
        if (!isVerboseEnabled || !isPacketTraceEnabled) return
        append("P", category, msg)
        Log.d(TAG, "[$category] $msg")
    }

    fun verbose(category: String, msg: String) {
        if (!isVerboseEnabled) return
        append("D", category, msg)
        Log.d(TAG, "[$category] $msg")
    }

    fun info(category: String, msg: String) {
        append("I", category, msg)
        Log.i(TAG, "[$category] $msg")
    }

    fun warn(category: String, msg: String) {
        append("W", category, msg)
        Log.w(TAG, "[$category] $msg")
    }

    fun error(category: String, msg: String, throwable: Throwable? = null) {
        val full = if (throwable != null) {
            "$msg\n${throwable.javaClass.name}: ${throwable.message}"
        } else {
            msg
        }
        append("E", category, full)
        Log.e(TAG, "[$category] $msg", throwable)
    }

    fun clear() {
        entries.clear()
    }

    fun exportText(): String = entries.joinToString("\n")

    fun readLastCrash(): String? {
        val file = appContext?.let { File(it.filesDir, CRASH_FILE) } ?: return null
        if (!file.exists()) return null
        return runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun clearLastCrash() {
        appContext?.let { File(it.filesDir, CRASH_FILE).delete() }
    }

    private fun append(level: String, category: String, msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "[$ts][$level][$category] $msg"
        synchronized(entries) {
            entries.add(line)
            if (entries.size > MAX_ENTRIES) {
                entries.removeAt(0)
            }
        }
    }

    @Synchronized
    private fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val report = buildString {
                    appendLine("Timestamp: ${Date()}")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine(sw.toString())
                }
                File(context.filesDir, CRASH_FILE).writeText(report)
                Log.e(TAG, "UNCAUGHT CRASH captured:\n$report")
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
