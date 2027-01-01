package com.photobooth.client.worker

import com.photobooth.client.data.discovery.EndpointType
import com.photobooth.client.data.discovery.TailscaleUtils
import com.photobooth.client.data.local.BackupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class UsbTransferPolicyTest {

    @Test
    fun classifiesUsbLoopbackAndDetectsUsbTetherInterfaces() {
        assertEquals(EndpointType.USB, TailscaleUtils.classifyEndpoint("http://127.0.0.1:3000"))
        assertEquals(EndpointType.USB, TailscaleUtils.classifyEndpoint("http://localhost:8080"))

        assertTrue(TailscaleUtils.isUsbTetherInterfaceName("rndis0"))
        assertTrue(TailscaleUtils.isUsbTetherInterfaceName("usb0"))
        assertTrue(TailscaleUtils.isUsbTetherInterfaceName("ncm0"))
        assertFalse(TailscaleUtils.isUsbTetherInterfaceName("wlan0"))
        assertFalse(TailscaleUtils.isUsbTetherInterfaceName("rmnet_data0"))
    }

    @Test
    fun extractsUsbGatewayUrlsPrioritizingConfiguredPort() {
        val gateways = listOf(
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("192.168.42.129")
        )
        val urls = TailscaleUtils.extractUsbGatewayUrls(gateways, 4000)
        assertEquals(
            listOf(
                "http://192.168.42.129:4000",
                "http://192.168.42.129:3000",
                "http://192.168.42.129:8080"
            ),
            urls
        )
    }

    @Test
    fun usbTransferPolicyAllowsUsbAndWifiButBlocksCellularWallChargerWhenWifiOnly() {
        assertTrue(
            PhotoBackupWorker.shouldAllowUsbTransfer(
                wifiOnly = true,
                onUsbTransport = true,
                onUnmeteredWifi = false
            )
        )
        assertTrue(
            PhotoBackupWorker.shouldAllowUsbTransfer(
                wifiOnly = true,
                onUsbTransport = false,
                onUnmeteredWifi = true
            )
        )
        assertFalse(
            PhotoBackupWorker.shouldAllowUsbTransfer(
                wifiOnly = true,
                onUsbTransport = false,
                onUnmeteredWifi = false
            )
        )
        assertTrue(
            PhotoBackupWorker.shouldAllowUsbTransfer(
                wifiOnly = false,
                onUsbTransport = false,
                onUnmeteredWifi = false
            )
        )
        assertTrue(BackupSettings().usbTransferEnabled)
    }
}
