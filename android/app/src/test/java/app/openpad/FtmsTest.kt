package app.openpad

import app.openpad.ftms.*
import org.junit.Assert.*
import org.junit.Test

class FtmsTest {
    @Test fun `treadmill data - documented example`() {
        assertEquals(TreadmillData(speed = 3.0, distance = 90, energy = 5, elapsed = 60),
            parseTreadmillData(hex("84 04 2c 01 5a 00 00 05 00 ff ff ff 3c 00")))
    }

    @Test fun `bit 0 set means no speed field`() {
        val d = parseTreadmillData(hex("05 00 10 27 00"))
        assertNull(d.speed); assertEquals(10000, d.distance)
    }

    @Test fun `speed only`() = assertEquals(TreadmillData(speed = 5.0), parseTreadmillData(hex("00 00 f4 01")))

    @Test fun `incline, elevation, pace, HR, MET, remaining, force and power`() {
        val d = parseTreadmillData(hex("78 1b 00 00 ce ff 05 00 0a 00 14 00 0c 0b 48 1e 2c 01 f6 ff 64 00"))
        assertEquals(0.0, d.speed!!, 0.0); assertEquals(-5.0, d.incline!!, 1e-9); assertEquals(0.5, d.ramp!!, 1e-9)
        assertEquals(1.0, d.elevationUp!!, 1e-9); assertEquals(2.0, d.elevationDown!!, 1e-9)
        assertEquals(1.2, d.pace!!, 1e-9); assertEquals(1.1, d.avgPace!!, 1e-9)
        assertEquals(72, d.heartRate); assertEquals(3.0, d.met!!, 1e-9); assertEquals(300, d.remaining)
        assertEquals(-10, d.force); assertEquals(100, d.power)
    }

    @Test fun `truncated packet keeps complete fields only`() {
        assertEquals(TreadmillData(speed = 3.0), parseTreadmillData(hex("04 00 2c 01 5a 00")))
        assertEquals(TreadmillData(), parseTreadmillData(byteArrayOf(0)))
    }

    @Test fun `speed range`() {
        assertEquals(SpeedRange(0.5, 6.0, 0.1), parseSpeedRange(hex("32 00 58 02 0a 00")))
        assertNull(parseSpeedRange(byteArrayOf(1, 2)))
    }

    @Test fun `control point responses`() {
        val r = parseControlResponse(hex("80 07 01"))!!
        assertEquals(7, r.opcode); assertTrue(r.ok); assertEquals("ok", r.text)
        assertEquals("not permitted", parseControlResponse(hex("80 02 05"))!!.text)
        assertNull(parseControlResponse(hex("02 00 01")))
    }

    @Test fun `machine status events`() {
        assertEquals(Status.Stopped(), parseStatus(hex("02 01")))
        assertEquals(Status.Paused, parseStatus(hex("02 02")))
        assertEquals(Status.Started, parseStatus(hex("04")))
        assertEquals(Status.TargetSpeed(3.0), parseStatus(hex("05 2c 01")))
        assertEquals(Status.ControlLost, parseStatus(hex("ff")))
        assertEquals("unknown", parseStatus(hex("42")).type)
    }

    @Test fun `commands encode correctly`() {
        assertEquals("00", Cmd.requestControl().toHex())
        assertEquals("07", Cmd.start().toHex())
        assertEquals("08 01", Cmd.stop().toHex())
        assertEquals("08 02", Cmd.pause().toHex())
        assertEquals("02 2c 01", Cmd.setSpeed(3.0, null).toHex())
    }

    @Test fun `speed is clamped to the device range and step`() {
        val r = SpeedRange(0.5, 6.0, 0.1)
        assertEquals(6.0, clampSpeed(9.0, r), 0.0)
        assertEquals(0.5, clampSpeed(0.0, r), 0.0)
        assertEquals(2.3, clampSpeed(2.34, r), 0.0)
        assertEquals(0.3, clampSpeed(0.1 + 0.2, SpeedRange(0.0, 6.0, 0.1)), 0.0)
        assertEquals("02 58 02", Cmd.setSpeed(12.0, r).toHex())
    }

    // Real packets captured from the KingSmith WalkingPad C2S (KS-AP-C2S).
    @Test fun `C2S fixture - speed, distance, energy, elapsed and step count (bit 13)`() {
        assertEquals(
            TreadmillData(speed = 2.5, distance = 1660, energy = 116, energyPerHour = 0, energyPerMin = 0, elapsed = 2916, steps = 3588),
            parseTreadmillData(hex("84 24 fa 00 7c 06 00 74 00 00 00 00 64 0b 04 0e 00")))
        val stopped = parseTreadmillData(hex("84 24 00 00 7c 06 00 74 00 00 00 00 67 0b 08 0e 00"))
        assertEquals(0.0, stopped.speed!!, 0.0); assertEquals(3592, stopped.steps)
    }

    @Test fun `C2S fixture - speed range is 1-4 mph in km per h`() =
        assertEquals(SpeedRange(1.6, 6.4, 0.1), parseSpeedRange(hex("a0 00 80 02 0a 00")))

    @Test fun `C2S fixture - stop refused, pause accepted`() {
        assertEquals("not permitted", parseControlResponse(hex("80 08 05 01"))!!.text)
        assertTrue(parseControlResponse(hex("80 08 01 02"))!!.ok)
    }

    @Test fun `supplement property read frame`() {
        assertEquals("72 00 01 05 78", Supplement.readProperty(5).toHex())
        assertEquals("72 00 01 04 77", Supplement.readProperty(4).toHex())
        assertTrue(Supplement.checksumOk(hex("72 00 01 05 78")))
        assertFalse(Supplement.checksumOk(hex("72 00 01 05 79")))
    }

    @Test fun `unlock frame and reply`() {
        // "-C2S" read little-endian = 0x5332432D
        assertEquals("71 00 05 00 2d 43 32 53 6b", Supplement.unlock("KS-AP-C2S", 0).toHex())
        assertEquals("71 00 05 05 32 43 32 53 75", Supplement.unlock("KS-AP-C2S", 5).toHex())
        assertTrue(Supplement.checksumOk(Supplement.unlock("KS-AP-C2S", 200)))
        assertEquals(true, Supplement.unlockAccepted(hex("71 80 00 f1")))
        assertEquals(false, Supplement.unlockAccepted(hex("71 80 01 f2")))
        assertNull(Supplement.unlockAccepted(hex("72 80 00 f2")))
    }

    @Test fun `modeStatus read frame and decoding`() {
        assertEquals("72 00 01 0a 7d", Supplement.readProperty(10).toHex())
        // Reply 72 80 04 [0a 00 20 01]: value 0x0120 = auto supported (bit 8), mode 1 = auto (bits 5-7)
        val p = Supplement.propertyValue(Supplement.wrap(0x72, 0x80, 0x04, 0x0a, 0x00, 0x20, 0x01), 10)
        assertEquals(Supplement.Prop(10, 0, 0x0120), p)
        assertEquals(Supplement.ModeStatus("auto", true), Supplement.modeStatus(p!!.value))
        assertEquals(Supplement.ModeStatus("manual", false), Supplement.modeStatus(0x0000))
        assertEquals(Supplement.ModeStatus("standby", true), Supplement.modeStatus(0x0140))
        // refused (errCode 1), wrong group, set-reply op, wrong id
        assertEquals(1, Supplement.propertyValue(Supplement.wrap(0x72, 0x80, 0x04, 0x0a, 0x01, 0x00, 0x00), 10)!!.errCode)
        assertNull(Supplement.propertyValue(Supplement.wrap(0x71, 0x80, 0x04, 0x0a, 0x00, 0x00, 0x00), 10))
        assertNull(Supplement.propertyValue(Supplement.wrap(0x72, 0x81, 0x04, 0x0a, 0x00, 0x00, 0x00), 10))
        assertNull(Supplement.propertyValue(Supplement.wrap(0x72, 0x80, 0x04, 0x05, 0x00, 0x00, 0x00), 10))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `settable properties can never be built`() { Supplement.readProperty(6) } // childLock
}
