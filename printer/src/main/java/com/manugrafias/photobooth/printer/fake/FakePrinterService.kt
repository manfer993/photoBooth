package com.manugrafias.photobooth.printer.fake

import com.manugrafias.photobooth.printer.JobState
import com.manugrafias.photobooth.printer.PrintDocument
import com.manugrafias.photobooth.printer.PrintJobStatus
import com.manugrafias.photobooth.printer.PrintOptions
import com.manugrafias.photobooth.printer.PrinterService
import com.manugrafias.photobooth.printer.PrinterStateValue
import com.manugrafias.photobooth.printer.PrinterStatus
import kotlinx.coroutines.delay

/** Simulated printer: each copy takes [secondsPerCopy] seconds, like a Selphy (~60 s). */
class FakePrinterService(private val secondsPerCopy: Int = 60) : PrinterService {
    private val jobs = mutableMapOf<Int, Pair<Long, Int>>()
    private var nextJobId = 1

    override suspend fun queryStatus(): PrinterStatus {
        delay(100)
        val busy = jobs.keys.any { stateOf(it) == JobState.PROCESSING }
        return PrinterStatus(
            state = if (busy) PrinterStateValue.PROCESSING else PrinterStateValue.IDLE,
            reasons = listOf("none"),
            errors = emptySet(),
            attributes = mapOf("printer-make-and-model" to listOf("Fake Selphy")),
        )
    }

    override suspend fun print(document: PrintDocument, options: PrintOptions): Int {
        delay(300)
        val id = nextJobId++
        jobs[id] = System.currentTimeMillis() to options.copies
        return id
    }

    override suspend fun jobStatus(jobId: Int): PrintJobStatus =
        PrintJobStatus(jobId, stateOf(jobId), emptyList(), emptySet())

    private fun stateOf(jobId: Int): JobState {
        val (startedAt, copies) = jobs[jobId] ?: return JobState.UNKNOWN
        val elapsed = System.currentTimeMillis() - startedAt
        return when {
            elapsed < 1_000 -> JobState.PENDING
            elapsed < copies * secondsPerCopy * 1_000L -> JobState.PROCESSING
            else -> JobState.COMPLETED
        }
    }
}
