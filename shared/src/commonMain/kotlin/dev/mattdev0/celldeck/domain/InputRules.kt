package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import kotlinx.coroutines.CancellationException

/**
 * Like [runCatching], but never swallows coroutine cancellation.
 */
internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

/**
 * Validation shared by both apps so a bad value never reaches the router.
 * Each function returns a user-facing message, or null when the input is valid.
 */
object InputRules {

    private const val AUTH_OPEN = "0"
    private const val AUTH_ENHANCED_OPEN = "7"

    fun usesWifiPassword(authType: String): Boolean = authType != AUTH_OPEN && authType != AUTH_ENHANCED_OPEN

    fun ssidError(ssid: String): String? {
        val bytes = ssid.trim().encodeToByteArray().size
        return when {
            bytes == 0 -> "Enter a network name"
            bytes > 32 -> "Network name is too long (max 32 bytes)"
            else -> null
        }
    }

    fun wifiPasswordError(authType: String, password: String): String? {
        if (!usesWifiPassword(authType)) return null
        val isHexKey = password.length == 64 && password.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
        if (isHexKey) return null
        return when {
            password.length < 8 -> "Password must be at least 8 characters"
            password.length > 63 -> "Password must be at most 63 characters"
            password.any { it.code !in 0x20..0x7E } -> "Use letters, digits and standard symbols only"
            else -> null
        }
    }

    fun bandLockError(state: BandLockState): String? = when {
        state.band5gEnabled && state.locked5gBands.isEmpty() -> "Pick at least one 5G band, or turn the 5G lock off"
        state.band4gEnabled && state.locked4gBands.isEmpty() -> "Pick at least one 4G band, or turn the 4G lock off"
        else -> null
    }

    fun cellLockError(isNr: Boolean, enabled: Boolean, entries: List<CellLockEntry>): String? {
        if (!enabled) return null
        if (entries.isEmpty()) return "Enter the cell to lock"
        val maxPci = if (isNr) 1007 else 503
        for (entry in entries) {
            if (isNr && entry.band.trim().removePrefix("n").removePrefix("N").toIntOrNull() == null) {
                return "Band must be a number, e.g. 78"
            }
            if (entry.freq.trim().toLongOrNull()?.takeIf { it >= 0 } == null) {
                return if (isNr) "ARFCN must be a number" else "EARFCN must be a number"
            }
            val pci = entry.pci.trim().toIntOrNull()
            if (pci == null || pci !in 0..maxPci) return "PCI must be 0–$maxPci"
        }
        return null
    }
}
