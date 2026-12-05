package io.github.wahdanz.loypixel.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import io.github.wahdanz.loypixel.protocol.BLE_SERVICE_UUID
import io.github.wahdanz.loypixel.protocol.DEFAULT_DEVICE_PREFIXES
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class FoundDisplay(val name: String, val address: String, val rssi: Int, val hasService: Boolean)

/**
 * BLE scan for YS-protocol panels: advertises service FFF0, or a name starting with YS / TL
 * (same rule as BleTransport.scan() in transport.py). Results sorted by signal strength.
 */
@SuppressLint("MissingPermission")
class Scanner(private val context: Context) {
    private val _results = MutableStateFlow<List<FoundDisplay>>(emptyList())
    val results: StateFlow<List<FoundDisplay>> = _results
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val serviceUuid = ParcelUuid.fromString(BLE_SERVICE_UUID)

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = add(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::add)
        override fun onScanFailed(errorCode: Int) {
            _scanning.value = false
        }
    }

    private fun add(r: ScanResult) {
        val name = r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: ""
        val hasService = r.scanRecord?.serviceUuids?.contains(serviceUuid) == true
        if (!hasService && DEFAULT_DEVICE_PREFIXES.none { name.startsWith(it) }) return
        val item = FoundDisplay(name.ifBlank { "(unnamed)" }, r.device.address, r.rssi, hasService)
        _results.value = (_results.value.filter { it.address != item.address } + item).sortedByDescending { it.rssi }
    }

    /** Returns false if Bluetooth is off or unavailable. */
    fun start(): Boolean {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return false
        if (!adapter.isEnabled) return false
        val scanner = adapter.bluetoothLeScanner ?: return false
        stop()
        _results.value = emptyList()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(null, settings, callback) }.onFailure { return false }
        _scanning.value = true
        return true
    }

    fun stop() {
        if (!_scanning.value) return
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        _scanning.value = false
    }
}
