// FTMS Control Point command layer: send a command, wait for its response.
// No Android types: the transport is a suspend `write` function, so the
// STOP logic is unit-tested on the JVM. Mirrors command()/stop() in web/js/ftms.js.
package app.openpad.ble

import app.openpad.ftms.Cmd
import app.openpad.ftms.ControlResponse
import app.openpad.ftms.Op
import app.openpad.ftms.parseControlResponse
import app.openpad.ftms.toHex
import app.openpad.log.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class CommandException(message: String, val result: Int? = null) : Exception(message)

class ControlPoint(
    private val log: AppLog,
    private val write: suspend (ByteArray) -> Unit,
    private val timeoutMs: Long = 3000,
) {
    private class Pending(val opcode: Int, val done: CompletableDeferred<ControlResponse>)

    private val lock = Any()
    private val queue = Mutex()
    private var pending: Pending? = null
    private var gen = 0

    /**
     * Send a command and wait for its response. Commands are serialized,
     * except [urgent] ones (STOP), which cancel whatever is waiting and go
     * out immediately.
     */
    suspend fun command(bytes: ByteArray, urgent: Boolean = false): ControlResponse {
        if (urgent) {
            synchronized(lock) {
                gen++ // everything still queued is dropped
                pending?.done?.completeExceptionally(CommandException("superseded"))
                pending = null
            }
            return send(bytes)
        }
        val myGen = synchronized(lock) { gen }
        return queue.withLock {
            if (myGen != synchronized(lock) { gen }) throw CommandException("cancelled by stop")
            send(bytes)
        }
    }

    private suspend fun send(bytes: ByteArray): ControlResponse {
        val opcode = bytes[0].toInt() and 0xff
        val me = Pending(opcode, CompletableDeferred())
        synchronized(lock) { pending = me }
        log.add("ftms.tx", "hex" to bytes.toHex(), "action" to Op.name(opcode))
        try {
            write(bytes)
        } catch (e: Exception) {
            synchronized(lock) { if (pending === me) pending = null }
            log.add("ble.error", "during" to "write", "msg" to (e.message ?: e.javaClass.simpleName))
            throw CommandException(e.message ?: "write failed")
        }
        val res = withTimeoutOrNull(timeoutMs) { me.done.await() }
        if (res == null) {
            synchronized(lock) { if (pending === me) pending = null }
            log.add("ftms.timeout", "action" to Op.name(opcode))
            throw CommandException("no response")
        }
        if (!res.ok) throw CommandException(res.text, res.result)
        return res
    }

    /** Feed every Control Point indication here. */
    fun onResponse(value: ByteArray) {
        val res = parseControlResponse(value)
        log.add("ftms.rx", "hex" to value.toHex(), "result" to (res?.text ?: "unparsed"))
        if (res == null) return
        val p = synchronized(lock) {
            val p = pending
            if (p == null || p.opcode != res.opcode) return
            pending = null
            p
        }
        p.done.complete(res)
    }

    /** Fail the in-flight command, e.g. on disconnect. */
    fun failPending(reason: String) {
        synchronized(lock) {
            pending?.done?.completeExceptionally(CommandException(reason))
            pending = null
        }
    }

    /**
     * Stop the belt, trying every way FTMS allows until one is accepted.
     * The C2S always refuses stop (08 01) with "not permitted", even with
     * control, but accepts pause (08 02) and the belt halts. So pause goes
     * first; the others remain as fallbacks for other firmware.
     * Returns the method that worked; throws only if all failed.
     */
    suspend fun stop(): String {
        val attempts: List<Pair<String, suspend () -> Unit>> = listOf(
            "pause" to { command(Cmd.pause(), urgent = true) },
            "stop" to { command(Cmd.stop(), urgent = true) },
            "control+pause" to { command(Cmd.requestControl(), urgent = true); command(Cmd.pause(), urgent = true) },
            "control+stop" to { command(Cmd.requestControl(), urgent = true); command(Cmd.stop(), urgent = true) },
            "bare-stop" to { command(byteArrayOf(Op.STOP_PAUSE.toByte()), urgent = true) },
        )
        var last: Exception? = null
        for ((method, run) in attempts) {
            try {
                run()
                log.add("stop.ok", "method" to method)
                return method
            } catch (e: CommandException) {
                last = e
                log.add("stop.fail", "method" to method, "msg" to (e.message ?: ""))
            }
        }
        throw last ?: CommandException("stop failed")
    }
}
