#include "wenshu_bluetooth.h"

#include <BLE.h>
#include <ctype.h>
#include <esp_heap_caps.h>
#include <stdio.h>
#include <string.h>

#include "wenshu_quality.h"
#include "wenshu_scanner.h"
#include "wenshu_video.h"

namespace {

constexpr size_t kMaxPeers = 8;
constexpr size_t kMaxLineLength = 160;
constexpr size_t kMaxLinesPerChunk = 8;

struct PeerInput {
  String address;
  String buffer;
};

BLEStream bleSerial;
SemaphoreHandle_t peersMutex = nullptr;
PeerInput peerInputs[kMaxPeers];
bool bleStarted = false;
volatile int8_t bleViewRequest = 0;
volatile bool bleViewStreaming = false;
volatile bool bleViewNextRequest = false;
String bleViewPeerAddress;

String makeBleName() {
  String compact;
  const String deviceId = scanner.deviceId();
  for (size_t i = 0; i < deviceId.length(); ++i) {
    const char value = deviceId[i];
    if (isxdigit(static_cast<unsigned char>(value))) {
      compact += static_cast<char>(toupper(static_cast<unsigned char>(value)));
    }
  }
  if (compact.length() > 4) {
    compact = compact.substring(compact.length() - 4);
  }
  String name = F("WenShu-Scanner");
  if (!compact.isEmpty()) {
    name += '-';
    name += compact;
  }
  return name;
}

PeerInput *findPeerLocked(const String &address, bool create) {
  for (size_t i = 0; i < kMaxPeers; ++i) {
    if (peerInputs[i].address == address) {
      return &peerInputs[i];
    }
  }
  if (!create) {
    return nullptr;
  }
  for (size_t i = 0; i < kMaxPeers; ++i) {
    if (peerInputs[i].address.isEmpty()) {
      peerInputs[i].address = address;
      peerInputs[i].buffer = "";
      return &peerInputs[i];
    }
  }
  return nullptr;
}

void removePeer(const String &address) {
  if (peersMutex == nullptr) {
    return;
  }
  xSemaphoreTake(peersMutex, portMAX_DELAY);
  PeerInput *peer = findPeerLocked(address, false);
  if (peer != nullptr) {
    peer->address = "";
    peer->buffer = "";
  }
  xSemaphoreGive(peersMutex);
}

void sendLine(const BLEConnInfo &peer, const String &line) {
  String out = line;
  out += '\n';
  bleSerial.writeTo(peer, reinterpret_cast<const uint8_t *>(out.c_str()), out.length());
}

void processCommand(const BLEConnInfo &peer, String line) {
  line.trim();
  if (line.isEmpty()) {
    return;
  }

  const int separator = line.indexOf(' ');
  String verb = separator < 0 ? line : line.substring(0, separator);
  verb.toUpperCase();
  const String arguments = separator < 0 ? String() : line.substring(separator + 1);

  if (bleViewStreaming) {
    // 帧通知正在占用 GATT 写路径；这里只接收流量控制和退出请求，避免多线程写通知造成字节交错。
    if (verb == "BLEVIEW") {
      String action = arguments;
      action.trim();
      action.toUpperCase();
      if (action == "STOP") {
        scannerBluetoothRequestBleView(false);
      } else if (action == "NEXT") {
        scannerBluetoothRequestBleViewNext();
      }
    }
    return;
  }

  if (verb == "EVENTS") {
    char boot[16] = {};
    unsigned long since = 0;
    unsigned int limit = WenshuScanner::kMaxEventsPerResponse;
    const int parsed = sscanf(arguments.c_str(), "%15s %lu %u", boot, &since, &limit);
    if (parsed < 2) {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"EVENTS <boot> <since>\"}"));
      return;
    }
    String bootValue = boot;
    if (bootValue == "-") {
      bootValue = "";
    }
    bool more = false;
    const String response =
        scanner.eventsJson(bootValue, static_cast<uint32_t>(since), limit, more);
    sendLine(peer, response);
    return;
  }

  if (verb == "MODE") {
    char targetText[12] = {};
    char modeText[12] = {};
    if (sscanf(arguments.c_str(), "%11s %11s", targetText, modeText) != 2) {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"MODE SCAN|VIEW FAST|MAX\"}"));
      return;
    }
    String target = targetText;
    target.toUpperCase();
    bool valid = false;
    bool changed = false;
    if (target == "SCAN") {
      changed = scannerSetScanLegacyMode(String(modeText), valid);
    } else if (target == "VIEW") {
      changed = scannerSetViewLegacyMode(String(modeText), valid);
    } else {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"MODE SCAN|VIEW FAST|MAX\"}"));
      return;
    }
    if (!valid) {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"quality must be FAST or MAX\"}"));
      return;
    }

    String response = F("{\"type\":\"mode\",\"scan\":\"");
    response += scannerScanLegacyModeName();
    response += F("\",\"view\":\"");
    response += scannerViewLegacyModeName();
    response += F("\",\"scanRes\":\"");
    response += scannerScanResolution().id;
    response += F("\",\"viewRes\":\"");
    response += scannerViewResolution().id;
    response += F("\"}");
    sendLine(peer, response);
    if (target == "SCAN" && changed) {
      scannerRequestScanResolutionApply();
    }
    return;
  }

  if (verb == "RES") {
    char targetText[12] = {};
    char resolutionText[24] = {};
    if (sscanf(arguments.c_str(), "%11s %23s", targetText, resolutionText) != 2) {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"RES SCAN|VIEW <resolution>\"}"));
      return;
    }
    String target = targetText;
    target.toUpperCase();
    bool valid = false;
    bool changed = false;
    if (target == "SCAN") {
      changed = scannerSetScanResolution(String(resolutionText), valid);
    } else if (target == "VIEW") {
      changed = scannerSetViewResolution(String(resolutionText), valid);
    } else {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"RES SCAN|VIEW <resolution>\"}"));
      return;
    }
    if (!valid) {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"unknown resolution\"}"));
      return;
    }

    String response = F("{\"type\":\"res\",\"scan\":\"");
    response += scannerScanResolution().id;
    response += F("\",\"view\":\"");
    response += scannerViewResolution().id;
    response += F("\"}");
    sendLine(peer, response);
    if (target == "SCAN" && changed) {
      scannerRequestScanResolutionApply();
    }
    return;
  }

  if (verb == "BLEVIEW") {
    String action = arguments;
    action.trim();
    action.toUpperCase();
    if (action == "START") {
      // 启动应答由主循环切完摄像头后再发；这里先关闭其他命令应答，保证帧发送期间只有主循环写通知。
      bleViewPeerAddress = peer.getAddress().toString();
      scannerBluetoothSetBleViewStreaming(true);
      scannerBluetoothRequestBleView(true);
      scannerBluetoothRequestBleViewNext();
    } else if (action == "STOP") {
      scannerBluetoothRequestBleView(false);
    } else if (action == "NEXT") {
      scannerBluetoothRequestBleViewNext();
    } else {
      sendLine(peer, F("{\"type\":\"error\",\"message\":\"BLEVIEW START|STOP\"}"));
    }
    return;
  }

  if (verb == "PREVIEW") {
    String response = F("{\"type\":\"preview\",\"ssid\":\"");
    response += scannerVideoApSsid();
    response += F("\",\"password\":\"");
    response += scannerVideoApPassword();
    response += F("\",\"url\":\"http://192.168.4.1/\",\"viewMode\":\"");
    response += scannerViewLegacyModeName();
    response += F("\",\"viewRes\":\"");
    response += scannerViewResolution().id;
    response += F("\"}");
    sendLine(peer, response);
    scannerVideoRequestPreview();
    return;
  }

  if (verb == "STATUS" || verb == "HELLO") {
    sendLine(peer, scanner.statusJson());
    return;
  }

  if (verb == "PING") {
    sendLine(peer, F("{\"type\":\"pong\"}"));
    return;
  }

  sendLine(peer, F("{\"type\":\"error\",\"message\":\"unknown command\"}"));
}

void onScanEvent(const WenshuScanEvent &event) {
  Serial.printf("Scanner event: seq=%lu len=%u payload=%.*s\n",
                static_cast<unsigned long>(event.seq), event.len, event.len,
                event.payload);
  if (!bleStarted || bleSerial.peerCount() == 0) {
    return;
  }
  String line = scanner.eventNotificationJson(event);
  line += '\n';
  bleSerial.print(line);
}

void onPeerConnect(const BLEConnInfo &connInfo) {
  const String peer = connInfo.getAddress().toString();
  if (peersMutex != nullptr) {
    xSemaphoreTake(peersMutex, portMAX_DELAY);
    findPeerLocked(peer, true);
    xSemaphoreGive(peersMutex);
  }
  Serial.printf("BLE: peer connected %s peers=%u\n", peer.c_str(),
                static_cast<unsigned>(bleSerial.peerCount()));
}

void onPeerDisconnect(const BLEConnInfo &connInfo, uint8_t reason) {
  const String peer = connInfo.getAddress().toString();
  removePeer(peer);
  Serial.printf("BLE: peer disconnected %s reason=0x%02X peers=%u\n", peer.c_str(),
                reason, static_cast<unsigned>(bleSerial.peerCount()));
}

void onPeerData(const BLEConnInfo &connInfo, const uint8_t *data, size_t len) {
  if (peersMutex == nullptr || data == nullptr || len == 0) {
    return;
  }

  String completed[kMaxLinesPerChunk];
  size_t completedCount = 0;
  const String peerAddress = connInfo.getAddress().toString();

  xSemaphoreTake(peersMutex, portMAX_DELAY);
  PeerInput *peer = findPeerLocked(peerAddress, true);
  if (peer != nullptr) {
    for (size_t i = 0; i < len; ++i) {
      const char value = static_cast<char>(data[i]);
      if (value == '\r') {
        continue;
      }
      if (value == '\n') {
        if (!peer->buffer.isEmpty() && completedCount < kMaxLinesPerChunk) {
          completed[completedCount++] = peer->buffer;
        }
        peer->buffer = "";
        continue;
      }
      if (peer->buffer.length() < kMaxLineLength) {
        peer->buffer += value;
      } else {
        peer->buffer = "";
      }
    }
  }
  xSemaphoreGive(peersMutex);

  for (size_t i = 0; i < completedCount; ++i) {
    processCommand(connInfo, completed[i]);
  }
}

}  // namespace

bool scannerBluetoothBegin() {
  if (bleStarted) {
    return true;
  }
  if (peersMutex == nullptr) {
    peersMutex = xSemaphoreCreateMutex();
    if (peersMutex == nullptr) {
      Serial.println("BLE: failed to create peer mutex");
      return false;
    }
  }

  const String name = makeBleName();
  bleSerial.onConnect(onPeerConnect);
  bleSerial.onDisconnect(onPeerDisconnect);
  bleSerial.onPeerData(onPeerData);

  Serial.printf("BLE: starting free_heap=%u\n", static_cast<unsigned>(ESP.getFreeHeap()));
  BTStatus status = bleSerial.begin(name);
  if (!status) {
    Serial.printf("BLE: begin failed (%s)\n", status.toString());
    return false;
  }
  bleStarted = true;
  bleViewStreaming = false;
  bleViewRequest = 0;
  bleViewNextRequest = false;
  bleViewPeerAddress = "";
  scanner.setEventListener(onScanEvent);
  Serial.printf("BLE: ready name=%s free_heap=%u\n", name.c_str(),
                static_cast<unsigned>(ESP.getFreeHeap()));
  return true;
}

void scannerBluetoothRequestBleView(bool active) {
  bleViewRequest = active ? 1 : -1;
}

bool scannerBluetoothTakeBleViewRequest(bool &active) {
  if (bleViewRequest == 0) {
    return false;
  }
  active = bleViewRequest > 0;
  bleViewRequest = 0;
  return true;
}

void scannerBluetoothRequestBleViewNext() {
  bleViewNextRequest = true;
}

bool scannerBluetoothTakeBleViewNextRequest() {
  if (!bleViewNextRequest) {
    return false;
  }
  bleViewNextRequest = false;
  return true;
}

bool scannerBluetoothBleViewStopRequested() {
  return bleViewRequest < 0;
}

void scannerBluetoothSetBleViewStreaming(bool streaming) {
  bleViewStreaming = streaming;
  if (!streaming) {
    bleViewPeerAddress = "";
    bleViewNextRequest = false;
  }
}

bool scannerBluetoothBleViewPeerConnected() {
  if (!bleStarted || bleViewPeerAddress.isEmpty()) {
    return false;
  }
  for (const BLEConnInfo &peer : bleSerial.peers()) {
    if (peer.getAddress().toString() == bleViewPeerAddress) {
      return true;
    }
  }
  return false;
}

bool scannerBluetoothSendBleViewJson(const String &line) {
  if (!bleStarted || !bleViewStreaming || bleViewPeerAddress.isEmpty()) {
    return false;
  }
  String out = line;
  out += '\n';
  size_t sent = 0;
  uint32_t stalled = 0;
  while (sent < out.length()) {
    bool found = false;
    size_t written = 0;
    for (const BLEConnInfo &peer : bleSerial.peers()) {
      if (peer.getAddress().toString() != bleViewPeerAddress) {
        continue;
      }
      found = true;
      written = bleSerial.writeTo(peer,
                                  reinterpret_cast<const uint8_t *>(out.c_str() + sent),
                                  out.length() - sent);
      break;
    }
    if (!found) {
      return false;
    }
    if (written == 0) {
      if (++stalled > 100) {
        return false;
      }
      vTaskDelay(pdMS_TO_TICKS(5));
      continue;
    }
    stalled = 0;
    sent += written;
  }
  return true;
}

size_t scannerBluetoothPeerCount() {
  return bleStarted ? bleSerial.peerCount() : 0;
}

bool scannerBluetoothStop() {
  if (!bleStarted) {
    return true;
  }
  bleStarted = false;
  bleViewStreaming = false;
  bleViewRequest = 0;
  bleViewNextRequest = false;
  bleViewPeerAddress = "";
  bleSerial.end();
  BLE.end(false);
  if (peersMutex != nullptr) {
    xSemaphoreTake(peersMutex, portMAX_DELAY);
    for (size_t i = 0; i < kMaxPeers; ++i) {
      peerInputs[i].address = "";
      peerInputs[i].buffer = "";
    }
    xSemaphoreGive(peersMutex);
  }
  Serial.printf("BLE: stopped free_heap=%u free_psram=%u\n",
                static_cast<unsigned>(ESP.getFreeHeap()),
                static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM)));
  return true;
}
