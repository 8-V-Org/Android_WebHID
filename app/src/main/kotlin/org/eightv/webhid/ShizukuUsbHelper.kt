package org.eightv.webhid

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.IBinder
import android.os.Process
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Optional Shizuku helper for auto-granting Android USB Host permissions
 * without per-plug-in system dialogs when Shizuku is running and authorized.
 */
object ShizukuUsbHelper {
    const val REQUEST_CODE_SHIZUKU = 9101

    enum class Status {
        UNAVAILABLE,
        PERMISSION_REQUIRED,
        READY,
    }

    fun getStatus(): Status {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return Status.UNAVAILABLE
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (granted) Status.READY else Status.PERMISSION_REQUIRED
    }

    fun requestPermission() {
        runCatching {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            }
        }.onFailure {
            TelemetryLogger.warn("Shizuku", "Failed to request Shizuku permission: ${it.message}")
        }
    }

    /**
     * Attempts to grant USB Host permission for [device] via `IUsbManager.grantDevicePermission`.
     * Returns `true` if [UsbManager.hasPermission] is confirmed after the call; `false` otherwise.
     */
    fun tryAutoGrantUsbPermission(context: Context, usbManager: UsbManager, device: UsbDevice): Boolean {
        if (usbManager.hasPermission(device)) return true
        if (getStatus() != Status.READY) return false

        return runCatching {
            val rawBinder = SystemServiceHelper.getSystemService("usb") ?: return false
            val shizukuBinder = ShizukuBinderWrapper(rawBinder)
            val stubClass = Class.forName("android.hardware.usb.IUsbManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val iUsbManager = asInterface.invoke(null, shizukuBinder) ?: return false

            val grantMethod = iUsbManager.javaClass.getMethod(
                "grantDevicePermission",
                UsbDevice::class.java,
                Int::class.javaPrimitiveType,
            )
            grantMethod.invoke(iUsbManager, device, Process.myUid())
            val ok = usbManager.hasPermission(device)
            if (ok) {
                TelemetryLogger.info("Shizuku", "Auto-granted USB permission for ${device.productName} (VID=0x${device.vendorId.toString(16)})")
            }
            ok
        }.onFailure { err ->
            TelemetryLogger.warn("Shizuku", "Auto-grant USB failed (falling back to Android prompt): ${err.message}")
        }.getOrDefault(false)
    }
}
