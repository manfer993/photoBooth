package com.manugrafias.photobooth.camera.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EosParsersTest {

    private fun le(size: Int, block: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(block).array()

    @Test
    fun `parses property change and object added records`() {
        val prop = le(16) { putInt(16); putInt(EosEventType.PROP_VALUE_CHANGED); putInt(EosProp.BATTERY_POWER); putInt(3) }
        val name = "IMG_0001.JPG".toByteArray()
        val objectAdded = le(0x28 + name.size + 1) {
            putInt(0x28 + name.size + 1); putInt(EosEventType.OBJECT_ADDED_EX); putInt(0x1234)
            position(0x28); put(name); put(0)
        }
        val terminator = le(8) { putInt(8); putInt(0) }

        val events = EosEventParser.parse(prop + objectAdded + terminator)

        assertEquals(2, events.size)
        val change = events[0] as EosEvent.PropertyChanged
        assertEquals(EosProp.BATTERY_POWER, change.property)
        assertEquals(3L, change.value)
        val added = events[1] as EosEvent.ObjectAdded
        assertEquals(0x1234, added.handle)
        assertEquals("IMG_0001.JPG", added.fileName)
    }

    @Test
    fun `request object transfer 64 announces a jpeg in camera ram`() {
        // 52 byte record as sent by the EOS 800D / T7i after a capture to RAM.
        val name = "IMG_0042.JPG".toByteArray()
        val record = le(52) {
            putInt(52); putInt(EosEventType.REQUEST_OBJECT_TRANSFER64); putInt(0x9000042); putInt(0)
            putShort(PTP_FORMAT_JPEG.toShort()); putShort(0)
            position(0x24); put(name); put(0)
        }

        val event = EosEventParser.parse(record).single() as EosEvent.ObjectAdded

        assertEquals(0x9000042, event.handle)
        assertEquals("IMG_0042.JPG", event.fileName)
        assertEquals(true, event.isJpeg)
    }

    @Test
    fun `object without readable name is still treated as a candidate`() {
        val record = le(24) { putInt(24); putInt(EosEventType.REQUEST_OBJECT_TRANSFER64); putInt(7) }
        val event = EosEventParser.parse(record).single() as EosEvent.ObjectAdded
        assertNull(event.fileName)
        assertNull(event.isJpeg)
    }

    @Test
    fun `raw files are not jpeg`() {
        val name = "IMG_0042.CR2".toByteArray()
        val record = le(52) {
            putInt(52); putInt(EosEventType.REQUEST_OBJECT_TRANSFER64); putInt(8); putInt(0)
            putShort(0xB103.toShort()); putShort(0)
            position(0x24); put(name); put(0)
        }
        assertEquals(false, (EosEventParser.parse(record).single() as EosEvent.ObjectAdded).isJpeg)
    }

    @Test
    fun `stops at malformed record`() {
        val broken = le(8) { putInt(400); putInt(EosEventType.PROP_VALUE_CHANGED) }
        assertTrue(EosEventParser.parse(broken).isEmpty())
    }

    @Test
    fun `extracts jpeg from live view block`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val block = le(8 + jpeg.size) { putInt(8 + jpeg.size); putInt(1); put(jpeg) }
        val trailer = le(16) { putInt(16); putInt(4); putInt(0); putInt(0) }

        assertArrayEquals(jpeg, EosLiveViewParser.extractJpeg(block + trailer))
    }

    @Test
    fun `live view without jpeg returns null`() {
        assertNull(EosLiveViewParser.extractJpeg(ByteArray(32)))
    }

    @Test
    fun `parses device info strings`() {
        fun ptpString(s: String): ByteArray {
            val chars = s + "\u0000"
            return le(1 + chars.length * 2) { put(chars.length.toByte()); chars.forEach { putShort(it.code.toShort()) } }
        }
        fun u16Array(vararg v: Int) = le(4 + v.size * 2) { putInt(v.size); v.forEach { putShort(it.toShort()) } }
        val data = le(2) { putShort(100) } + le(4) { putInt(11) } + le(2) { putShort(100) } +
            ptpString("canon.com") + le(2) { putShort(0) } +
            u16Array(PtpOp.GET_DEVICE_INFO, PtpOp.EOS_GET_EVENT) + u16Array() + u16Array() + u16Array() + u16Array() +
            ptpString("Canon Inc.") + ptpString("Canon EOS Rebel T7i") + ptpString("3-1.1.2") + ptpString("ABC123")

        val info = PtpDeviceInfo.parse(data)

        assertEquals("Canon EOS Rebel T7i", info.model)
        assertEquals("ABC123", info.serialNumber)
        assertTrue(PtpOp.EOS_GET_EVENT in info.operationsSupported)
    }
}
