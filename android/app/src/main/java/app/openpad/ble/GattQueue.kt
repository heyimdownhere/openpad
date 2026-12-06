// Android allows only one GATT operation in flight per connection. This
// queue runs them one at a time and turns the callbacks into suspend calls.
package app.openpad.ble

import android.bluetooth.BluetoothGatt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException

class GattQueue(private val timeoutMs: Long = 2000) {
    private val mutex = Mutex()
    @Volatile private var op: CompletableDeferred<ByteArray?>? = null

    /**
     * Run one operation. [start] issues it and returns whether Android accepted
     * it; the matching callback must call [complete]. Busy rejections are retried briefly.
     */
    suspend fun run(start: () -> Boolean): ByteArray? = mutex.withLock {
        val d = CompletableDeferred<ByteArray?>()
        op = d
        try {
            var accepted = false
            for (i in 0 until 5) {
                if (start()) { accepted = true; break }
                delay(40)
            }
            if (!accepted) throw IOException("gatt busy")
            withTimeout(timeoutMs) { d.await() }
        } catch (e: TimeoutCancellationException) {
            throw IOException("gatt timeout")
        } finally {
            op = null
        }
    }

    fun complete(value: ByteArray?, status: Int) {
        val d = op ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) d.complete(value)
        else d.completeExceptionally(IOException("gatt status $status"))
    }

    fun failAll() {
        op?.completeExceptionally(IOException("disconnected"))
    }
}
