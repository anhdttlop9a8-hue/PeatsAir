package com.tuananh.peatsair.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.tuananh.peatsair.core.PeatsStateStore
import com.tuananh.peatsair.core.RustCore
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

/**
 * Dual-transport SoundPEATS C30 (Bluetrum BT8972H) controller.
 * Verified UUIDs directly extracted from PeatsAudio 1.9.46:
 *   - Classic SPP RFCOMM: 00001101-0000-1000-8000-00805F9B34FB
 *   - BLE GATT Service:   00001100-D102-11E1-9B23-00025B00A5A5
 *   - BLE GATT Write:     00001101-D102-11E1-9B23-00025B00A5A5
 *   - BLE GATT Notify:    00001102-D102-11E1-9B23-00025B00A5A5
 */
@SuppressLint("MissingPermission")
class PeatsBluetoothEngine(private val context: Context) {

    companion object {
        val UUID_SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val UUID_BLE_SERVICE: UUID = UUID.fromString("00001100-D102-11E1-9B23-00025B00A5A5")
        val UUID_BLE_WRITE: UUID = UUID.fromString("00001101-D102-11E1-9B23-00025B00A5A5")
        val UUID_BLE_NOTIFY: UUID = UUID.fromString("00001102-D102-11E1-9B23-00025B00A5A5")
        val UUID_CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager.adapter
    private val txExecutor = Executors.newSingleThreadExecutor()
    private val rxExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var sppSocket: BluetoothSocket? = null
    @Volatile private var sppOut: OutputStream? = null
    @Volatile private var bleGatt: BluetoothGatt? = null
    @Volatile private var bleWriteChar: BluetoothGattCharacteristic? = null
    @Volatile private var isConnecting = false

    private val bleScanActive = AtomicBoolean(false)
    private var radarMode = false
    private var lastCaseOpenPopupMs = 0L

    // AudioTrack directional Find-My-Bud siren
    private val sirenRunning = AtomicBoolean(false)
    private var sirenThread: Thread? = null

    var onPopupTriggerRequested: ((reason: String) -> Unit)? = null

    fun findBondedSoundPeatsDevices(): List<BluetoothDevice> {
        val ad = adapter ?: return emptyList()
        return try {
            val bonded = ad.bondedDevices?.toList().orEmpty()
            val preferred = bonded.filter { d ->
                val n = d.name?.lowercase().orEmpty()
                n.contains("soundpeats") || n.contains("peats") || n.contains("c30")
            }
            if (preferred.isNotEmpty()) preferred else bonded
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun autoConnectBestDevice(triggerPopupOnSuccess: Boolean = false) {
        val devices = findBondedSoundPeatsDevices()
        val savedMac = PeatsStateStore.state.deviceMac
        val target = devices.firstOrNull { it.address.equals(savedMac, ignoreCase = true) }
            ?: devices.firstOrNull { (it.name ?: "").lowercase().contains("c30") }
            ?: devices.firstOrNull { (it.name ?: "").lowercase().contains("soundpeats") }
            ?: return
        connectToDevice(target, triggerPopupOnSuccess)
    }

    fun connectToDevice(device: BluetoothDevice, triggerPopupOnSuccess: Boolean = false) {
        if (isConnecting) return
        isConnecting = true

        val name = try { device.name ?: "SoundPEATS C30" } catch (_: Exception) { "SoundPEATS C30" }
        val mac = device.address
        PeatsStateStore.update {
            it.copy(deviceName = name, deviceMac = mac, transport = "Đang kết nối...")
        }
        PeatsStateStore.savePrefs(context)
        PeatsStateStore.appendLog("Kết nối $name ($mac)...")

        txExecutor.execute {
            disconnectInternal()
            val sppOk = tryConnectSpp(device)
            if (sppOk) {
                isConnecting = false
                PeatsStateStore.update {
                    it.copy(connected = true, transport = "SPP RFCOMM (Native)", deviceName = name, deviceMac = mac)
                }
                PeatsStateStore.appendLog("SPP RFCOMM kết nối thành công")
                pollAllDeviceStates()
                if (triggerPopupOnSuccess) {
                    mainHandler.post { onPopupTriggerRequested?.invoke("SPP Connected") }
                }
            } else {
                PeatsStateStore.appendLog("SPP không phản hồi, chuyển sang BLE GATT...")
                mainHandler.post {
                    tryConnectBleGatt(device, triggerPopupOnSuccess)
                }
            }
        }
    }

    private fun tryConnectSpp(device: BluetoothDevice): Boolean {
        return try {
            val sock = try {
                device.createRfcommSocketToServiceRecord(UUID_SPP)
            } catch (_: Exception) {
                device.createInsecureRfcommSocketToServiceRecord(UUID_SPP)
            }
            try { adapter?.cancelDiscovery() } catch (_: Exception) {}
            sock.connect()
            sppSocket = sock
            sppOut = sock.outputStream
            startSppReader(sock.inputStream)
            true
        } catch (e: Exception) {
            PeatsStateStore.appendLog("SPP err: ${e.message?.take(48)}")
            false
        }
    }

    private fun startSppReader(input: InputStream) {
        rxExecutor.execute {
            val buf = ByteArray(1024)
            val acc = ArrayList<Byte>(256)
            try {
                while (sppSocket?.isConnected == true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    for (i in 0 until n) acc.add(buf[i])
                    drainAccumulatedFrames(acc)
                }
            } catch (_: Exception) {
            } finally {
                if (bleGatt == null) {
                    PeatsStateStore.update { it.copy(connected = false, transport = "Ngắt kết nối") }
                    PeatsStateStore.appendLog("SPP đã ngắt kết nối")
                }
            }
        }
    }

    private fun drainAccumulatedFrames(acc: ArrayList<Byte>) {
        while (acc.size >= 8) {
            // Sync to SOF = 0xFF
            val sofIdx = acc.indexOf(0xFF.toByte())
            if (sofIdx < 0) {
                acc.clear()
                return
            }
            if (sofIdx > 0) {
                acc.subList(0, sofIdx).clear()
            }
            if (acc.size < 8) return
            val payloadLen = acc[3].toInt() and 0xFF
            val totalLen = 8 + payloadLen
            if (totalLen > 128) {
                // Corrupt header byte, advance 1
                acc.removeAt(0)
                continue
            }
            if (acc.size < totalLen) return
            val frame = ByteArray(totalLen) { acc[it] }
            acc.subList(0, totalLen).clear()
            handleIncomingFrame(frame)
        }
    }

    private fun tryConnectBleGatt(device: BluetoothDevice, triggerPopupOnSuccess: Boolean) {
        try {
            val cb = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        PeatsStateStore.appendLog("BLE GATT connected, discovering services...")
                        gatt.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        isConnecting = false
                        bleGatt = null
                        bleWriteChar = null
                        if (sppSocket?.isConnected != true) {
                            PeatsStateStore.update { it.copy(connected = false, transport = "Ngắt kết nối") }
                        }
                        try { gatt.close() } catch (_: Exception) {}
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    isConnecting = false
                    val svc = gatt.getService(UUID_BLE_SERVICE)
                    val writeC = svc?.getCharacteristic(UUID_BLE_WRITE)
                    val notifyC = svc?.getCharacteristic(UUID_BLE_NOTIFY)
                    if (writeC != null && notifyC != null) {
                        bleWriteChar = writeC
                        gatt.setCharacteristicNotification(notifyC, true)
                        val cccd = notifyC.getDescriptor(UUID_CCCD)
                        if (cccd != null) {
                            if (Build.VERSION.SDK_INT >= 33) {
                                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                            } else {
                                @Suppress("DEPRECATION")
                                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                @Suppress("DEPRECATION")
                                gatt.writeDescriptor(cccd)
                            }
                        }
                        PeatsStateStore.update {
                            it.copy(connected = true, transport = "BLE GATT (Native)")
                        }
                        PeatsStateStore.appendLog("BLE GATT SoundPEATS sẵn sàng")
                        txExecutor.execute {
                            Thread.sleep(220)
                            pollAllDeviceStates()
                        }
                        if (triggerPopupOnSuccess) {
                            mainHandler.post { onPopupTriggerRequested?.invoke("BLE Connected") }
                        }
                    } else {
                        PeatsStateStore.update {
                            it.copy(connected = false, transport = "Chưa tìm thấy dịch vụ C30")
                        }
                        PeatsStateStore.appendLog("Không thấy GATT 00001100 trên thiết bị này")
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value ?: return
                    handleIncomingFrame(bytes)
                }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray
                ) {
                    handleIncomingFrame(value)
                }
            }
            bleGatt = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            isConnecting = false
            PeatsStateStore.update { it.copy(connected = false, transport = "Lỗi BLE") }
            PeatsStateStore.appendLog("BLE connect err: ${e.message}")
        }
    }

    fun disconnect() {
        txExecutor.execute { disconnectInternal() }
    }

    private fun disconnectInternal() {
        try { sppSocket?.close() } catch (_: Exception) {}
        sppSocket = null
        sppOut = null
        try { bleGatt?.disconnect(); bleGatt?.close() } catch (_: Exception) {}
        bleGatt = null
        bleWriteChar = null
        isConnecting = false
        PeatsStateStore.update { it.copy(connected = false, transport = "Đã ngắt kết nối") }
    }

    fun sendAction(action: Int, arg: Int = 0) {
        if (!RustCore.isLoaded) return
        val pkt = RustCore.nativeBuildCommand(action, arg)
        if (pkt.isEmpty()) return
        sendRawPacket(pkt)
    }

    fun pollAllDeviceStates() {
        txExecutor.execute {
            val queries = intArrayOf(
                RustCore.ACT_GET_LEFT_BATTERY,
                RustCore.ACT_GET_RIGHT_BATTERY,
                RustCore.ACT_GET_BOX_BATTERY,
                RustCore.ACT_GET_VERSION,
                RustCore.ACT_GET_ANC,
                RustCore.ACT_GET_GAME_MODE,
                RustCore.ACT_GET_TOUCH_LOCK,
                RustCore.ACT_GET_MULTIPOINT,
                RustCore.ACT_GET_LDAC,
                RustCore.ACT_GET_DYNAMIC_BASS,
                RustCore.ACT_GET_SPACE_AUDIO
            )
            for (q in queries) {
                val pkt = RustCore.nativeBuildCommand(q, 0)
                writeBytesImmediate(pkt)
                try { Thread.sleep(55) } catch (_: InterruptedException) { break }
            }
        }
    }

    fun applyEq10Band(gainsDb: FloatArray, masterGainDb: Float = 0f) {
        if (!RustCore.isLoaded || gainsDb.size < 10) return
        val freqs = RustCore.nativeGetEqBandFreqs()
        txExecutor.execute {
            for (i in 0 until 10) {
                val pkt = RustCore.nativeBuildEqBandPacket(
                    totalBands = 10,
                    band1Based = i + 1,
                    masterGainDb = masterGainDb,
                    freqHz = freqs[i].toInt(),
                    gainDb = gainsDb[i].coerceIn(-6f, 6f),
                    qFactor = 1.41f
                )
                writeBytesImmediate(pkt)
                try { Thread.sleep(28) } catch (_: InterruptedException) { break }
            }
            PeatsStateStore.appendLog("TX EQ 10-band applied")
        }
    }

    private fun sendRawPacket(bytes: ByteArray) {
        txExecutor.execute { writeBytesImmediate(bytes) }
    }

    private fun writeBytesImmediate(bytes: ByteArray) {
        val hex = bytes.joinToString(" ") { "%02X".format(it) }
        val out = sppOut
        if (out != null && sppSocket?.isConnected == true) {
            try {
                out.write(bytes)
                out.flush()
                PeatsStateStore.appendLog("TX(SPP) $hex")
                return
            } catch (e: Exception) {
                PeatsStateStore.appendLog("TX SPP fail: ${e.message?.take(36)}")
            }
        }
        val gatt = bleGatt
        val ch = bleWriteChar
        if (gatt != null && ch != null) {
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeCharacteristic(ch, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                } else {
                    @Suppress("DEPRECATION")
                    ch.value = bytes
                    @Suppress("DEPRECATION")
                    gatt.writeCharacteristic(ch)
                }
                PeatsStateStore.appendLog("TX(BLE) $hex")
            } catch (e: Exception) {
                PeatsStateStore.appendLog("TX BLE fail: ${e.message?.take(36)}")
            }
        }
    }

    private fun handleIncomingFrame(raw: ByteArray) {
        if (!RustCore.isLoaded) return
        val parsed = JSONObject(RustCore.nativeParsePacket(raw))
        val valid = parsed.optBoolean("valid", false)
        val rawHex = parsed.optString("raw", "")
        if (!valid) {
            PeatsStateStore.appendLog("RX(raw) $rawHex")
            return
        }
        val type = parsed.optString("type", "other")
        val value = parsed.optInt("value", -1)
        val text = parsed.optString("text", "")
        PeatsStateStore.appendLog("RX($type=$value) $rawHex")

        PeatsStateStore.update { st ->
            when (type) {
                "battery_left" -> if (value in 0..100) st.copy(leftBattery = value) else st
                "battery_right" -> if (value in 0..100) st.copy(rightBattery = value) else st
                "battery_box" -> if (value in 0..100) st.copy(boxBattery = value) else st
                "version" -> if (text.isNotBlank()) st.copy(firmwareVersion = text) else st
                "anc_mode" -> if (value in 0..3) st.copy(ancMode = value) else st
                "game_mode" -> st.copy(gameMode = value == 1)
                "touch_lock" -> st.copy(touchLocked = value == 1)
                "multipoint" -> st.copy(multipoint = value == 1)
                "ldac" -> st.copy(ldac = value == 1)
                "dynamic_bass" -> st.copy(dynamicBass = value == 1)
                "space_audio" -> st.copy(spaceAudio = value == 1)
                "find_left" -> st.copy(findLeftActive = value == 1)
                "find_right" -> st.copy(findRightActive = value == 1)
                else -> st
            }
        }
    }

    // ==================== BLE ADVERTISEMENT SCANNER (CASE OPEN + RSSI RADAR) ====================

    private val bleScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = try { device.name ?: result.scanRecord?.deviceName ?: "" } catch (_: Exception) { "" }
            val rssi = result.rssi
            val targetMac = PeatsStateStore.state.deviceMac
            val mfg = result.scanRecord?.manufacturerSpecificData

            var matchedC30 = name.lowercase().contains("soundpeats") ||
                name.lowercase().contains("c30") ||
                (targetMac.isNotBlank() && device.address.equals(targetMac, ignoreCase = true))

            if (mfg != null && mfg.size() > 0 && RustCore.isLoaded) {
                for (i in 0 until mfg.size()) {
                    val companyId = mfg.keyAt(i)
                    val bytes = mfg.valueAt(i) ?: continue
                    val adv = JSONObject(RustCore.nativeParseBleAdvertisement(companyId, bytes))
                    val advMac = adv.optString("classicMac", "")
                    val hasBatt = adv.optBoolean("hasBattery", false)
                    val isMacMatch = targetMac.isNotBlank() && advMac.equals(targetMac, ignoreCase = true)

                    if (isMacMatch || (matchedC30 && hasBatt)) {
                        matchedC30 = true
                        if (hasBatt) {
                            val l = adv.optInt("left", -1)
                            val r = adv.optInt("right", -1)
                            val b = adv.optInt("box", -1)
                            PeatsStateStore.update { st ->
                                st.copy(
                                    leftBattery = if (l in 0..100) l else st.leftBattery,
                                    rightBattery = if (r in 0..100) r else st.rightBattery,
                                    boxBattery = if (b in 0..100) b else st.boxBattery,
                                    leftCharging = adv.optBoolean("leftCharging", st.leftCharging),
                                    rightCharging = adv.optBoolean("rightCharging", st.rightCharging),
                                    boxCharging = adv.optBoolean("boxCharging", st.boxCharging)
                                )
                            }
                            val now = System.currentTimeMillis()
                            if (PeatsStateStore.state.popupEnabled && rssi > -68 && now - lastCaseOpenPopupMs > 45_000L) {
                                lastCaseOpenPopupMs = now
                                mainHandler.post { onPopupTriggerRequested?.invoke("Case Open BLE ($rssi dBm)") }
                            }
                        }
                    }
                }
            }

            if (matchedC30 && radarMode && RustCore.isLoaded) {
                val filtered = RustCore.nativeFilterRssi(rssi.toFloat(), -59f)
                if (filtered.size >= 3) {
                    PeatsStateStore.update {
                        it.copy(
                            rssiDbm = filtered[0],
                            distanceMeters = filtered[1],
                            proximityHeat = filtered[2]
                        )
                    }
                }
            }
        }
    }

    fun startBleScan(highFrequencyRadar: Boolean) {
        val scanner = adapter?.bluetoothLeScanner ?: return
        radarMode = highFrequencyRadar
        if (highFrequencyRadar && RustCore.isLoaded) {
            RustCore.nativeResetRssiFilter()
        }
        stopBleScan()
        try {
            val settings = ScanSettings.Builder()
                .setScanMode(if (highFrequencyRadar) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
                .build()
            scanner.startScan(null, settings, bleScanCallback)
            bleScanActive.set(true)
            PeatsStateStore.update { it.copy(radarScanning = highFrequencyRadar) }
        } catch (e: Exception) {
            PeatsStateStore.appendLog("BLE scan err: ${e.message}")
        }
    }

    fun stopBleScan() {
        if (!bleScanActive.compareAndSet(true, false)) return
        radarMode = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(bleScanCallback)
        } catch (_: Exception) {}
        PeatsStateStore.update { it.copy(radarScanning = false) }
    }

    // ==================== DIRECTIONAL LEFT / RIGHT FIND-MY-BUD AUDIO SIREN ====================

    /**
     * Plays a high-visibility pulsed 3.4 kHz tone panned 100% Left (-1) or 100% Right (+1)
     * in addition to the SoundPEATS hardware beep command.
     */
    fun startDirectionalFindTone(channel: Int) {
        stopDirectionalFindTone()
        if (channel == 0) return
        sirenRunning.set(true)
        sirenThread = Thread {
            val sr = 44100
            val chunkSamples = sr / 10 // 100ms stereo frames
            val pcm = ShortArray(chunkSamples * 2)
            val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, pcm.size * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            try {
                track.play()
                var phase = 0.0
                var tick = 0
                val freq = 3450.0
                val phaseInc = 2.0 * PI * freq / sr
                while (sirenRunning.get()) {
                    val on = (tick % 6) < 3 // 300ms chirp, 300ms pause
                    for (i in 0 until chunkSamples) {
                        val s = if (on) (sin(phase) * 26000.0).toInt().toShort() else 0
                        phase += phaseInc
                        if (phase > 2.0 * PI) phase -= 2.0 * PI
                        pcm[i * 2] = if (channel <= 0) s else 0
                        pcm[i * 2 + 1] = if (channel >= 0) s else 0
                    }
                    track.write(pcm, 0, pcm.size)
                    tick++
                }
            } catch (_: Exception) {
            } finally {
                try { track.stop(); track.release() } catch (_: Exception) {}
            }
        }.apply { start() }
    }

    fun stopDirectionalFindTone() {
        sirenRunning.set(false)
        sirenThread?.interrupt()
        sirenThread = null
    }

    fun release() {
        stopDirectionalFindTone()
        stopBleScan()
        disconnectInternal()
        txExecutor.shutdownNow()
        rxExecutor.shutdownNow()
    }
}
