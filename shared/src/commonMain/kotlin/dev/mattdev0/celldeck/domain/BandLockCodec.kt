package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.CellLockState
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Encodes/decodes ZLT cmd 161 hex band bitmasks and cmd 160 physical cell lock records.
 */
object BandLockCodec {

    fun parseBandMaskHex(hexMask: String): Set<Int> {
        val clean = hexMask.trim()
        if (clean.isEmpty() || clean.all { it == '0' }) return emptySet()
        val bitsMsb = buildString(clean.length * 4) {
            for (ch in clean) {
                val nibble = ch.digitToIntOrNull(16) ?: continue
                append(nibble.toString(2).padStart(4, '0'))
            }
        }
        val bitsLsbFirst = bitsMsb.reversed()
        val bands = linkedSetOf<Int>()
        for (i in bitsLsbFirst.indices) {
            if (bitsLsbFirst[i] == '1') {
                bands.add(i + 1)
            }
        }
        return bands
    }

    fun encodeBandMaskHex(bands: Set<Int>): String {
        if (bands.isEmpty()) return "0"
        val maxBand = bands.max()
        val bitCount = ((maxBand + 3) / 4) * 4
        val bitsLsb = CharArray(bitCount) { '0' }
        for (band in bands) {
            if (band in 1..bitCount) {
                bitsLsb[band - 1] = '1'
            }
        }
        val bitsMsb = bitsLsb.reversed().joinToString("")
        val hex = StringBuilder(bitsMsb.length / 4)
        for (i in bitsMsb.indices step 4) {
            val nibble = bitsMsb.substring(i, i + 4).toInt(2)
            hex.append(nibble.toString(16))
        }
        return hex.toString().trimStart('0').ifEmpty { "0" }
    }

    fun parseCmd161(obj: JsonObject): BandLockState {
        if (ZltProtocol.isLimitedAccess(obj)) {
            return BandLockState(restricted = true)
        }
        val supported4gHex = obj.str("custom_band_4g_mask")
            .takeIf { it.isNotBlank() && it != "0" }
            ?: obj.str("all_band_4g")
        val supported5gHex = obj.str("custom_band_5g_mask")
            .takeIf { it.isNotBlank() && it != "0" }
            ?: obj.str("all_band_5g")

        val supported4g = parseBandMaskHex(supported4gHex).sorted()
        val supported5g = parseBandMaskHex(supported5gHex).sorted()
        val hasAnyBandData = supported4g.isNotEmpty() || supported5g.isNotEmpty()

        return BandLockState(
            band4gEnabled = obj.str("band_4g_switch") == "1",
            supported4gBands = supported4g,
            locked4gBands = parseBandMaskHex(obj.str("band_4g_mask")),
            band5gEnabled = obj.str("band_5g_switch") == "1",
            supported5gBands = supported5g,
            locked5gBands = parseBandMaskHex(obj.str("band_5g_mask")),
            restricted = !hasAnyBandData,
        )
    }

    fun buildCmd161Payload(state: BandLockState): Map<String, JsonElement> = buildMap {
        put("band4gRadio", JsonPrimitive(if (state.band4gEnabled) "1" else "0"))
        put("lock4gBand", JsonPrimitive(encodeBandMaskHex(state.locked4gBands)))
        put("band5gRadio", JsonPrimitive(if (state.band5gEnabled) "1" else "0"))
        put("lock5gBand", JsonPrimitive(encodeBandMaskHex(state.locked5gBands)))
    }

    fun parseCmd160(obj: JsonObject): CellLockState {
        if (ZltProtocol.isLimitedAccess(obj)) {
            return CellLockState(restricted = true)
        }
        val lteFreqs = obj.str("lte_lock_freq").splitCsv()
        val ltePcis = obj.str("lte_lock_pci").splitCsv()
        val lteEntries = lteFreqs.indices.mapNotNull { i ->
            if (lteFreqs[i].isBlank()) null else CellLockEntry(freq = lteFreqs[i], pci = ltePcis.getOrElse(i) { "" })
        }

        val nrBands = obj.str("nr_lock_cell_band").splitCsv()
        val nrFreqs = obj.str("nr_lock_freq").splitCsv()
        val nrPcis = obj.str("nr_lock_pci").splitCsv()
        val nrCount = maxOf(nrBands.size, nrFreqs.size, nrPcis.size)
        val nrEntries = (0 until nrCount).mapNotNull { i ->
            val freq = nrFreqs.getOrElse(i) { "" }
            val pci = nrPcis.getOrElse(i) { "" }
            val band = nrBands.getOrElse(i) { "" }
            if (freq.isBlank() && pci.isBlank() && band.isBlank()) null
            else CellLockEntry(band = band, freq = freq, pci = pci)
        }

        return CellLockState(
            lteLockEnabled = obj.str("lte_lock_sw") == "1",
            lteStatus = lockStatusLabel(obj.str("lock_4g_flag")),
            lteEntries = lteEntries,
            nrLockEnabled = obj.str("nr_lock_sw") == "1",
            nrStatus = lockStatusLabel(obj.str("lock_5g_flag")),
            nrEntries = nrEntries,
            currentLteFreq = obj.str("FREQ").mainCell(),
            currentLtePci = obj.str("PCI").mainCell(),
            currentNrBand = obj.str("current_band_5g").mainCell(),
            currentNrFreq = obj.str("FREQ_5G").mainCell(),
            currentNrPci = obj.str("PCI_5G").mainCell(),
            requiresReboot = obj.str("lockPhy_isRest") == "1",
            restricted = false,
            lteBandByCell = cellDetails(
                lteFreqs, ltePcis, obj.str("bandValue").splitCsv(),
                obj.str("FREQ"), obj.str("PCI"), obj.str("current_band"),
            ),
            nrScsByCell = cellDetails(
                nrFreqs, nrPcis, obj.str("nr_lock_scs").splitCsv(),
                obj.str("FREQ_5G"), obj.str("PCI_5G"), obj.str("current_scs_5g"),
            ),
        )
    }

    /**
     * Fields for a cell lock save. [webUiState] is set for firmware whose web UI also sends each
     * cell's 4G band and 5G subcarrier spacing: they are filled in for cells the router reported
     * and left empty for typed-in ones, as its page does when it doesn't ask for them.
     */
    fun buildCmd160Payload(
        isNr: Boolean,
        enabled: Boolean,
        entries: List<CellLockEntry>,
        webUiState: CellLockState? = null,
    ): Map<String, JsonElement> {
        val cells = if (enabled) entries else emptyList()
        fun csv(value: (CellLockEntry) -> String) = JsonPrimitive(cells.joinToString(",") { value(it).trim() })
        val prefix = if (isNr) "nr" else "lte"
        return buildMap {
            put("${prefix}_lock_sw", JsonPrimitive(if (enabled) "1" else "0"))
            // InputRules accepts "n78"; the router takes the number.
            if (isNr) put("nr_lock_cell_band", csv { it.band.trim().removePrefix("n").removePrefix("N") })
            put("${prefix}_lock_freq", csv { it.freq })
            put("${prefix}_lock_pci", csv { it.pci })
            if (webUiState != null) {
                if (isNr) {
                    put("nr_lock_scs", csv { webUiState.nrScsByCell[cellKey(it.freq, it.pci)].orEmpty() })
                } else {
                    put("bandValue", csv { webUiState.lteBandByCell[cellKey(it.freq, it.pci)].orEmpty() })
                }
            }
        }
    }

    private fun cellKey(freq: String, pci: String) = "${freq.trim()}/${pci.trim()}"

    private fun cellDetails(
        freqs: List<String>,
        pcis: List<String>,
        details: List<String>,
        currentFreqs: String,
        currentPcis: String,
        currentDetails: String,
    ): Map<String, String> = buildMap {
        fun add(freq: String, pci: String, detail: String) {
            val value = detail.trim()
            if (freq.isNotBlank() && value.isNotEmpty() && value.all { it.isDigit() }) put(cellKey(freq, pci), value)
        }
        val currentPciList = currentPcis.splitCells()
        val currentDetailList = currentDetails.splitCells()
        currentFreqs.splitCells().forEachIndexed { i, freq ->
            add(freq, currentPciList.getOrElse(i) { "" }, currentDetailList.getOrElse(i) { "" })
        }
        freqs.forEachIndexed { i, freq -> add(freq, pcis.getOrElse(i) { "" }, details.getOrElse(i) { "" }) }
    }

    private fun lockStatusLabel(flag: String): String = when (flag) {
        "1" -> "Locked"
        "-1" -> "Lock Failed"
        else -> "Unlocked"
    }

    /** With carrier aggregation the current cells come joined, main cell first: "1650+1506+200". */
    private fun String.splitCells(): List<String> = split("+").map { it.trim() }

    private fun String.mainCell(): String = splitCells().first()

    /** Keeps empty items, so the parallel frequency, PCI and band lists stay aligned. */
    private fun String.splitCsv(): List<String> =
        if (isBlank()) emptyList() else split(",").map { it.trim() }
}
