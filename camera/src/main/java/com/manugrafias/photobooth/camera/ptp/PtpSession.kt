package com.manugrafias.photobooth.camera.ptp

/** Result of a PTP transaction: response code, response parameters and the optional data phase. */
class PtpResponse(val code: Int, val params: IntArray, val data: ByteArray?) {
    val isOk: Boolean get() = code == PtpResponseCode.OK
}

/**
 * Runs PTP transactions (command, optional data, response) over a [PtpTransport].
 *
 * Reads are buffered: when a single USB read returns more than one container (some cameras skip
 * the zero length packet), the extra bytes are kept for the next container.
 */
class PtpSession(
    private val transport: PtpTransport,
    private val logger: PtpLogger = PtpLogger.None,
    private val traceAll: Boolean = false,
) {
    private var nextTransactionId = 1
    private val scratch = ByteArray(SCRATCH_SIZE)
    private var pending = ByteArray(0)

    @Synchronized
    fun transaction(
        code: Int,
        params: IntArray = IntArray(0),
        dataOut: ByteArray? = null,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): PtpResponse {
        // OpenSession always uses transaction id 0 (ISO 15740 section 9.3.1).
        val transactionId = if (code == PtpOp.OPEN_SESSION) 0 else nextTransactionId++
        val startedAt = System.nanoTime()

        transport.write(PtpCodec.command(code, transactionId, params), timeoutMs)
        if (dataOut != null) {
            val container = PtpCodec.data(code, transactionId, dataOut)
            transport.write(container, timeoutMs)
            if (container.size % transport.maxPacketSize == 0) {
                transport.write(ByteArray(0), timeoutMs)
            }
        }

        var data: ByteArray? = null
        while (true) {
            val (header, payload) = readContainer(timeoutMs)
            when (header.type) {
                PtpContainerType.DATA -> data = payload
                PtpContainerType.RESPONSE -> {
                    if (header.transactionId != transactionId) {
                        logger.log("PTP: unexpected transaction id ${header.transactionId}, expected $transactionId")
                    }
                    val response = PtpResponse(header.code, PtpCodec.parseParams(payload), data)
                    if (traceAll || (!response.isOk && response.code !in QUIET_CODES)) {
                        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                        logger.log(
                            "PTP ${PtpOp.name(code)}(${params.joinToString { "0x%X".format(it) }}) -> " +
                                "${hex16(response.code)} data=${data?.size ?: 0}B ${elapsedMs}ms",
                        )
                    }
                    return response
                }
                PtpContainerType.EVENT -> logger.log("PTP: event on bulk pipe ${hex16(header.code)}")
                else -> {
                    pending = ByteArray(0)
                    throw PtpProtocolException("Unknown container type ${header.type}")
                }
            }
        }
    }

    /** Drops any buffered bytes. Used after an I/O error before retrying. */
    @Synchronized
    fun reset() {
        pending = ByteArray(0)
    }

    private fun readContainer(timeoutMs: Int): Pair<PtpCodec.Header, ByteArray> {
        fill(PtpCodec.HEADER_SIZE, timeoutMs)
        val header = PtpCodec.parseHeader(pending)
        if (header.length < PtpCodec.HEADER_SIZE || header.length > MAX_CONTAINER_SIZE) {
            pending = ByteArray(0)
            throw PtpProtocolException("Invalid container length ${header.length}")
        }

        val payload = ByteArray(header.length - PtpCodec.HEADER_SIZE)
        var have = minOf(pending.size - PtpCodec.HEADER_SIZE, payload.size)
        System.arraycopy(pending, PtpCodec.HEADER_SIZE, payload, 0, have)
        pending = pending.copyOfRange(PtpCodec.HEADER_SIZE + have, pending.size)

        var emptyReads = 0
        while (have < payload.size) {
            val read = transport.read(scratch, scratch.size, timeoutMs)
            if (read == 0) {
                if (++emptyReads > MAX_EMPTY_READS) throw PtpIoException("Too many empty reads")
                continue
            }
            val take = minOf(read, payload.size - have)
            System.arraycopy(scratch, 0, payload, have, take)
            have += take
            if (read > take) pending = scratch.copyOfRange(take, read)
        }
        return header to payload
    }

    private fun fill(minBytes: Int, timeoutMs: Int) {
        var emptyReads = 0
        while (pending.size < minBytes) {
            val read = transport.read(scratch, scratch.size, timeoutMs)
            if (read == 0) {
                // Zero length packet that terminated the previous data phase.
                if (++emptyReads > MAX_EMPTY_READS) throw PtpIoException("Too many empty reads")
                continue
            }
            pending += scratch.copyOfRange(0, read)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5_000

        // Multiple of every USB 2.0 bulk max packet size (64/512).
        private const val SCRATCH_SIZE = 512 * 1024
        private const val MAX_CONTAINER_SIZE = 200 * 1024 * 1024
        private const val MAX_EMPTY_READS = 4

        /** Expected "try again" answers while live view starts; not worth logging. */
        private val QUIET_CODES = setOf(PtpResponseCode.CANON_NOT_READY, PtpResponseCode.DEVICE_BUSY)
    }
}
