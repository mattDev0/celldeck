package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.RouterModel

data class SpeedSample(
    val downMbps: Double,
    val upMbps: Double,
)

/**
 * Computes live Mbps from WAN byte counters (`cmd 18`, or `cmd 133` where 18 is unknown, on X17U/X17M;
 * `cmd 1002` on S200), or from a 10-second sliding window over `cmd 205` `flow_dl`/`flow_ul` (MB) on X20,
 * where `cmd 18` skips mobile traffic.
 *
 * Some routers refresh their byte counters only every 7–11 seconds (the X17U does), so most polls see
 * the same value. Speed is therefore measured between counter changes, and the last speed is kept
 * until the next change or until the counters stay still for longer than the router's usual gap.
 */
class SpeedEstimator(
    private val windowMs: Long = 10_000L,
) {
    private data class BytePoint(val timestampMs: Long, val rxBytes: Long, val txBytes: Long)

    private var lastSample: BytePoint? = null
    private var lastChange: BytePoint? = null
    private var lastRate = IDLE
    private val changeGapsMs = ArrayDeque<Long>()

    private data class FlowPoint(
        val timestampMs: Long,
        val dlMb: Double,
        val ulMb: Double,
    )

    private val flowWindow = ArrayDeque<FlowPoint>()

    fun reset() {
        resetBytes()
        flowWindow.clear()
    }

    private fun resetBytes() {
        lastSample = null
        lastChange = null
        lastRate = IDLE
        changeGapsMs.clear()
    }

    fun update(
        model: RouterModel,
        timestampMs: Long,
        rxBytes: Long?,
        txBytes: Long?,
        flowDlMb: Double?,
        flowUlMb: Double?,
    ): SpeedSample {
        if (model.usesFlowWindowSpeed) {
            return updateFlowWindow(timestampMs, flowDlMb, flowUlMb)
        }
        return updateByteDelta(timestampMs, rxBytes, txBytes)
    }

    private fun updateByteDelta(timestampMs: Long, rxBytes: Long?, txBytes: Long?): SpeedSample {
        if (rxBytes == null || txBytes == null) {
            resetBytes()
            return IDLE
        }
        val previous = lastSample
        if (previous != null && timestampMs <= previous.timestampMs) return IDLE
        val point = BytePoint(timestampMs, rxBytes, txBytes)
        lastSample = point

        val change = lastChange
        if (change == null || rxBytes < change.rxBytes || txBytes < change.txBytes) {
            // First reading, or the counters restarted (router reboot or reconnect).
            resetBytes()
            lastSample = point
            lastChange = point
            return IDLE
        }
        val sinceChangeMs = timestampMs - change.timestampMs
        if (rxBytes == change.rxBytes && txBytes == change.txBytes) {
            // No new reading yet. Keep the last speed for up to 1.5x the router's usual update gap.
            val holdMs = ((changeGapsMs.maxOrNull() ?: 0L) * 3 / 2).coerceAtMost(MAX_HOLD_MS)
            if (sinceChangeMs > holdMs) lastRate = IDLE
            return lastRate
        }

        val elapsedSec = sinceChangeMs / 1000.0
        lastRate = SpeedSample(
            downMbps = ((rxBytes - change.rxBytes) * 8.0) / (elapsedSec * 1_000_000.0),
            upMbps = ((txBytes - change.txBytes) * 8.0) / (elapsedSec * 1_000_000.0),
        )
        lastChange = point
        changeGapsMs.addLast(sinceChangeMs)
        while (changeGapsMs.size > RECENT_GAPS) changeGapsMs.removeFirst()
        return lastRate
    }

    private fun updateFlowWindow(timestampMs: Long, flowDlMb: Double?, flowUlMb: Double?): SpeedSample {
        if (flowDlMb == null || flowUlMb == null) return SpeedSample(0.0, 0.0)
        flowWindow.addLast(FlowPoint(timestampMs, flowDlMb, flowUlMb))
        while (flowWindow.size > 2 && timestampMs - flowWindow.first().timestampMs > windowMs) {
            flowWindow.removeFirst()
        }
        if (flowWindow.size < 2) return SpeedSample(0.0, 0.0)
        val oldest = flowWindow.first()
        val newest = flowWindow.last()
        val elapsedSec = (newest.timestampMs - oldest.timestampMs) / 1000.0
        if (elapsedSec <= 0.5) return SpeedSample(0.0, 0.0)

        val dDlMb = (newest.dlMb - oldest.dlMb).coerceAtLeast(0.0)
        val dUlMb = (newest.ulMb - oldest.ulMb).coerceAtLeast(0.0)
        // ZLT `flow_dl`/`flow_ul` are reported in MB (1024*1024 bytes or 10^6 bytes -> * 8 Mbit).
        val downMbps = (dDlMb * 8.0) / elapsedSec
        val upMbps = (dUlMb * 8.0) / elapsedSec
        return SpeedSample(downMbps, upMbps)
    }

    private companion object {
        val IDLE = SpeedSample(0.0, 0.0)
        const val MAX_HOLD_MS = 20_000L
        const val RECENT_GAPS = 3
    }
}
