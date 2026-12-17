package com.tuananh.peatsair.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.tuananh.peatsair.core.PeatsStateStore

/**
 * Triggers instant AirPods-style popup and SPP/BLE handshake the moment SoundPEATS C30 connects.
 */
class BluetoothEventReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val name = try { device?.name.orEmpty() } catch (_: Exception) { "" }
        val mac = device?.address.orEmpty()

        PeatsStateStore.loadPrefs(context)
        val savedMac = PeatsStateStore.state.deviceMac
        val isMatch = name.lowercase().contains("soundpeats") ||
            name.lowercase().contains("c30") ||
            (savedMac.isNotBlank() && mac.equals(savedMac, ignoreCase = true))

        if (!isMatch) return

        val connected = when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
                intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED
            else -> false
        }

        val disconnected = when (action) {
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> true
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
                intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_DISCONNECTED
            else -> false
        }

        val svcIntent = Intent(context, PeatsMonitorService::class.java).apply {
            putExtra(PeatsMonitorService.EXTRA_MAC, mac)
            putExtra(PeatsMonitorService.EXTRA_NAME, name)
            if (connected) this.action = PeatsMonitorService.ACTION_DEVICE_CONNECTED
            else if (disconnected) this.action = PeatsMonitorService.ACTION_DEVICE_DISCONNECTED
        }

        if (connected || disconnected) {
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(svcIntent)
                else context.startService(svcIntent)
            } catch (_: Exception) {
                // Fallback if OS restricts background FGS start
                PeatsMonitorService.instance?.handleExternalConnectionEvent(connected, mac, name)
            }
        }
    }
}
