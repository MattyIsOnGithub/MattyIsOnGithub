package com.matty.signalmapper

import android.net.wifi.WifiManager
import android.os.Looper
import android.telephony.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.CellInfoLteBuilder
import org.robolectric.shadows.CellSignalStrengthLteBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignalReaderTest {
    private val app = RuntimeEnvironment.getApplication()
    private val tm = app.getSystemService(TelephonyManager::class.java)

    @Before fun sim() {
        shadowOf(tm).setTelephonyManagerForSubscriptionId(SubscriptionManager.getDefaultDataSubscriptionId(), tm)
        shadowOf(tm).setSimState(TelephonyManager.SIM_STATE_READY)
    }

    private fun read(state: Int, cells: List<CellInfo>): Sample {
        shadowOf(tm).setServiceState(ServiceState().apply { this.state = state })
        shadowOf(tm).setAllCellInfo(cells); shadowOf(tm).setCallbackCellInfos(cells)
        val r = SignalReader(app); r.start(); shadowOf(Looper.getMainLooper()).idle()
        return r.read(Pt(0f, 0f), 0f).also { r.stop() }
    }

    private fun lte(rsrp: Int, registered: Boolean) = CellInfoLteBuilder.newBuilder().setRegistered(registered)
        .setCellSignalStrength(CellSignalStrengthLteBuilder.newBuilder().setRsrp(rsrp).build()).build()

    @Test fun usesServingCellNotNeighbours() {
        val s = read(ServiceState.STATE_IN_SERVICE, listOf(lte(-70, false), lte(-101, true)))
        assertEquals(-101, s.cellDbm); assertEquals("4G", s.cellType)
    }

    @Test fun noServiceAndAirplaneModeDiffer() {
        assertEquals(NO_SERVICE, read(ServiceState.STATE_OUT_OF_SERVICE, emptyList()).cellType)
        assertNull(read(ServiceState.STATE_POWER_OFF, emptyList()).cellType)
    }

    @Test fun readsWifi() {
        @Suppress("DEPRECATION") val info = app.getSystemService(WifiManager::class.java).connectionInfo
        shadowOf(info).run { setRssi(-57); setSSID("Home"); setFrequency(5180); setNetworkId(1) }
        val s = read(ServiceState.STATE_IN_SERVICE, emptyList())
        assertEquals(-57, s.wifiDbm); assertEquals("Home", s.ssid); assertEquals(5180, s.wifiMhz)
    }
}
