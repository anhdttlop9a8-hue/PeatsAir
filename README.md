<h1 align="center">PeatsAir C30 v1.0.0</h1>

<p align="center">
  <b>Trợ lý điều khiển &amp; Mod thông minh cho SoundPEATS C30 (Bluetrum BT8972H) — Lõi Rust Native + Popup AirPods iOS 26</b><br/>
  Popup 3D 120Hz • Auto-Transparency (Sony XM5) • Dynamic Loudness EQ ISO 226 • Sleep Mode • Radar tìm tai nghe Kalman
</p>

<p align="center">
  <a href="https://github.com/anhdttlop9a8-hue/PeatsAir/releases/latest/download/app-debug.apk">
    <b>⬇️ Tải PeatsAir C30 v1.0.0 (.APK - ARM64)</b>
  </a>
</p>

---

## ✨ Tính năng nổi bật

1. **Popup kiểu AirPods iOS 26 toàn hệ thống (`AirPodsLiquidPopup` + `AirPod3DShowcaseView`)**
   - Chạy ở **120Hz** với lò xo giảm chấn tính trực tiếp trong **Rust (`physics.rs`)**: trượt từ đáy có độ nảy, mở nắp hộp `0° → 96°`, cặp tai nghe nâng lên xoay 3D có độ sâu, đổi 3 màu vỏ (*Obsidian / Pearl / Titanium*), vuốt xuống đóng có lực đàn hồi rubber-band.
   - Hiển thị pin **Tai Trái (L) • Tai Phải (R) • Hộp sạc** kèm nút gạt nhanh **ANC / Xuyên âm / Game Mode / Khóa chạm** ngay trên popup.
2. **Giao thức Bluetrum BT8972H chuẩn thực tế (`protocol.rs` + `PeatsBluetoothEngine`)**
   - Kết nối kép **Classic SPP RFCOMM (`00001101`)** & **BLE GATT (`00001100-D102-11E1-9B23-00025B00A5A5`)** + bắt gói quảng bá BLE mở hộp.
   - Điều khiển đầy đủ: Hybrid ANC 4 mức (`ANC / Thích ứng / Xuyên âm / Tắt`), Game Mode, Khóa cảm ứng chạm, LDAC Hi-Res, Multipoint 2 thiết bị, Dynamic Bass, Space Audio, Sóng rung đẩy nước màng loa, Nhật ký Hex TX/RX trực tiếp.
3. **Tính năng Mod độc quyền (lõi DSP Rust `dsp.rs`)**
   - **Auto-Transparency (kiểu Sony XM5):** Tạm dừng nhạc tự chuyển sang Xuyên âm, phát tiếp tự trả về ANC.
   - **Dynamic Loudness EQ (ISO 226):** Tự bù sub-bass & treble khi nghe âm lượng nhỏ (`20–55%`), vặn to tự trả phẳng; kèm 6 preset & chỉnh tay **EQ 10-band phần cứng**.
   - **Sleep Mode thông minh:** Hẹn ngủ `15–60 phút` tự giảm dần âm lượng 45s cuối → dừng nhạc → khóa cảm ứng chạm & tắt ANC.
   - **Radar Tìm Tai Nghe (`RssiRadarView`):** Bộ lọc **Kalman 1D** ước tính khoảng cách theo mét từ sóng BLE + còi phần cứng kết hợp sóng sine `3.45 kHz` tách cứng kênh Trái / Phải.

---

## 🛠️ Kiến trúc & Tự Build từ mã nguồn

```text
PeatsAir/
├── rust_core/                 # Lõi Rust cdylib (libpeatsair_core.so, 16 KB ELF aligned)
│   ├── src/protocol.rs        # Đóng/mở gói tin Bluetrum 0xFF 0x04 & BLE Adv
│   ├── src/dsp.rs             # ISO 226 Dynamic Loudness EQ & Kalman RSSI Radar
│   ├── src/physics.rs         # Lò xo 120Hz & khớp nối 3D AirPods Popup
│   └── src/jni_raw.rs         # Zero-crate JNI FFI trực tiếp tới NDK 27
└── app/src/main/java/com/tuananh/peatsair/
    ├── core/                  # RustCore JNI & PeatsStateStore
    ├── bluetooth/             # PeatsBluetoothEngine (SPP + BLE GATT + AudioTrack)
    ├── service/               # PeatsMonitorService & BluetoothEventReceiver
    └── ui/                    # AirPodsLiquidPopup, AirPod3DShowcaseView, LiquidGlassCard, RssiRadarView
```

Yêu cầu: **Rust (`aarch64-linux-android`)**, **Android NDK 27**, **JDK 17**, **Android SDK 35**, **Gradle 8.10.2**.

```powershell
# 1. Build lõi Rust ARM64 (16 KB page-aligned)
cd rust_core
cargo test
cargo build --release --target aarch64-linux-android
copy ..\target\aarch64-linux-android\release\libpeatsair_core.so ..\app\src\main\jniLibs\arm64-v8a\

# 2. Build APK Android
cd ..
gradle assembleDebug --no-daemon
```

---

## 📄 Bản quyền & Liên hệ

- **Tác giả:** **Tuấn Anh** (`© 2026 Tuấn Anh`)
- **Điện thoại / Zalo:** `0355824060`
- **Email:** `anhdtt.lop9a8@gmail.com`
