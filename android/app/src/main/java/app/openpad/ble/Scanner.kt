// Finds treadmills: anything advertising FTMS (0x1826) or named "KS-…".
@file:SuppressLint("MissingPermission") // callers check BLUETOOTH_SCAN first

package app.openpad.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import app.openpad.ftms.Uuids
import app.openpad.log.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Found(val address: String, val name: String, val rssi: Int, val ftms: Boolean)

class Scanner(context: Context, private val log: AppLog) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    /** The last search ran its full time and stopped on its own (the list stays up). */
    private val _timedOut = MutableStateFlow(false)
    val timedOut: StateFlow<Boolean> = _timedOut.asStateFlow()
    private val main = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stop(timedOut = true) }

    private val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) = add(r)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::add)
        override fun onScanFailed(code: Int) {
            log.add("scan.error", "code" to code)
            main.removeCallbacks(timeout)
            _scanning.value = false
        }
    }

    private fun add(r: ScanResult) {
        val name = r.scanRecord?.deviceName ?: r.device.name ?: ""
        val ftms = r.scanRecord?.serviceUuids?.contains(ParcelUuid(Uuids.FTMS)) == true
        if (!ftms && !name.startsWith("KS-")) return
        val f = Found(r.device.address, name.ifEmpty { "Treadmill" }, r.rssi, ftms)
        val list = _found.value.filter { it.address != f.address } + f
        if (list.size != _found.value.size) log.add("scan.found", "name" to f.name, "ftms" to ftms)
        _found.value = list.sortedByDescending { it.rssi }
    }

    fun start() {
        val s = adapter?.bluetoothLeScanner ?: return log.add("scan.error", "msg" to "bluetooth off")
        if (_scanning.value) return
        _found.value = emptyList()
        // No filters: a name-prefix match isn't possible with ScanFilter, and
        // scanning only happens while the Connect screen is open.
        // Low latency drains the battery fast, so a search stops on its own after 30 s.
        s.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        _scanning.value = true
        _timedOut.value = false
        main.postDelayed(timeout, SCAN_MS)
        log.add("scan.start")
    }

    /** Stop searching. Unless it ran out of time ([timedOut]), the results are cleared too. */
    fun stop(timedOut: Boolean = false) {
        main.removeCallbacks(timeout)
        if (!timedOut) { _timedOut.value = false; _found.value = emptyList() }
        if (!_scanning.value) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        _scanning.value = false
        _timedOut.value = timedOut
        log.add("scan.stop", "found" to _found.value.size, "timeout" to timedOut)
    }

    private companion object { const val SCAN_MS = 30_000L }
}
