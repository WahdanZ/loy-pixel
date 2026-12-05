package io.github.wahdanz.loypixel.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/** Bluetooth permission rules per Android version. */
object BlePermissions {
    /** API 31+: scan (declared neverForLocation) + connect. API 26-30: location is what allows BLE scans. */
    val required: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun granted(ctx: Context) = required.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /** Denied with "don't ask again" (or blocked by policy): only the system settings can change it. */
    fun permanentlyDenied(activity: Activity): Boolean =
        required.any { ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED && !activity.shouldShowRequestPermissionRationale(it) }

    fun bluetoothOn(ctx: Context): Boolean =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled == true

    fun hasBluetooth(ctx: Context): Boolean =
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter != null

    fun openAppSettings(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val enableBluetoothIntent: Intent get() = Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
