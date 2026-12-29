package com.matty.signalmapper

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.telephony.*

/**
 * Reads WiFi and mobile signal. Fields are updated on the main thread.
 * Mobile readings come from the SIM currently used for data.
 */
@Suppress("DEPRECATION") // WifiManager.connectionInfo is still the only way to poll live RSSI.
@SuppressLint("MissingPermission") // Callers hold the permissions; every call also tolerates refusal.
class SignalReader(private val context: Context) {
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val tm: TelephonyManager = context.getSystemService(TelephonyManager::class.java)
        .createForSubscriptionId(SubscriptionManager.getDefaultDataSubscriptionId())
    private val main = Handler(Looper.getMainLooper())

    private var display: TelephonyDisplayInfo? = null
    private var service = ServiceState.STATE_POWER_OFF
    private var cells: List<CellInfo> = emptyList()
    private var running = false

    private val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener, TelephonyCallback.ServiceStateListener {
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) { display = info }
        override fun onServiceStateChanged(state: ServiceState) { service = state.state }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                tm.requestCellInfoUpdate(context.mainExecutor, object : TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(info: MutableList<CellInfo>) { cells = info }
                    override fun onError(code: Int, detail: Throwable?) { cells = emptyList() }
                })
            } catch (_: RuntimeException) { cells = emptyList() } // no permission, or no radio
            main.postDelayed(this, 2000)
        }
    }

    fun start() {
        running = true
        try { tm.registerTelephonyCallback(context.mainExecutor, callback) } catch (_: RuntimeException) {}
        main.post(poll)
    }

    fun stop() {
        running = false
        main.removeCallbacks(poll)
        try { tm.unregisterTelephonyCallback(callback) } catch (_: RuntimeException) {}
    }

    fun read(at: Pt, walked: Float): Sample {
        val w = try { wifi.connectionInfo } catch (_: RuntimeException) { null }
            ?.takeIf { it.networkId != -1 || it.frequency > 0 }?.takeIf { it.rssi in -120..0 }
        val (dbm, type) = mobile()
        return Sample(
            at, walked, System.currentTimeMillis(), w?.rssi,
            w?.ssid?.trim('"')?.takeUnless { it == WifiManager.UNKNOWN_SSID }, w?.bssid?.takeUnless { it == "02:00:00:00:00:00" },
            w?.frequency?.takeIf { it > 0 }, w?.linkSpeed?.takeIf { it > 0 },
            dbm, type, try { tm.networkOperatorName?.ifEmpty { null } } catch (_: RuntimeException) { null },
        )
    }

    private fun mobile(): Pair<Int?, String?> {
        if (tm.simState != TelephonyManager.SIM_STATE_READY) return null to null
        val serving = cells.firstOrNull { it.isRegistered }
        val strength = serving?.cellSignalStrength
            ?: try { tm.signalStrength?.cellSignalStrengths?.firstOrNull { dbmOf(it) != null } } catch (_: RuntimeException) { null }
        when (service) {
            ServiceState.STATE_POWER_OFF -> return null to null
            // Data-only service can report "out of service" for voice while a cell is still serving us.
            ServiceState.STATE_OUT_OF_SERVICE, ServiceState.STATE_EMERGENCY_ONLY -> if (serving == null) return null to NO_SERVICE
        }
        return strength?.let(::dbmOf) to typeOf(strength)
    }

    private fun typeOf(s: CellSignalStrength?): String? {
        // 4G anchored 5G only shows up in the "display" info, the same source as the status bar icon.
        val fiveG = when (display?.overrideNetworkType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> true
            else -> false
        }
        return when {
            fiveG || s is CellSignalStrengthNr -> "5G"
            s is CellSignalStrengthLte -> "4G"
            s is CellSignalStrengthWcdma || s is CellSignalStrengthTdscdma -> "3G"
            s is CellSignalStrengthGsm -> "2G"
            else -> null
        }
    }

    private fun dbmOf(s: CellSignalStrength): Int? = when (s) {
        is CellSignalStrengthNr -> s.ssRsrp
        is CellSignalStrengthLte -> s.rsrp
        else -> s.dbm
    }.takeIf { it in -160..-20 }
}
