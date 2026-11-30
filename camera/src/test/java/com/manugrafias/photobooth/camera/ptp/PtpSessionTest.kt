package com.manugrafias.photobooth.camera.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PtpSessionTest {

    @Test
    fun `command container is little endian with header and params`() {
        val bytes = PtpCodec.command(0x9128, 7, intArrayOf(3, 1))
        assertEquals(20, bytes.size)
        val header = PtpCodec.parseHeader(bytes)
        assertEquals(PtpCodec.Header(20, PtpContainerType.COMMAND, 0x9128, 7), header)
        assertArrayEquals(intArrayOf(3, 1), PtpCodec.parseParams(bytes.copyOfRange(12, 20)))
    }

    @Test
    fun `open session uses transaction id zero and later ones start at one`() {
        val transport = FakeTransport()
        val session = PtpSession(transport)
        transport.queueRead(FakeTransport.response(PtpResponseCode.OK, 0))
        transport.queueRead(FakeTransport.response(PtpResponseCode.OK, 1))

        session.transaction(PtpOp.OPEN_SESSION, intArrayOf(1))
        session.transaction(PtpOp.EOS_SET_REMOTE_MODE, intArrayOf(1))

        assertEquals(0, PtpCodec.parseHeader(transport.writes[0]).transactionId)
        assertEquals(1, PtpCodec.parseHeader(transport.writes[1]).transactionId)
    }

    @Test
    fun `data phase split across several reads is reassembled`() {
        val transport = FakeTransport()
        val session = PtpSession(transport)
        val payload = ByteArray(1500) { it.toByte() }
        val container = FakeTransport.data(PtpOp.GET_OBJECT, 1, payload)
        transport.queueRead(container.copyOfRange(0, 512))
        transport.queueRead(container.copyOfRange(512, 1024))
        transport.queueRead(container.copyOfRange(1024, container.size))
        transport.queueRead(FakeTransport.response(PtpResponseCode.OK, 1))

        val response = session.transaction(PtpOp.GET_OBJECT, intArrayOf(42))

        assertEquals(PtpResponseCode.OK, response.code)
        assertArrayEquals(payload, response.data)
    }

    @Test
    fun `zero length packet after data phase is skipped`() {
        val transport = FakeTransport()
        val session = PtpSession(transport)
        val payload = ByteArray(500) { 1 } // 500 + 12 = 512, exact packet size
        transport.queueRead(FakeTransport.data(PtpOp.GET_OBJECT, 1, payload))
        transport.queueRead(ByteArray(0))
        transport.queueRead(FakeTransport.response(PtpResponseCode.OK, 1))

        val response = session.transaction(PtpOp.GET_OBJECT, intArrayOf(1))

        assertArrayEquals(payload, response.data)
    }

    @Test
    fun `data and response delivered in one read are both parsed`() {
        val transport = FakeTransport()
        val session = PtpSession(transport)
        val payload = ByteArray(20) { 9 }
        transport.queueRead(FakeTransport.data(PtpOp.EOS_GET_EVENT, 1, payload) + FakeTransport.response(PtpResponseCode.OK, 1))

        val response = session.transaction(PtpOp.EOS_GET_EVENT)

        assertArrayEquals(payload, response.data)
        assertEquals(PtpResponseCode.OK, response.code)
    }

    @Test
    fun `response without data phase has null data`() {
        val transport = FakeTransport()
        val session = PtpSession(transport)
        transport.queueRead(FakeTransport.response(PtpResponseCode.CANON_NOT_READY, 1))

        val response = session.transaction(PtpOp.EOS_GET_VIEWFINDER_DATA, intArrayOf(0x00200000, 0, 0))

        assertEquals(PtpResponseCode.CANON_NOT_READY, response.code)
        assertNull(response.data)
    }

    @Test
    fun `outgoing data phase is sent after the command`() {
        val transport = FakeTransport()
        val session = PtpSession(transport)
        transport.queueRead(FakeTransport.response(PtpResponseCode.OK, 1))

        session.transaction(PtpOp.EOS_SET_DEVICE_PROP_VALUE_EX, dataOut = ByteArray(12))

        assertEquals(2, transport.writes.size)
        assertEquals(PtpContainerType.DATA, PtpCodec.parseHeader(transport.writes[1]).type)
        assertEquals(24, transport.writes[1].size)
    }
}
