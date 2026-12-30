# NUVIX — Android App + XIAO ESP32-C3 Firmware (NimBLE)

A complete BLE companion app and Arduino sketch for sending **long UTF-8 text (English, Cyrillic, etc.)** and triggering **animated robot eyes** from an Android phone to a **128×64 SSD1306 OLED display** powered by a **Seeed Studio XIAO ESP32-C3**.

## One-Click Download

Grab the ready-to-use files from the **[Releases](https://github.com/Dimon-7770206/nuvix/releases/latest)** tab:
- **`NUVIX-v1.1.0.apk`** — Android app (install directly on your phone, no PC build required)
- **`nuvix_esp32c3.ino`** — Arduino sketch for the Seeed Studio XIAO ESP32-C3

---

## Hardware & Components (Bill of Materials)

| Component | Specification | Qty | Notes |
| :--- | :--- | :---: | :--- |
| **Microcontroller Board** | **Seeed Studio XIAO ESP32-C3** | 1 | RISC-V MCU, built-in BLE 5.0, USB-C, 3.3V logic |
| **OLED Display** | **0.96" OLED 128×64 (SSD1306, I²C)** | 1 | 4-pin module (`VCC`, `GND`, `SDA`, `SCL`) |
| **Push Buttons** | Tactile momentary switch | 2 | Wired to `GND` using internal `INPUT_PULLUP` |
| **Jumper Wires** | Male-to-Female / Female-to-Female | 1 set | For connecting OLED & buttons |
| **Breadboard / Perfboard** | Standard mini breadboard or PCB | 1 | Optional for prototyping or final enclosure |
| **USB-C Data Cable** | USB-C (data-capable, not charge-only) | 1 | For flashing firmware and 5V power |
| **LiPo Battery (Optional)** | 3.7V single-cell LiPo | 1 | For portable builds (XIAO ESP32-C3 has built-in charging pads) |
| **Resistors (Battery Divider)** | 10 kΩ (1/4W) | 2 | Voltage divider on `D0` to measure LiPo battery level |
| **Power Switch (Optional)** | SPDT / slide switch | 1 | Disconnects battery `+` from the divider / board |

> **Warning:** XIAO ESP32-C3 GPIOs use **3.3V logic**. Always power the OLED display from `3V3`, not `5V`.

### Wiring Pinout

| Part Pin | XIAO ESP32-C3 Pin | ESP32-C3 GPIO | Function |
| :--- | :---: | :---: | :--- |
| OLED `VCC` | `3V3` | — | Power (3.3V) |
| OLED `GND` | `GND` | — | Ground |
| OLED `SDA` | **`D5`** | GPIO 7 | I²C Data (set in `Wire.begin(D5, D4)`) |
| OLED `SCL` | **`D4`** | GPIO 6 | I²C Clock (set in `Wire.begin(D5, D4)`) |
| Button UP (one leg) | **`D1`** | GPIO 3 | Text: Scroll up · Robot Eyes: Next mood |
| Button DOWN (one leg) | **`D2`** | GPIO 4 | Single press: Scroll down / Exit eyes · **Double press: Toggle status shade** |
| Both buttons (other leg) | `GND` | — | Pulled low when pressed |
| Battery `+` (via switch + `10 kΩ`) | **`D0`** | GPIO 2 | Analog battery voltage sensing (`ADC1_CH2`, 1:2 divider) |
| Resistor `10 kΩ` (`D0` to `GND`) | **`GND`** | — | Lower leg of the battery voltage divider |

---

## Project Structure

```text
nuvix/
├── android/                          # Android app (Kotlin + Jetpack Compose, Material 3)
├── firmware/
│   └── nuvix_esp32c3/
│       └── nuvix_esp32c3.ino         # Arduino sketch for XIAO ESP32-C3 (NimBLE-Arduino 2.x + U8g2)
└── .github/
    └── workflows/
        └── build-apk.yml             # Automated APK build & release workflow
```

---

## Features

### Android App
- One-tap BLE discovery & connection to `NUVIX` + **auto-reconnect** toggle
- Automatic high-MTU negotiation (up to `517`) for fast transfers
- Safe UTF-8 chunking for long texts (up to **32,768 bytes**) with live progress bar and board **ACK**
- **Live OLED 128×64 Preview** — shows both wrapped text (21 chars/line, 5 lines/screen, **▲ / ▼** scroll) and **live animated Robot Eyes**
- **Robot Eyes button** with selectable expressions: `Auto`, `Normal`, `Happy`, `Surprised`, `Sleepy`, and `Wink` (works as an in-app preview even while disconnected!)
- **Clear Screen** command
- Persistent **Text History** (up to 50 entries, quick resend & delete)
- Clean dark Material 3 UI

### Arduino Firmware (`nuvix_esp32c3.ino`)
- Smooth, non-blocking **~30 FPS animated robot eyes** on the 128×64 SSD1306 OLED (natural blinking, occasional double-blinks, smooth gaze interpolation, subtle breathing bounce)
- Full **English & Cyrillic UTF-8** text rendering via `u8g2_font_6x12_t_cyrillic`
- Physical button controls (`D1` / `D2`) for scrolling text or cycling/exiting eye expressions
- **Double-press `D2` (right button)** to toggle a compact **top status shade** showing Bluetooth connection status and live **LiPo battery level** (percentage + horizontal bar indicator from the `D0` 10 kΩ / 10 kΩ voltage divider)
- Connection watchdog & automatic re-advertising after disconnect
- Backward compatible with plain text writes from **nRF Connect**

---

## BLE Protocol (Nordic UART Service)

- **Service UUID:** `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`
- **RX UUID (Phone → ESP32):** `6E400002-B5A3-F393-E0A9-E50E24DCCA9E`
- **TX UUID (ESP32 → Phone, ACK):** `6E400003-B5A3-F393-E0A9-E50E24DCCA9E`

| Opcode | Payload | Description | ACK |
| :---: | :--- | :--- | :--- |
| `0x01` | First UTF-8 chunk | **START** — clears buffer and starts a new message | — |
| `0x02` | Next UTF-8 chunk | **CHUNK** — appends UTF-8 data safely without splitting chars | — |
| `0x03` | *(none)* | **END** — exits eyes mode and renders assembled text on OLED | `OK:<bytes>` |
| `0x04` | *(none)* | **CLEAR** — exits eyes mode and clears the OLED screen | `OK:CLEAR` |
| `0x05` | Optional mode byte (`0x00`–`0x05`) | **EYES** — starts animated robot eyes (`0`=Auto, `1`=Normal, `2`=Happy, `3`=Surprised, `4`=Sleepy, `5`=Wink) | `OK:EYES:<mode>` |

Buffer limit on the ESP32-C3 is **32,768 bytes**. Sending raw text without an opcode (e.g., from nRF Connect) is also supported and renders directly on the OLED.

---

## 1. Flashing the XIAO ESP32-C3

1. Install **Arduino IDE** (2.x recommended) and add the **ESP32 by Espressif Systems** board package.
2. Install these libraries from the Library Manager:
   - **U8g2** (by oliver)
   - **NimBLE-Arduino** (**version 2.x**)
3. Download **`nuvix_esp32c3.ino`** from **[Releases](https://github.com/Dimon-7770206/nuvix/releases/latest)** and place it inside a folder named `nuvix_esp32c3/` (or open `firmware/nuvix_esp32c3/nuvix_esp32c3.ino` from the repo).
4. Select board **XIAO_ESP32C3**, pick the correct COM port, and click **Upload**.
5. After booting, the OLED displays **`Waiting for connection`**.

---

## 2. Installing the Android APK

1. Open the **[Releases](https://github.com/Dimon-7770206/nuvix/releases/latest)** tab and tap **`NUVIX-v1.1.0.apk`** to download in one click.
2. Open the downloaded `.apk` on your Android phone (Android 8.0 / API 26+) and allow installing from unknown sources if prompted.
3. Launch **NUVIX**, tap **Connect**, and grant Bluetooth permissions.
4. Once connected, the status turns green and shows the negotiated **MTU** (e.g., `MTU 517`).
5. Tap **Show Eyes** to play animated robot eyes on the OLED (and pick any expression chip), or type/paste text and tap **Send**.

---

## 3. Building from Source (Optional)

### GitHub Actions
Every push to `main` builds `app-debug.apk` automatically in the **Actions** tab (`NUVIX-debug-apk`). Pushing a tag matching `v*` (e.g., `v1.1.0`) automatically publishes a GitHub Release with both the `.apk` and `nuvix_esp32c3.ino`.

### Android Studio
1. Open the `android/` directory in **Android Studio** (JDK 17 + Android SDK Platform 35).
2. Let Gradle sync finish, then select **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Output: `android/app/build/outputs/apk/debug/app-debug.apk`.
