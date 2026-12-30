#include <Arduino.h>
#include <Wire.h>
#include <U8g2lib.h>
#include <NimBLEDevice.h>
#include <vector>
#include <string>
#include <cstdint>
#include <cmath>

// =============================================================================
//  NUVIX — Seeed Studio XIAO ESP32-C3 + 0.96" OLED 128x64 (SSD1306, I2C)
//  Libraries: U8g2 + NimBLE-Arduino 2.x
//  Features:
//    - Long UTF-8 text (English, Cyrillic, etc.) via framed Nordic UART (NUS)
//    - Animated robot eyes mode (Auto, Normal, Happy, Surprised, Sleepy, Wink)
//    - Top status shade (Bluetooth status + LiPo battery level on D0 voltage divider)
// =============================================================================

// OLED 128x64 I2C pins: SDA = D5 (GPIO 7), SCL = D4 (GPIO 6)
#define OLED_SDA_PIN D5
#define OLED_SCL_PIN D4

U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(
  U8G2_R0,
  U8X8_PIN_NONE
);

// Push buttons (wired to GND with internal pull-up)
// In text mode:  D1 = scroll up, D2 = scroll down
// In eyes mode:  D1 = next expression, D2 = exit back to text
// Double-press D2 (right button): toggle top status shade (BT + battery)
#define BUTTON_UP D1
#define BUTTON_DOWN D2

// Battery voltage divider on D0 (GPIO 2, ADC1_CH2):
// Battery(+) -> switch -> 10kΩ -> D0 -> 10kΩ -> GND (ratio = 2.0)
#define BATTERY_PIN D0
static constexpr float BATTERY_DIVIDER_RATIO = 2.0f;
static constexpr float BATTERY_MIN_V = 3.30f;
static constexpr float BATTERY_MAX_V = 4.20f;
static constexpr unsigned long BATTERY_READ_INTERVAL_MS = 1000;
static constexpr unsigned long DOUBLE_CLICK_MS = 400;
static constexpr int STATUS_SHADE_HEIGHT = 14;

// Nordic UART Service (NUS)
#define SERVICE_UUID "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
#define CHAR_RX_UUID "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
#define CHAR_TX_UUID "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

// NUVIX framed protocol opcodes (matches the Android app)
static constexpr uint8_t OP_START = 0x01; // Start new message (+ first UTF-8 chunk)
static constexpr uint8_t OP_CHUNK = 0x02; // Continuation chunk (+ UTF-8 data)
static constexpr uint8_t OP_END   = 0x03; // End message — render assembled text on OLED
static constexpr uint8_t OP_CLEAR = 0x04; // Clear OLED screen
static constexpr uint8_t OP_EYES  = 0x05; // Enter animated robot eyes mode (+ optional 1-byte mode)

// Robot eyes expression modes (0..5)
enum EyeMode : uint8_t {
  EYE_AUTO      = 0,
  EYE_NORMAL    = 1,
  EYE_HAPPY     = 2,
  EYE_SURPRISED = 3,
  EYE_SLEEPY    = 4,
  EYE_WINK      = 5,
  EYE_MODE_COUNT = 6
};

// Safe limits and timings
static constexpr int VISIBLE_LINES = 5;
static constexpr int SCREEN_WIDTH = 128;
static constexpr int SCREEN_HEIGHT = 64;
static constexpr uint16_t RX_MAX_LEN = 512;
static constexpr size_t MAX_TEXT_BYTES = 32768; // ~16,000 Cyrillic or 32,768 ASCII chars
static constexpr unsigned long DEBOUNCE_MS = 160;
static constexpr unsigned long FRAME_TIMEOUT_MS = 8000;
static constexpr unsigned long EYE_FRAME_INTERVAL_MS = 33; // ~30 FPS

// Status messages
const char* TEXT_WAITING = "Waiting for connection";
const char* TEXT_CONNECTED = "Connected";

// Text display state
std::vector<std::string> textLines;
int scrollPosition = 0;
unsigned long lastPress = 0;

// Right button (D2) double-press detection state
bool downButtonLastState = HIGH;
bool downSingleClickPending = false;
unsigned long downFirstClickMs = 0;

// Status shade & battery state
bool statusShadeOpen = false;
float batteryVoltage = 0.0f;
int batteryPercent = 0;
unsigned long lastBatteryReadMs = 0;

// BLE state
NimBLEServer* gServer = nullptr;
NimBLECharacteristic* pTxChar = nullptr;
volatile bool deviceConnected = false;
bool lastObservedConnected = false;
unsigned long lastConnCheckMs = 0;

// Thread-safe buffers between BLE callbacks and loop()
SemaphoreHandle_t textMutex = nullptr;
std::string rxAssemblyBuffer;
bool receivingFramed = false;
unsigned long lastRxMillis = 0;

std::string pendingText;
volatile bool hasNewText = false;
volatile bool pendingClear = false;
volatile bool pendingEyes = false;
volatile uint8_t pendingEyeMode = EYE_AUTO;
std::string pendingAck;
volatile bool hasPendingAck = false;

// Dedicated connection status flags (never lost in races with text writes)
volatile bool pendingStatusUpdate = false;
volatile bool pendingStatusConnected = false;

// Robot eyes animation state
struct RobotEyesState {
  bool active = false;
  uint8_t selectedMode = EYE_AUTO;   // Mode requested by user/app
  uint8_t currentMood = EYE_NORMAL;  // Actual displayed mood (changes automatically in EYE_AUTO)

  float gazeX = 0.0f;
  float gazeY = 0.0f;
  float targetGazeX = 0.0f;
  float targetGazeY = 0.0f;

  float openL = 1.0f;
  float openR = 1.0f;

  bool blinking = false;
  bool doubleBlinkPending = false;
  unsigned long blinkStartMs = 0;
  unsigned long nextBlinkMs = 0;
  unsigned long nextGazeMs = 0;
  unsigned long nextMoodMs = 0;
  unsigned long lastFrameMs = 0;
  unsigned long winkStartMs = 0;
} eyes;

// =============================================================================
//  Helper utilities
// =============================================================================

void queueAckLocked(const std::string& msg) {
  pendingAck = msg;
  hasPendingAck = true;
}

void sendBleAck(const std::string& msg) {
  if (deviceConnected && pTxChar != nullptr && !msg.empty()) {
    pTxChar->setValue(reinterpret_cast<const uint8_t*>(msg.data()), msg.size());
    pTxChar->notify();
  }
}

size_t utf8CharLen(unsigned char c) {
  if ((c & 0x80) == 0)    return 1;
  if ((c & 0xE0) == 0xC0) return 2;
  if ((c & 0xF0) == 0xE0) return 3;
  if ((c & 0xF8) == 0xF0) return 4;
  return 1;
}

void sanitizeUtf8Trailing(std::string& s) {
  if (s.empty()) return;
  size_t len = s.size();
  size_t checkFrom = (len > 4) ? (len - 4) : 0;
  for (size_t i = len; i > checkFrom; --i) {
    unsigned char c = static_cast<unsigned char>(s[i - 1]);
    if ((c & 0xC0) != 0x80) {
      size_t expected = utf8CharLen(c);
      if ((i - 1) + expected > len) {
        s.resize(i - 1);
      }
      return;
    }
  }
}

void drawSafeRBox(int x, int y, int w, int h, int r) {
  if (w < 2 || h < 2) return;
  int maxR = ((w < h) ? w : h) / 2;
  int clampedR = (r < 0) ? 0 : ((r > maxR) ? maxR : r);
  oled.drawRBox(x, y, w, h, clampedR);
}

void updateBatteryReading() {
  uint32_t sumMv = 0;
  constexpr int SAMPLES = 16;
  for (int i = 0; i < SAMPLES; i++) {
    sumMv += analogReadMilliVolts(BATTERY_PIN);
  }
  float pinVoltage = (static_cast<float>(sumMv) / SAMPLES) / 1000.0f;
  batteryVoltage = pinVoltage * BATTERY_DIVIDER_RATIO;

  float pct = (batteryVoltage - BATTERY_MIN_V) / (BATTERY_MAX_V - BATTERY_MIN_V) * 100.0f;
  if (pct < 0.0f) pct = 0.0f;
  if (pct > 100.0f) pct = 100.0f;
  batteryPercent = static_cast<int>(roundf(pct));
}

void drawStatusShade() {
  if (!statusShadeOpen) return;

  // Solid black background to cleanly overlay text or eyes
  oled.setDrawColor(0);
  oled.drawBox(0, 0, SCREEN_WIDTH, STATUS_SHADE_HEIGHT);

  oled.setDrawColor(1);
  // Bottom border line of the shade
  oled.drawHLine(0, STATUS_SHADE_HEIGHT - 1, SCREEN_WIDTH);

  // Small Bluetooth rune icon on the left
  oled.drawVLine(5, 2, 9);
  oled.drawLine(5, 2, 8, 4);
  oled.drawLine(8, 4, 3, 8);
  oled.drawLine(5, 10, 8, 8);
  oled.drawLine(8, 8, 3, 4);

  oled.setFont(u8g2_font_5x7_tr);
  oled.drawStr(12, 9, deviceConnected ? "BT" : "--");

  // Battery percentage text on the right
  char batBuf[8];
  snprintf(batBuf, sizeof(batBuf), "%d%%", batteryPercent);
  int textW = oled.getStrWidth(batBuf);

  // Battery charge line/bar in the top-right corner
  const int barX = 96;
  const int barY = 4;
  const int barW = 28;
  const int barH = 5;
  oled.drawFrame(barX, barY, barW, barH);
  oled.drawBox(barX + barW, barY + 1, 2, barH - 2); // terminal cap

  int fillW = ((barW - 2) * batteryPercent) / 100;
  if (fillW > 0) {
    oled.drawBox(barX + 1, barY + 1, fillW, barH - 2);
  }

  oled.drawStr(barX - textW - 3, 9, batBuf);
}

// =============================================================================
//  Text rendering
// =============================================================================

void setDisplayText(const std::string& rawText) {
  std::string text = rawText;
  sanitizeUtf8Trailing(text);

  textLines.clear();
  oled.setFont(u8g2_font_6x12_t_cyrillic);

  std::string currentLine;
  size_t pos = 0;

  while (pos < text.size()) {
    if (text[pos] == '\r') {
      pos++;
      continue;
    }

    if (text[pos] == '\n') {
      while (!currentLine.empty() && currentLine.back() == ' ') {
        currentLine.pop_back();
      }
      textLines.push_back(currentLine.empty() ? " " : currentLine);
      currentLine.clear();
      pos++;
      continue;
    }

    bool isSpace = (text[pos] == ' ' || text[pos] == '\t');
    size_t start = pos;
    while (pos < text.size() && text[pos] != '\n' && text[pos] != '\r') {
      bool curSpace = (text[pos] == ' ' || text[pos] == '\t');
      if (curSpace != isSpace) break;
      pos++;
    }

    std::string token = text.substr(start, pos - start);

    if (isSpace) {
      for (char& ch : token) {
        if (ch == '\t') ch = ' ';
      }
      if (currentLine.empty()) continue;

      std::string candidate = currentLine + token;
      if (oled.getUTF8Width(candidate.c_str()) <= SCREEN_WIDTH) {
        currentLine = candidate;
      } else {
        while (!currentLine.empty() && currentLine.back() == ' ') {
          currentLine.pop_back();
        }
        textLines.push_back(currentLine);
        currentLine.clear();
      }
    } else {
      std::string candidate = currentLine + token;
      if (oled.getUTF8Width(candidate.c_str()) <= SCREEN_WIDTH) {
        currentLine = candidate;
      } else {
        if (!currentLine.empty()) {
          while (!currentLine.empty() && currentLine.back() == ' ') {
            currentLine.pop_back();
          }
          textLines.push_back(currentLine);
          currentLine.clear();
        }

        if (oled.getUTF8Width(token.c_str()) <= SCREEN_WIDTH) {
          currentLine = token;
        } else {
          size_t i = 0;
          while (i < token.size()) {
            size_t len = utf8CharLen(static_cast<unsigned char>(token[i]));
            if (i + len > token.size()) len = token.size() - i;
            std::string ch = token.substr(i, len);

            if (!currentLine.empty() &&
                oled.getUTF8Width((currentLine + ch).c_str()) > SCREEN_WIDTH) {
              textLines.push_back(currentLine);
              currentLine.clear();
            }
            currentLine += ch;
            i += len;
          }
        }
      }
    }
  }

  while (!currentLine.empty() && currentLine.back() == ' ') {
    currentLine.pop_back();
  }
  if (!currentLine.empty() || textLines.empty()) {
    textLines.push_back(currentLine.empty() ? " " : currentLine);
  }

  scrollPosition = 0;
}

void drawScreen() {
  oled.setDrawColor(1);
  oled.clearBuffer();
  oled.setFont(u8g2_font_6x12_t_cyrillic);

  for (int i = 0; i < VISIBLE_LINES; i++) {
    int index = scrollPosition + i;
    if (index < static_cast<int>(textLines.size())) {
      oled.drawUTF8(
        0,
        12 + i * 12,
        textLines[index].c_str()
      );
    }
  }

  drawStatusShade();
  oled.sendBuffer();
}

void clearDisplayScreen() {
  textLines.clear();
  textLines.push_back(" ");
  scrollPosition = 0;
  oled.setDrawColor(1);
  oled.clearBuffer();
  drawStatusShade();
  oled.sendBuffer();
}

// =============================================================================
//  Animated robot eyes (128x64 OLED)
// =============================================================================

void startRobotEyes(uint8_t mode) {
  if (mode >= EYE_MODE_COUNT) mode = EYE_AUTO;
  const unsigned long now = millis();

  eyes.active = true;
  eyes.selectedMode = mode;
  eyes.currentMood = (mode == EYE_AUTO) ? EYE_NORMAL : mode;
  eyes.targetGazeX = 0.0f;
  eyes.targetGazeY = 0.0f;
  eyes.blinking = false;
  eyes.doubleBlinkPending = false;
  eyes.nextBlinkMs = now + random(1200, 2600);
  eyes.nextGazeMs = now + random(900, 2000);
  eyes.nextMoodMs = now + random(5500, 8500);
  eyes.winkStartMs = now;
  eyes.lastFrameMs = 0; // Render immediately on next loop tick

  Serial.printf("[EYES] Started mode=%u\n", static_cast<unsigned>(mode));
}

void stopRobotEyes() {
  eyes.active = false;
  oled.setDrawColor(1);
}

void updateAndDrawRobotEyes() {
  const unsigned long now = millis();
  if (now - eyes.lastFrameMs < EYE_FRAME_INTERVAL_MS) return;
  eyes.lastFrameMs = now;

  // Automatically cycle expressions in AUTO mode
  if (eyes.selectedMode == EYE_AUTO && now >= eyes.nextMoodMs) {
    static const uint8_t autoPool[] = {
      EYE_NORMAL, EYE_NORMAL, EYE_HAPPY, EYE_SURPRISED, EYE_SLEEPY, EYE_WINK
    };
    const size_t poolLen = sizeof(autoPool) / sizeof(autoPool[0]);
    uint8_t next = autoPool[random(0, static_cast<long>(poolLen))];
    if (next == eyes.currentMood && next != EYE_NORMAL) {
      next = EYE_NORMAL;
    }
    eyes.currentMood = next;
    eyes.winkStartMs = now;
    eyes.nextMoodMs = now + (next == EYE_NORMAL ? random(5000, 8000) : random(3500, 5500));
  }

  // Pick new gaze target periodically
  if (now >= eyes.nextGazeMs) {
    if (eyes.currentMood == EYE_SURPRISED) {
      eyes.targetGazeX = random(-3, 4);
      eyes.targetGazeY = random(-3, 3);
      eyes.nextGazeMs = now + random(600, 1200);
    } else if (eyes.currentMood == EYE_SLEEPY) {
      eyes.targetGazeX = random(-4, 5);
      eyes.targetGazeY = 3.0f;
      eyes.nextGazeMs = now + random(2000, 3500);
    } else if (eyes.currentMood == EYE_HAPPY) {
      eyes.targetGazeX = random(-4, 5);
      eyes.targetGazeY = -2.0f;
      eyes.nextGazeMs = now + random(1500, 2600);
    } else {
      int pick = random(0, 10);
      if (pick < 3) {
        eyes.targetGazeX = 0.0f;
        eyes.targetGazeY = 0.0f;
      } else {
        eyes.targetGazeX = random(-10, 11);
        eyes.targetGazeY = random(-6, 7);
      }
      eyes.nextGazeMs = now + random(900, 2400);
    }
  }

  // Smooth gaze interpolation
  eyes.gazeX += (eyes.targetGazeX - eyes.gazeX) * 0.22f;
  eyes.gazeY += (eyes.targetGazeY - eyes.gazeY) * 0.22f;

  // Base eye openness for the active mood
  float targetOpenL = 1.0f;
  float targetOpenR = 1.0f;

  switch (eyes.currentMood) {
    case EYE_SURPRISED:
      targetOpenL = 1.24f;
      targetOpenR = 1.24f;
      break;
    case EYE_SLEEPY:
      targetOpenL = 0.44f;
      targetOpenR = 0.44f;
      break;
    case EYE_HAPPY:
      targetOpenL = 0.96f;
      targetOpenR = 0.96f;
      break;
    case EYE_WINK: {
      unsigned long phase = (now - eyes.winkStartMs) % 2600;
      targetOpenL = 1.02f;
      targetOpenR = (phase < 1100) ? 0.14f : 1.02f;
      break;
    }
    case EYE_NORMAL:
    default:
      targetOpenL = 1.0f;
      targetOpenR = 1.0f;
      break;
  }

  // Blinking state machine (disabled during an active wink hold)
  if (!eyes.blinking && now >= eyes.nextBlinkMs && eyes.currentMood != EYE_WINK) {
    eyes.blinking = true;
    eyes.blinkStartMs = now;
    if (!eyes.doubleBlinkPending && random(0, 5) == 0) {
      eyes.doubleBlinkPending = true;
    }
  }

  if (eyes.blinking) {
    unsigned long elapsed = now - eyes.blinkStartMs;
    if (elapsed < 85) {
      targetOpenL = 0.08f;
      targetOpenR = 0.08f;
    } else if (elapsed < 195) {
      // Opening back up smoothly
    } else {
      eyes.blinking = false;
      if (eyes.doubleBlinkPending) {
        eyes.doubleBlinkPending = false;
        eyes.nextBlinkMs = now + 170;
      } else {
        eyes.nextBlinkMs = (eyes.currentMood == EYE_SLEEPY)
          ? now + random(1800, 3200)
          : now + random(2400, 5200);
      }
    }
  }

  eyes.openL += (targetOpenL - eyes.openL) * 0.42f;
  eyes.openR += (targetOpenR - eyes.openR) * 0.42f;

  // Subtle idle breathing bob
  float bobY = sinf(static_cast<float>(now) * (eyes.currentMood == EYE_HAPPY ? 0.006f : 0.0022f)) *
               (eyes.currentMood == EYE_HAPPY ? 2.2f : 1.1f);

  // Subtle perspective width boost when eyes look toward left/right
  int baseW = 36;
  int baseH = 34;
  if (eyes.currentMood == EYE_SURPRISED) {
    baseW = 38;
    baseH = 36;
  } else if (eyes.currentMood == EYE_SLEEPY) {
    baseW = 36;
    baseH = 32;
  }

  int centerY = 32 + static_cast<int>(roundf(eyes.gazeY + bobY));
  int leftCX  = 37 + static_cast<int>(roundf(eyes.gazeX));
  int rightCX = 91 + static_cast<int>(roundf(eyes.gazeX));

  int leftW  = baseW + (eyes.gazeX < -4.0f ? 2 : 0);
  int rightW = baseW + (eyes.gazeX >  4.0f ? 2 : 0);
  int leftH  = static_cast<int>(roundf(baseH * eyes.openL));
  int rightH = static_cast<int>(roundf(baseH * eyes.openR));

  if (leftH < 3) leftH = 3;
  if (rightH < 3) rightH = 3;
  if (leftH > 50) leftH = 50;
  if (rightH > 50) rightH = 50;

  int leftX  = leftCX - leftW / 2;
  int leftY  = centerY - leftH / 2;
  int rightX = rightCX - rightW / 2;
  int rightY = centerY - rightH / 2;

  oled.clearBuffer();
  oled.setDrawColor(1);

  if (eyes.currentMood == EYE_HAPPY && !eyes.blinking) {
    // Joyful upward-curved eyes
    drawSafeRBox(leftX, leftY, leftW, leftH, 11);
    drawSafeRBox(rightX, rightY, rightW, rightH, 11);
    oled.setDrawColor(0);
    oled.drawDisc(leftCX, centerY + 18, 22, U8G2_DRAW_ALL);
    oled.drawDisc(rightCX, centerY + 18, 22, U8G2_DRAW_ALL);
    oled.setDrawColor(1);
  } else {
    drawSafeRBox(leftX, leftY, leftW, leftH, 9);
    drawSafeRBox(rightX, rightY, rightW, rightH, 9);

    // Droopy upper eyelids for sleepy mood
    if (eyes.currentMood == EYE_SLEEPY) {
      oled.setDrawColor(0);
      oled.drawBox(leftX - 1, leftY - 2, leftW + 2, (leftH / 3) + 2);
      oled.drawBox(rightX - 1, rightY - 2, rightW + 2, (rightH / 3) + 2);
      oled.setDrawColor(1);
    }

    // Playful smiling bar on the winking eye
    if (eyes.currentMood == EYE_WINK && eyes.openR < 0.35f) {
      oled.setDrawColor(0);
      oled.drawDisc(rightCX, centerY + 10, 12, U8G2_DRAW_ALL);
      oled.setDrawColor(1);
      drawSafeRBox(rightCX - 16, centerY - 3, 32, 6, 3);
    }
  }

  drawStatusShade();
  oled.sendBuffer();
}

// =============================================================================
//  BLE callbacks and setup
// =============================================================================

class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* pServer, NimBLEConnInfo& connInfo) override {
    deviceConnected = true;
    pendingStatusConnected = true;
    pendingStatusUpdate = true;

    // Faster disconnect detection (supervision timeout = 200 * 10ms = 2 s)
    pServer->updateConnParams(connInfo.getConnHandle(), 12, 24, 0, 200);

    Serial.printf("[BLE] Connected: %s (count=%d)\n",
                  connInfo.getAddress().toString().c_str(),
                  pServer->getConnectedCount());
  }

  void onDisconnect(NimBLEServer* pServer, NimBLEConnInfo& connInfo, int reason) override {
    deviceConnected = (pServer->getConnectedCount() > 0);
    if (!deviceConnected) {
      pendingStatusConnected = false;
      pendingStatusUpdate = true;
    }

    if (textMutex != nullptr && xSemaphoreTake(textMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      hasNewText = false;
      pendingClear = false;
      pendingEyes = false;
      xSemaphoreGive(textMutex);
    }

    Serial.printf("[BLE] Disconnected (reason=%d, count=%d)\n",
                  reason, pServer->getConnectedCount());
  }

  void onMTUChange(uint16_t MTU, NimBLEConnInfo& connInfo) override {
    Serial.printf("[BLE] MTU changed to: %u\n", MTU);
  }
};

class RxCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* pCharacteristic, NimBLEConnInfo& connInfo) override {
    NimBLEAttValue rxVal = pCharacteristic->getValue();
    const uint8_t* data = rxVal.data();
    const size_t len = rxVal.size();

    if (data == nullptr || len == 0 || textMutex == nullptr) {
      Serial.println("[RX] Empty write ignored");
      return;
    }

    const uint8_t opcode = data[0];
    Serial.printf("[RX] len=%u, op=0x%02X\n", static_cast<unsigned>(len), opcode);

    if (xSemaphoreTake(textMutex, pdMS_TO_TICKS(200)) != pdTRUE) {
      Serial.println("[RX] WARNING: textMutex timeout!");
      return;
    }

    const unsigned long now = millis();

    if (opcode == OP_START) {
      rxAssemblyBuffer.clear();
      receivingFramed = true;
      lastRxMillis = now;
      if (len > 1) {
        size_t payloadLen = len - 1;
        if (payloadLen <= MAX_TEXT_BYTES) {
          rxAssemblyBuffer.append(reinterpret_cast<const char*>(data + 1), payloadLen);
        } else {
          rxAssemblyBuffer.append(reinterpret_cast<const char*>(data + 1), MAX_TEXT_BYTES);
          queueAckLocked("ERR:TOO_LARGE");
        }
      }
      Serial.printf("[RX] START -> buf=%u\n", static_cast<unsigned>(rxAssemblyBuffer.size()));
    } else if (opcode == OP_CHUNK) {
      if (receivingFramed) {
        lastRxMillis = now;
        size_t payloadLen = len - 1;
        if (rxAssemblyBuffer.size() + payloadLen <= MAX_TEXT_BYTES) {
          rxAssemblyBuffer.append(reinterpret_cast<const char*>(data + 1), payloadLen);
        } else {
          size_t remain = (rxAssemblyBuffer.size() < MAX_TEXT_BYTES)
                            ? (MAX_TEXT_BYTES - rxAssemblyBuffer.size())
                            : 0;
          if (remain > 0) {
            rxAssemblyBuffer.append(reinterpret_cast<const char*>(data + 1), remain);
          }
          queueAckLocked("ERR:TOO_LARGE");
        }
        Serial.printf("[RX] CHUNK -> buf=%u\n", static_cast<unsigned>(rxAssemblyBuffer.size()));
      } else {
        Serial.println("[RX] CHUNK ignored (no START)");
      }
    } else if (opcode == OP_END) {
      if (receivingFramed) {
        pendingText.swap(rxAssemblyBuffer);
        rxAssemblyBuffer.clear();
        receivingFramed = false;
        pendingEyes = false;
        pendingClear = false;
        hasNewText = true;
        queueAckLocked("OK:" + std::to_string(pendingText.size()));
        Serial.printf("[RX] END -> total=%u bytes\n", static_cast<unsigned>(pendingText.size()));
      } else {
        Serial.println("[RX] END ignored (no START)");
      }
    } else if (opcode == OP_CLEAR) {
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      pendingClear = true;
      pendingEyes = false;
      hasNewText = false;
      queueAckLocked("OK:CLEAR");
      Serial.println("[RX] CLEAR");
    } else if (opcode == OP_EYES) {
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      hasNewText = false;
      pendingClear = false;
      uint8_t mode = (len > 1 && data[1] < EYE_MODE_COUNT) ? data[1] : EYE_AUTO;
      pendingEyeMode = mode;
      pendingEyes = true;
      queueAckLocked("OK:EYES:" + std::to_string(mode));
      Serial.printf("[RX] EYES -> mode=%u\n", static_cast<unsigned>(mode));
    } else {
      // Compatibility with plain text writes (e.g., from nRF Connect)
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      pendingEyes = false;
      pendingClear = false;
      pendingText.assign(reinterpret_cast<const char*>(data), len);
      hasNewText = true;
      queueAckLocked("OK:" + std::to_string(pendingText.size()));
      Serial.printf("[RX] PLAIN -> %u bytes\n", static_cast<unsigned>(pendingText.size()));
    }

    xSemaphoreGive(textMutex);
  }
};

void setupBLE() {
  NimBLEDevice::init("NUVIX");
  bool mtuOk = NimBLEDevice::setMTU(517);
  Serial.printf("[BLE] init OK, setMTU(517)=%s\n", mtuOk ? "true" : "false");

  gServer = NimBLEDevice::createServer();
  gServer->setCallbacks(new ServerCallbacks());
  gServer->advertiseOnDisconnect(true);

  NimBLEService* pService = gServer->createService(SERVICE_UUID);

  // Explicit maxLen = 512 bytes for high-throughput BLE frames
  NimBLECharacteristic* pRxChar = pService->createCharacteristic(
    CHAR_RX_UUID,
    NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR,
    RX_MAX_LEN
  );
  pRxChar->setCallbacks(new RxCallbacks());

  pTxChar = pService->createCharacteristic(
    CHAR_TX_UUID,
    NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY,
    64
  );
  pTxChar->setValue("OK");

  pService->start();

  NimBLEAdvertising* pAdvertising = NimBLEDevice::getAdvertising();
  pAdvertising->enableScanResponse(true);
  pAdvertising->addServiceUUID(SERVICE_UUID);
  pAdvertising->setName("NUVIX");
  pAdvertising->start();

  Serial.println("[BLE] Advertising as NUVIX");
}

// =============================================================================
//  Arduino setup() and loop()
// =============================================================================

void setup() {
  Serial.begin(115200);
  delay(200);
  randomSeed(esp_random());

  textMutex = xSemaphoreCreateMutex();
  rxAssemblyBuffer.reserve(4096);

  // Buttons with internal pull-up resistors
  pinMode(BUTTON_UP, INPUT_PULLUP);
  pinMode(BUTTON_DOWN, INPUT_PULLUP);

  // Battery ADC input on D0 (12-bit, 0..3.3V range)
  analogReadResolution(12);
  analogSetPinAttenuation(BATTERY_PIN, ADC_11db);
  updateBatteryReading();
  lastBatteryReadMs = millis();

  // I2C: SDA first, then SCL
  Wire.begin(OLED_SDA_PIN, OLED_SCL_PIN);

  oled.begin();
  oled.enableUTF8Print();

  setDisplayText(TEXT_WAITING);
  drawScreen();

  setupBLE();
  Serial.println("NUVIX started!");
}

void loop() {
  // Watchdog connection check every 300 ms
  if (millis() - lastConnCheckMs >= 300 && gServer != nullptr) {
    lastConnCheckMs = millis();
    bool nowConnected = (gServer->getConnectedCount() > 0);
    if (nowConnected != lastObservedConnected) {
      lastObservedConnected = nowConnected;
      deviceConnected = nowConnected;
      pendingStatusConnected = nowConnected;
      pendingStatusUpdate = true;

      if (!nowConnected) {
        if (textMutex != nullptr && xSemaphoreTake(textMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
          rxAssemblyBuffer.clear();
          receivingFramed = false;
          hasNewText = false;
          pendingClear = false;
          pendingEyes = false;
          xSemaphoreGive(textMutex);
        }
        NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
        if (adv != nullptr && !adv->isAdvertising()) {
          adv->start();
        }
        Serial.println("[BLE] Watchdog detected disconnect -> Waiting for connection");
      }
    }
  }

  // Priority status update: Connected / Waiting for connection
  if (pendingStatusUpdate) {
    bool isConn = pendingStatusConnected;
    pendingStatusUpdate = false;
    lastObservedConnected = isConn;

    stopRobotEyes();
    setDisplayText(isConn ? TEXT_CONNECTED : TEXT_WAITING);
    drawScreen();
    Serial.printf("[OLED] Status -> %s\n", isConn ? TEXT_CONNECTED : TEXT_WAITING);
  }

  std::string textToRender;
  bool shouldRender = false;
  bool shouldClear = false;
  bool shouldStartEyes = false;
  uint8_t requestedEyeMode = EYE_AUTO;
  std::string ackToSend;
  bool shouldSendAck = false;

  if (textMutex != nullptr && xSemaphoreTake(textMutex, pdMS_TO_TICKS(20)) == pdTRUE) {
    if (receivingFramed && (millis() - lastRxMillis > FRAME_TIMEOUT_MS)) {
      Serial.println("[RX] Frame timeout — buffer cleared");
      rxAssemblyBuffer.clear();
      receivingFramed = false;
    }

    if (pendingClear) {
      shouldClear = true;
      pendingClear = false;
    } else if (pendingEyes) {
      shouldStartEyes = true;
      requestedEyeMode = pendingEyeMode;
      pendingEyes = false;
    } else if (hasNewText) {
      textToRender.swap(pendingText);
      pendingText.clear();
      hasNewText = false;
      shouldRender = true;
    }

    if (hasPendingAck) {
      ackToSend.swap(pendingAck);
      pendingAck.clear();
      hasPendingAck = false;
      shouldSendAck = true;
    }

    xSemaphoreGive(textMutex);
  }

  if (shouldClear) {
    stopRobotEyes();
    Serial.println("[OLED] Cleared");
    clearDisplayScreen();
  } else if (shouldStartEyes) {
    startRobotEyes(requestedEyeMode);
  } else if (shouldRender) {
    stopRobotEyes();
    Serial.printf("[OLED] Rendering %u bytes\n", static_cast<unsigned>(textToRender.size()));
    setDisplayText(textToRender);
    drawScreen();
  }

  if (shouldSendAck) {
    sendBleAck(ackToSend);
  }

  // Periodically sample battery voltage on D0
  if (millis() - lastBatteryReadMs >= BATTERY_READ_INTERVAL_MS) {
    lastBatteryReadMs = millis();
    int prevPct = batteryPercent;
    updateBatteryReading();
    if (statusShadeOpen && !eyes.active && batteryPercent != prevPct) {
      drawScreen();
    }
  }

  // Non-blocking robot eyes animation tick
  if (eyes.active) {
    updateAndDrawRobotEyes();
  }

  // Physical button handling
  const unsigned long now = millis();

  // Left/UP button (D1)
  if (now - lastPress >= DEBOUNCE_MS && digitalRead(BUTTON_UP) == LOW) {
    if (eyes.active) {
      uint8_t nextMode = (eyes.selectedMode + 1) % EYE_MODE_COUNT;
      startRobotEyes(nextMode);
    } else if (scrollPosition > 0) {
      scrollPosition--;
      drawScreen();
    }
    lastPress = now;
  }

  // Right/DOWN button (D2): single press = scroll down / exit eyes, double press = toggle status shade
  bool downState = digitalRead(BUTTON_DOWN);
  if (downState == LOW && downButtonLastState == HIGH && (now - lastPress >= DEBOUNCE_MS)) {
    lastPress = now;
    if (downSingleClickPending && (now - downFirstClickMs <= DOUBLE_CLICK_MS)) {
      // Double press detected -> toggle top status shade
      downSingleClickPending = false;
      statusShadeOpen = !statusShadeOpen;
      updateBatteryReading();
      if (!eyes.active) {
        drawScreen();
      }
      Serial.printf("[UI] Status shade %s (bat=%d%% %.2fV)\n",
                    statusShadeOpen ? "OPEN" : "CLOSED",
                    batteryPercent,
                    batteryVoltage);
    } else {
      downSingleClickPending = true;
      downFirstClickMs = now;
    }
  }
  downButtonLastState = downState;

  // Fire pending single-press action once double-click window expires
  if (downSingleClickPending && (now - downFirstClickMs > DOUBLE_CLICK_MS)) {
    downSingleClickPending = false;
    if (eyes.active) {
      stopRobotEyes();
      drawScreen();
      Serial.println("[EYES] Exited via BUTTON_DOWN");
    } else {
      int maxScroll = static_cast<int>(textLines.size()) - VISIBLE_LINES;
      if (maxScroll < 0) maxScroll = 0;
      if (scrollPosition < maxScroll) {
        scrollPosition++;
        drawScreen();
      }
    }
  }
}
