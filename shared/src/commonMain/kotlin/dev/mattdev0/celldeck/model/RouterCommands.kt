package dev.mattdev0.celldeck.model

data class RouterCommands(
    val signal: Int = 205,
    val traffic: Int? = 18,
    val system: Int = 207,
    val clients: Int = 402,
    val wifiClients24: Int? = 224,
    val wifiClients5: Int? = 225,
    val neighbours: Int = 342,
    val networkMode: Int = 218,
    val mobileDataStatus: Int = 222,
    val wifiStatus: Int? = null,
    val wifiConfigStatus: Int? = null,
    val wifiReadyStatus: Int? = null,
)
