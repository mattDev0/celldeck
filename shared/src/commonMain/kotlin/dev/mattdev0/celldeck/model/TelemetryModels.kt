package dev.mattdev0.celldeck.model

data class DashboardState(
    val networkType: String = "",
    val networkModeCode: String = "",
    val networkModeLabel: String = "",
    val operatorName: String = "",
    val signalLevel: Int = 0,
    val mobileDataEnabled: Boolean = false,
    val wanIp: String = "",
    val lanIp: String = "",
    val onlineDuration: String = "",
    val uptimeSeconds: Long = 0L,
    val lteBands: String = "",
    val nrBand: String = "",
    val totalBandwidthLabel: String = "",
    val lteRsrpDbm: Int? = null,
    val nrRsrpDbm: Int? = null,
    val nrSinrDb: Int? = null,
    val lteSinrDb: Int? = null,
    val downMbps: Double = 0.0,
    val upMbps: Double = 0.0,
    val sessionRxBytes: Long = 0L,
    val sessionTxBytes: Long = 0L,
    val monthlyTotalMb: Double? = null,
    val wifi24Enabled: Boolean = false,
    val wifi5Enabled: Boolean = false,
    val wifi24Ssid: String = "",
    val wifi5Ssid: String = "",
    val connectedCount: Int = 0,
    val temperatureC: Int? = null,
    val cpuPercent: Double? = null,
    val memoryFreeKb: Long? = null,
    val memoryTotalKb: Long? = null,
    val deviceInfo: DeviceHardwareInfo = DeviceHardwareInfo(),
    val lastUpdatedMs: Long = 0L,
)

data class DeviceHardwareInfo(
    val boardType: String = "",
    val iduModel: String = "",
    val firmwareVersion: String = "",
    val hardwareVersion: String = "",
    val iduFirmwareVersion: String = "",
    val iduHardwareVersion: String = "",
    val moduleType: String = "",
    val imei: String = "",
    val imsi: String = "",
    val iccid: String = "",
    val eid: String = "",
    val simSlot: String = "",
    val deviceSn: String = "",
    val linkSpeedMbps: String = "",
)

data class SignalState(
    val networkType: String = "",
    val networkModeCode: String = "",
    val networkModeLabel: String = "",
    val operatorName: String = "",
    val lte: RadioMetrics = RadioMetrics(),
    val nr: RadioMetrics = RadioMetrics(),
    val neighbours: List<NeighbourCell> = emptyList(),
)

data class RadioMetrics(
    val band: String = "",
    val bandwidthMhz: String = "",
    val rsrpDbm: Int? = null,
    val rsrqDb: Int? = null,
    val sinrDb: Int? = null,
    val rssiDbm: Int? = null,
    val pci: String = "",
    val earfcnOrArfcn: String = "",
    val enbId: String = "",
    val cellId: String = "",
    val cqi: String = "",
    val dlMcs: String = "",
    val ulMcs: String = "",
    val dlQam: String = "",
    val ulQam: String = "",
    val rank: String = "",
    val bler: String = "",
    val mimo: String = "",
) {
    val hasData: Boolean
        get() = rsrpDbm != null || band.isNotBlank() || pci.isNotBlank()
}

data class NeighbourCell(
    val rat: String,
    val pci: String,
    val rsrpDbm: Int?,
    val frequency: String,
)
