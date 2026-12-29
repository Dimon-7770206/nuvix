#include <Arduino.h>
#include <Wire.h>
#include <U8g2lib.h>
#include <NimBLEDevice.h>
#include <vector>
#include <string>
#include <cstdint>

// =============================================================================
//  NUVIX — XIAO ESP32-C3 + OLED 128x64 (U8g2) + NimBLE-Arduino 2.x
//  Підтримує довгі UTF-8 тексти (кирилиця) через фреймований протокол NUS
// =============================================================================

// OLED 128x64: SDA = D5, SCL = D4
U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(
  U8G2_R0,
  U8X8_PIN_NONE
);

// Кнопки прокручування
#define BUTTON_UP D1
#define BUTTON_DOWN D2

// Nordic UART Service (NUS)
#define SERVICE_UUID "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
#define CHAR_RX_UUID "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
#define CHAR_TX_UUID "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

// Опкоди фреймованого протоколу NUVIX (від Android-додатка)
static constexpr uint8_t OP_START = 0x01; // Початок нового повідомлення (+ перша порція UTF-8)
static constexpr uint8_t OP_CHUNK = 0x02; // Продовження повідомлення (+ наступна порція UTF-8)
static constexpr uint8_t OP_END   = 0x03; // Кінець повідомлення — відобразити на OLED
static constexpr uint8_t OP_CLEAR = 0x04; // Очистити екран

// Безпечні ліміти
static constexpr int VISIBLE_LINES = 5;
static constexpr int SCREEN_WIDTH = 128;
static constexpr size_t MAX_TEXT_BYTES = 32768; // ~16 000 українських літер
static constexpr unsigned long DEBOUNCE_MS = 160;
static constexpr unsigned long FRAME_TIMEOUT_MS = 8000;

// Початковий текст
const char* TEXT_WAITING = "Waiting for connection";
const char* TEXT_CONNECTED = "Connected";

std::vector<std::string> textLines;
int scrollPosition = 0;
unsigned long lastPress = 0;

// BLE стан
NimBLECharacteristic* pTxChar = nullptr;
volatile bool deviceConnected = false;

// Буфери та синхронізація між BLE-потоком і loop()
SemaphoreHandle_t textMutex = nullptr;
std::string rxAssemblyBuffer;
bool receivingFramed = false;
unsigned long lastRxMillis = 0;

std::string pendingText;
volatile bool hasNewText = false;
volatile bool pendingClear = false;
std::string pendingAck;
volatile bool hasPendingAck = false;

// Допоміжна функція для безпечного запису ACK у чергу (викликати під textMutex)
void queueAckLocked(const std::string& msg) {
  pendingAck = msg;
  hasPendingAck = true;
}

// Надсилає ACK на телефон через TX Notify (викликати з loop() без м'ютекса)
void sendBleAck(const std::string& msg) {
  if (deviceConnected && pTxChar != nullptr && !msg.empty()) {
    pTxChar->setValue(reinterpret_cast<const uint8_t*>(msg.data()), msg.size());
    pTxChar->notify();
  }
}

// Повертає довжину одного UTF-8 символу в байтах
size_t utf8CharLen(unsigned char c) {
  if ((c & 0x80) == 0)    return 1;
  if ((c & 0xE0) == 0xC0) return 2;
  if ((c & 0xF0) == 0xE0) return 3;
  if ((c & 0xF8) == 0xF0) return 4;
  return 1; // захист від некоректного байта
}

// Очищає обрізані/биті UTF-8 послідовності на кінці (на випадок збою передачі)
void sanitizeUtf8Trailing(std::string& s) {
  if (s.empty()) return;
  size_t len = s.size();
  // Шукаємо старт останнього UTF-8 символу (не більше 3 байтів назад)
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

// Розбиває UTF-8 текст на рядки під ширину OLED (128 px)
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
          // Слово довше за екран — ріжемо по цілих UTF-8 символах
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

  oled.sendBuffer();
}

void clearDisplayScreen() {
  textLines.clear();
  textLines.push_back(" ");
  scrollPosition = 0;
  oled.clearBuffer();
  oled.sendBuffer();
}

class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* pServer, NimBLEConnInfo& connInfo) override {
    deviceConnected = true;
    if (textMutex != nullptr && xSemaphoreTake(textMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
      pendingText = TEXT_CONNECTED;
      hasNewText = true;
      xSemaphoreGive(textMutex);
    }
    Serial.printf("BLE: підключився %s\n", connInfo.getAddress().toString().c_str());
  }

  void onDisconnect(NimBLEServer* pServer, NimBLEConnInfo& connInfo, int reason) override {
    deviceConnected = false;
    if (textMutex != nullptr && xSemaphoreTake(textMutex, pdMS_TO_TICKS(50)) == pdTRUE) {
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      pendingText = TEXT_WAITING;
      hasNewText = true;
      xSemaphoreGive(textMutex);
    }
    Serial.printf("BLE: відключено (reason=%d), перезапуск реклами\n", reason);
    NimBLEDevice::getAdvertising()->start();
  }

  void onMTUChange(uint16_t MTU, NimBLEConnInfo& connInfo) override {
    Serial.printf("BLE: новий MTU = %u\n", MTU);
  }
};

class RxCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* pCharacteristic, NimBLEConnInfo& connInfo) override {
    std::string rxValue = pCharacteristic->getValue();
    if (rxValue.empty() || textMutex == nullptr) return;

    if (xSemaphoreTake(textMutex, pdMS_TO_TICKS(100)) != pdTRUE) {
      return;
    }

    const uint8_t opcode = static_cast<uint8_t>(rxValue[0]);
    const unsigned long now = millis();

    if (opcode == OP_START) {
      rxAssemblyBuffer.clear();
      receivingFramed = true;
      lastRxMillis = now;
      if (rxValue.size() > 1) {
        size_t payloadLen = rxValue.size() - 1;
        if (payloadLen <= MAX_TEXT_BYTES) {
          rxAssemblyBuffer.append(rxValue.data() + 1, payloadLen);
        } else {
          rxAssemblyBuffer.append(rxValue.data() + 1, MAX_TEXT_BYTES);
          queueAckLocked("ERR:TOO_LARGE");
        }
      }
    } else if (opcode == OP_CHUNK) {
      if (receivingFramed) {
        lastRxMillis = now;
        size_t payloadLen = rxValue.size() - 1;
        if (rxAssemblyBuffer.size() + payloadLen <= MAX_TEXT_BYTES) {
          rxAssemblyBuffer.append(rxValue.data() + 1, payloadLen);
        } else {
          size_t remain = (rxAssemblyBuffer.size() < MAX_TEXT_BYTES)
                            ? (MAX_TEXT_BYTES - rxAssemblyBuffer.size())
                            : 0;
          if (remain > 0) {
            rxAssemblyBuffer.append(rxValue.data() + 1, remain);
          }
          queueAckLocked("ERR:TOO_LARGE");
        }
      }
    } else if (opcode == OP_END) {
      if (receivingFramed) {
        pendingText.swap(rxAssemblyBuffer);
        rxAssemblyBuffer.clear();
        receivingFramed = false;
        hasNewText = true;
        queueAckLocked("OK:" + std::to_string(pendingText.size()));
      }
    } else if (opcode == OP_CLEAR) {
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      pendingClear = true;
      hasNewText = false;
      queueAckLocked("OK:CLEAR");
    } else {
      // Сумісність зі звичайним текстовим записом (наприклад, із nRF Connect)
      rxAssemblyBuffer.clear();
      receivingFramed = false;
      pendingText = rxValue;
      hasNewText = true;
      queueAckLocked("OK:" + std::to_string(pendingText.size()));
    }

    xSemaphoreGive(textMutex);
  }
};

void setupBLE() {
  NimBLEDevice::init("NUVIX");
  NimBLEDevice::setMTU(517);

  NimBLEServer* pServer = NimBLEDevice::createServer();
  pServer->setCallbacks(new ServerCallbacks());

  NimBLEService* pService = pServer->createService(SERVICE_UUID);

  NimBLECharacteristic* pRxChar = pService->createCharacteristic(
    CHAR_RX_UUID,
    NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR
  );
  pRxChar->setCallbacks(new RxCallbacks());
  pRxChar->setValue("NUVIX ready");

  pTxChar = pService->createCharacteristic(
    CHAR_TX_UUID,
    NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY
  );
  pTxChar->setValue("OK");

  pService->start();

  NimBLEAdvertising* pAdvertising = NimBLEDevice::getAdvertising();
  pAdvertising->enableScanResponse(true);
  pAdvertising->addServiceUUID(SERVICE_UUID);
  pAdvertising->setName("NUVIX");
  pAdvertising->start();

  Serial.println("BLE запущено як NUVIX (NUS + framing)");
}

void setup() {
  Serial.begin(115200);

  textMutex = xSemaphoreCreateMutex();
  rxAssemblyBuffer.reserve(2048);

  // Кнопки з підтягуванням до HIGH
  pinMode(BUTTON_UP, INPUT_PULLUP);
  pinMode(BUTTON_DOWN, INPUT_PULLUP);

  // I2C: спочатку SDA, потім SCL
  Wire.begin(D5, D4);

  oled.begin();
  oled.enableUTF8Print();

  setDisplayText(TEXT_WAITING);
  drawScreen();

  setupBLE();
  Serial.println("NUVIX started!");
}

void loop() {
  std::string textToRender;
  bool shouldRender = false;
  bool shouldClear = false;
  std::string ackToSend;
  bool shouldSendAck = false;

  if (textMutex != nullptr && xSemaphoreTake(textMutex, pdMS_TO_TICKS(20)) == pdTRUE) {
    // Захист від "завислого" незавершеного фрейму
    if (receivingFramed && (millis() - lastRxMillis > FRAME_TIMEOUT_MS)) {
      rxAssemblyBuffer.clear();
      receivingFramed = false;
    }

    if (pendingClear) {
      shouldClear = true;
      pendingClear = false;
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
    Serial.println("Екран очищено через BLE");
    clearDisplayScreen();
  } else if (shouldRender) {
    Serial.printf("Отримано текст (%u байт)\n", static_cast<unsigned>(textToRender.size()));
    setDisplayText(textToRender);
    drawScreen();
  }

  if (shouldSendAck) {
    sendBleAck(ackToSend);
  }

  // Обробка кнопок прокручування
  if (millis() - lastPress >= DEBOUNCE_MS) {
    int maxScroll = static_cast<int>(textLines.size()) - VISIBLE_LINES;
    if (maxScroll < 0) maxScroll = 0;

    // Ліва кнопка — вгору
    if (digitalRead(BUTTON_UP) == LOW) {
      if (scrollPosition > 0) {
        scrollPosition--;
        drawScreen();
      }
      lastPress = millis();
    }
    // Права кнопка — вниз
    else if (digitalRead(BUTTON_DOWN) == LOW) {
      if (scrollPosition < maxScroll) {
        scrollPosition++;
        drawScreen();
      }
      lastPress = millis();
    }
  }
}
