package com.photobooth.client.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.photobooth.client.data.discovery.EndpointType
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.discovery.TailscaleUtils
import com.photobooth.client.data.local.BackupSettingsStore
import com.photobooth.client.data.local.TokenStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class UsbConnectionState(
    val usbConnected: Boolean = false,
    val usbDataConnected: Boolean = false,
    val usbTetheringActive: Boolean = false,
    val usbAdbActive: Boolean = false,
    val activeUsbServerUrl: String? = null,
    val activeUsbSourceLabel: String? = null,
    val statusLabel: String = "USB disconnected"
)

@Singleton
class UsbConnectionMonitor @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val serverDiscoveryManager: ServerDiscoveryManager,
    private val backupSettingsStore: BackupSettingsStore,
    private val backupScheduler: BackupScheduler,
    private val tokenStore: TokenStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private var evaluationJob: Job? = null

    private val _state = MutableStateFlow(UsbConnectionState())
    val state: StateFlow<UsbConnectionState> = _state.asStateFlow()

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return

        val usbFilter = IntentFilter().apply {
            addAction(ACTION_USB_STATE)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val wasConnected = _state.value.usbConnected
                val snapshot = readCurrentSnapshot(intent)
                updateSnapshotOnly(snapshot)
                val becameConnected = !wasConnected && snapshot.usbConnected
                val becameDisconnected = wasConnected && !snapshot.usbConnected
                val dataToggledOn = snapshot.usbDataConnected && !_state.value.usbDataConnected
                if (becameConnected || dataToggledOn || action == ACTION_USB_STATE || becameDisconnected) {
                    scheduleEvaluateAndTransfer(triggerBackupIfReady = snapshot.usbConnected)
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(context, receiver, usbFilter, ContextCompat.RECEIVER_EXPORTED)
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val ethRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            runCatching {
                cm.registerNetworkCallback(
                    ethRequest,
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            scheduleEvaluateAndTransfer(triggerBackupIfReady = true)
                        }

                        override fun onLost(network: Network) {
                            scheduleEvaluateAndTransfer(triggerBackupIfReady = false)
                        }
                    }
                )
            }
        }

        // Initial check on app launch
        val initial = readCurrentSnapshot(null)
        updateSnapshotOnly(initial)
        if (initial.usbConnected) {
            scheduleEvaluateAndTransfer(triggerBackupIfReady = true)
        }
    }

    fun isUsbConnectedNow(): Boolean = readCurrentSnapshot(null).usbConnected

    fun refreshAndTriggerIfConnected(forceTrigger: Boolean = false) {
        val snap = readCurrentSnapshot(null)
        updateSnapshotOnly(snap)
        scheduleEvaluateAndTransfer(triggerBackupIfReady = snap.usbConnected || forceTrigger, debounceMs = 150L)
    }

    private fun scheduleEvaluateAndTransfer(
        triggerBackupIfReady: Boolean,
        debounceMs: Long = USB_DEBOUNCE_MS
    ) {
        evaluationJob?.cancel()
        evaluationJob = scope.launch {
            delay(debounceMs)
            val snap = readCurrentSnapshot(null)
            if (!snap.usbConnected) {
                _state.value = snap.copy(
                    activeUsbServerUrl = null,
                    activeUsbSourceLabel = null,
                    statusLabel = "USB disconnected"
                )
                // If active URL was a USB tunnel, seamlessly fall back to LAN/Tailscale.
                if (TailscaleUtils.classifyEndpoint(tokenStore.getServerBaseUrl()) == EndpointType.USB) {
                    serverDiscoveryManager.discoverBestServer(updateActiveUrl = true, preferUsb = false)
                }
                return@launch
            }

            val usbServer = serverDiscoveryManager.discoverUsbServer(updateActiveUrl = true)
            val label = when {
                usbServer != null -> "USB connected • ${usbServer.source.label} (${usbServer.url})"
                snap.usbTetheringActive -> "USB tethering active • checking server..."
                snap.usbAdbActive -> "USB debugging connected • run adb reverse tcp:3000 tcp:3000"
                snap.usbDataConnected -> "USB connected • enable USB tethering or adb reverse"
                else -> "USB power connected"
            }
            _state.value = snap.copy(
                activeUsbServerUrl = usbServer?.url,
                activeUsbSourceLabel = usbServer?.source?.label,
                statusLabel = label
            )

            if (!triggerBackupIfReady) return@launch
            if (tokenStore.getSessionToken().isNullOrBlank()) return@launch
            val settings = backupSettingsStore.getSnapshot()
            if (!settings.usbTransferEnabled || settings.syncPaused) return@launch

            val canTransfer = usbServer != null ||
                !settings.wifiOnly ||
                serverDiscoveryManager.isOnUnmeteredWifi()
            if (canTransfer) {
                backupScheduler.triggerUsbBackup(settings)
            }
        }
    }

    private fun updateSnapshotOnly(snap: UsbConnectionState) {
        val current = _state.value
        val label = when {
            !snap.usbConnected -> "USB disconnected"
            current.activeUsbServerUrl != null -> "USB connected • ${current.activeUsbSourceLabel} (${current.activeUsbServerUrl})"
            snap.usbTetheringActive -> "USB tethering active"
            snap.usbAdbActive -> "USB debugging connected"
            snap.usbDataConnected -> "USB connected"
            else -> "USB power connected"
        }
        _state.value = snap.copy(
            activeUsbServerUrl = if (snap.usbConnected) current.activeUsbServerUrl else null,
            activeUsbSourceLabel = if (snap.usbConnected) current.activeUsbSourceLabel else null,
            statusLabel = label
        )
    }

    private fun readCurrentSnapshot(incomingIntent: Intent?): UsbConnectionState {
        val batteryIntent = if (incomingIntent?.action == Intent.ACTION_BATTERY_CHANGED) {
            incomingIntent
        } else {
            runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
        }
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val usbPlugged = (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0

        val usbIntent = if (incomingIntent?.action == ACTION_USB_STATE) {
            incomingIntent
        } else {
            runCatching {
                context.registerReceiver(null, IntentFilter(ACTION_USB_STATE))
            }.getOrNull()
        }

        val usbStateConnected = usbIntent?.getBooleanExtra(USB_CONNECTED, false) ?: false
        val usbAdb = usbIntent?.getBooleanExtra(USB_FUNCTION_ADB, false) ?: false
        val usbRndis = (usbIntent?.getBooleanExtra(USB_FUNCTION_RNDIS, false) ?: false) ||
            (usbIntent?.getBooleanExtra(USB_FUNCTION_NCM, false) ?: false)
        val tetherActive = usbRndis || serverDiscoveryManager.hasActiveUsbTetherNetwork()

        val powerDisconnected = incomingIntent?.action == Intent.ACTION_POWER_DISCONNECTED
        val isConnected = if (powerDisconnected && !usbStateConnected && !tetherActive) {
            false
        } else {
            usbPlugged || usbStateConnected || tetherActive
        }

        return UsbConnectionState(
            usbConnected = isConnected,
            usbDataConnected = usbStateConnected || tetherActive,
            usbTetheringActive = tetherActive,
            usbAdbActive = usbAdb
        )
    }

    companion object {
        const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"
        private const val USB_CONNECTED = "connected"
        private const val USB_FUNCTION_ADB = "adb"
        private const val USB_FUNCTION_RNDIS = "rndis"
        private const val USB_FUNCTION_NCM = "ncm"
        private const val USB_DEBOUNCE_MS = 1200L
    }
}
