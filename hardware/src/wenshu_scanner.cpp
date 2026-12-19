#include "wenshu_scanner.h"

#include <esp_camera.h>
#include <esp_heap_caps.h>
#include <esp_mac.h>
#include <esp_system.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <quirc.h>

#include "wenshu_quality.h"

WenshuScanner scanner;

void *WenshuScanner::allocateLarge(size_t bytes) {
  void *memory = heap_caps_malloc(bytes, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
  if (memory == nullptr) {
    memory = malloc(bytes);
  }
  return memory;
}

uint32_t WenshuScanner::hashPayload(const uint8_t *data, size_t len) {
  uint32_t hash = 2166136261u;
  for (size_t i = 0; i < len; ++i) {
    hash ^= data[i];
    hash *= 16777619u;
  }
  return hash;
}

void WenshuScanner::appendJsonEscaped(String &out, const char *data, size_t len) {
  out += '"';
  for (size_t i = 0; i < len; ++i) {
    const uint8_t value = static_cast<uint8_t>(data[i]);
    switch (value) {
      case '"':
        out += F("\\\"");
        break;
      case '\\':
        out += F("\\\\");
        break;
      case '\b':
        out += F("\\b");
        break;
      case '\f':
        out += F("\\f");
        break;
      case '\n':
        out += F("\\n");
        break;
      case '\r':
        out += F("\\r");
        break;
      case '\t':
        out += F("\\t");
        break;
      default:
        if (value < 0x20) {
          char escaped[7];
          snprintf(escaped, sizeof(escaped), "\\u%04x", value);
          out += escaped;
        } else {
          out += static_cast<char>(value);
        }
        break;
    }
  }
  out += '"';
}

bool WenshuScanner::begin() {
  if (ready_) {
    return true;
  }

  uint8_t mac[6] = {};
  if (esp_read_mac(mac, ESP_MAC_WIFI_STA) == ESP_OK) {
    snprintf(deviceId_, sizeof(deviceId_), "%02X:%02X:%02X:%02X:%02X:%02X",
             mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
  } else {
    snprintf(deviceId_, sizeof(deviceId_), "unknown");
  }
  snprintf(bootId_, sizeof(bootId_), "%08lX",
           static_cast<unsigned long>(esp_random() ^ static_cast<uint32_t>(millis())));

  mutex_ = xSemaphoreCreateMutex();
  if (mutex_ == nullptr) {
    Serial.println("Scanner: failed to create mutex");
    return false;
  }

  events_ = static_cast<WenshuScanEvent *>(
      allocateLarge(sizeof(WenshuScanEvent) * kEventCapacity));
  quirc_ = quirc_new();
  decodeData_ = static_cast<quirc_data *>(allocateLarge(sizeof(quirc_data)));

  if (events_ == nullptr || quirc_ == nullptr || decodeData_ == nullptr) {
    Serial.printf("Scanner: allocation failed (events=%s quirc=%s data=%s free_psram=%u)\n",
                  events_ != nullptr ? "ok" : "fail",
                  quirc_ != nullptr ? "ok" : "fail",
                  decodeData_ != nullptr ? "ok" : "fail",
                  static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM)));
    if (decodeData_ != nullptr) {
      free(decodeData_);
      decodeData_ = nullptr;
    }
    if (quirc_ != nullptr) {
      quirc_destroy(quirc_);
      quirc_ = nullptr;
    }
    free(events_);
    events_ = nullptr;
    vSemaphoreDelete(mutex_);
    mutex_ = nullptr;
    return false;
  }

  memset(events_, 0, sizeof(WenshuScanEvent) * kEventCapacity);
  memset(seen_, 0, sizeof(seen_));
  eventHead_ = 0;
  eventCount_ = 0;
  nextSeq_ = 1;
  latestSeq_ = 0;
  frameId_ = 0;
  frameCount_ = 0;
  decodedCount_ = 0;
  decodeWidth_ = 0;
  decodeHeight_ = 0;
  ready_ = true;

  Serial.printf("Scanner: ready id=%s boot=%s capacity=%u free_psram=%u\n",
                deviceId_, bootId_, static_cast<unsigned>(kEventCapacity),
                static_cast<unsigned>(heap_caps_get_free_size(MALLOC_CAP_SPIRAM)));
  return true;
}

void WenshuScanner::setEventListener(EventListener listener) {
  listener_ = listener;
}

bool WenshuScanner::shouldEmit(uint32_t hash) {
  int match = -1;
  for (size_t i = 0; i < sizeof(seen_) / sizeof(seen_[0]); ++i) {
    if (seen_[i].lastSeenFrame != 0 && seen_[i].hash == hash) {
      match = static_cast<int>(i);
      break;
    }
  }

  if (match >= 0) {
    const bool active =
        static_cast<uint32_t>(frameId_ - seen_[match].lastSeenFrame) <= kPresenceFrames;
    seen_[match].lastSeenFrame = frameId_;
    return !active;
  }

  int slot = -1;
  for (size_t i = 0; i < sizeof(seen_) / sizeof(seen_[0]); ++i) {
    if (seen_[i].lastSeenFrame == 0) {
      slot = static_cast<int>(i);
      break;
    }
    if (slot < 0 || seen_[i].lastSeenFrame < seen_[slot].lastSeenFrame) {
      slot = static_cast<int>(i);
    }
  }
  seen_[slot].hash = hash;
  seen_[slot].lastSeenFrame = frameId_;
  return true;
}

uint32_t WenshuScanner::oldestSequenceLocked() const {
  if (eventCount_ == 0) {
    return 0;
  }
  const size_t oldestIndex = (eventHead_ + kEventCapacity - eventCount_) % kEventCapacity;
  return events_[oldestIndex].seq;
}

void WenshuScanner::recordEvent(const uint8_t *payload, size_t len, uint32_t now) {
  WenshuScanEvent event = {};
  const uint32_t seq = nextSeq_;
  event.seq = seq;
  event.ms = now;
  event.len = static_cast<uint16_t>(len);
  memcpy(event.payload, payload, len);
  event.payload[len] = '\0';

  xSemaphoreTake(mutex_, portMAX_DELAY);
  nextSeq_++;
  latestSeq_ = seq;
  events_[eventHead_] = event;
  eventHead_ = (eventHead_ + 1) % kEventCapacity;
  if (eventCount_ < kEventCapacity) {
    eventCount_++;
  }
  xSemaphoreGive(mutex_);

  Serial.printf("Scanner: event seq=%lu len=%u\n", static_cast<unsigned long>(seq),
                static_cast<unsigned>(len));
  if (listener_ != nullptr) {
    listener_(event);
  }
}

void WenshuScanner::releaseFrame() {
  if (quirc_ != nullptr) {
    quirc_release_image(quirc_);
  }
  decodeWidth_ = 0;
  decodeHeight_ = 0;
}

void WenshuScanner::poll() {
  if (!ready_ || quirc_ == nullptr || decodeData_ == nullptr) {
    return;
  }

  const uint32_t now = millis();
  if (now - lastPollMs_ < 50) {
    return;
  }
  lastPollMs_ = now;

  const uint32_t cycleStart = micros();
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame == nullptr) {
    static uint32_t lastNullLogMs = 0;
    if (now - lastNullLogMs > 5000) {
      lastNullLogMs = now;
      Serial.println("Scanner: camera frame unavailable");
    }
    return;
  }
  lastCaptureUs_ = micros() - cycleStart;
  static bool firstFrameLogged = false;
  if (!firstFrameLogged) {
    firstFrameLogged = true;
    Serial.printf("Scanner: first frame %ux%u format=%d bytes=%u\n", frame->width,
                  frame->height, static_cast<int>(frame->format),
                  static_cast<unsigned>(frame->len));
  }

  const bool isGray = frame->format == PIXFORMAT_GRAYSCALE;
  const bool isRgb565 = frame->format == PIXFORMAT_RGB565;
  if (!isGray && !isRgb565) {
    static bool warned = false;
    if (!warned) {
      Serial.printf("Scanner: unsupported frame format %d\n", static_cast<int>(frame->format));
      warned = true;
    }
    esp_camera_fb_return(frame);
    return;
  }

  const size_t pixels = static_cast<size_t>(frame->width) * frame->height;
  const size_t requiredBytes = isRgb565 ? pixels * 2 : pixels;
  if (frame->len < requiredBytes) {
    static bool warned = false;
    if (!warned) {
      Serial.printf("Scanner: frame too small %u < %u\n",
                    static_cast<unsigned>(frame->len),
                    static_cast<unsigned>(requiredBytes));
      warned = true;
    }
    esp_camera_fb_return(frame);
    return;
  }

  if (quirc_set_image(quirc_, static_cast<int>(frame->width),
                      static_cast<int>(frame->height), frame->buf) != 0) {
    static uint32_t lastErrorMs = 0;
    if (now - lastErrorMs > 5000) {
      lastErrorMs = now;
      Serial.printf("Scanner: quirc_set_image failed for %ux%u\n", frame->width,
                    frame->height);
    }
    esp_camera_fb_return(frame);
    return;
  }

  const uint32_t convertStart = micros();
  if (isRgb565) {
    const uint8_t *source = frame->buf;
    uint8_t *dest = frame->buf;
    // 摄像头 RGB565 为高字节在前（大端）；直接按 uint16_t 读取会取错绿色通道。
    // 原位压缩成亮度灰度，避免再占 1.92MB PSRAM。
    for (size_t i = 0; i < pixels; ++i) {
      const uint16_t pixel = static_cast<uint16_t>(
          (static_cast<uint16_t>(source[i * 2]) << 8) | source[i * 2 + 1]);
      const uint8_t r5 = static_cast<uint8_t>((pixel >> 11) & 0x1F);
      const uint8_t g6 = static_cast<uint8_t>((pixel >> 5) & 0x3F);
      const uint8_t b5 = static_cast<uint8_t>(pixel & 0x1F);
      const uint8_t r = static_cast<uint8_t>((r5 << 3) | (r5 >> 2));
      const uint8_t g = static_cast<uint8_t>((g6 << 2) | (g6 >> 4));
      const uint8_t b = static_cast<uint8_t>((b5 << 3) | (b5 >> 2));
      dest[i] = static_cast<uint8_t>((r * 77 + g * 150 + b * 29 + 128) >> 8);
    }
  }
  (void)quirc_begin(quirc_, nullptr, nullptr);
  decodeWidth_ = static_cast<int>(frame->width);
  decodeHeight_ = static_cast<int>(frame->height);
  lastConvertUs_ = micros() - convertStart;

  const uint32_t decodeStart = micros();
  quirc_end(quirc_);
  frameId_++;
  frameCount_++;
  lastFrameMs_ = millis();

  const int count = quirc_count(quirc_);
  for (int index = 0; index < count; ++index) {
    struct quirc_code code;
    quirc_extract(quirc_, index, &code);
    struct quirc_data *data = decodeData_;
    if (quirc_decode(&code, data) != QUIRC_SUCCESS) {
      continue;
    }
    decodedCount_++;
    if (data->payload_len <= 0 || data->payload_len > static_cast<int>(kMaxPayload)) {
      continue;
    }
    const uint32_t hash = hashPayload(data->payload, static_cast<size_t>(data->payload_len));
    if (shouldEmit(hash)) {
      recordEvent(data->payload, static_cast<size_t>(data->payload_len), lastFrameMs_);
    }
  }
  lastDecodeUs_ = micros() - decodeStart;

  esp_camera_fb_return(frame);
  lastCycleUs_ = micros() - cycleStart;
}

String WenshuScanner::statusJson() {
  uint32_t latestSeq = 0;
  uint32_t oldestSeq = 0;
  size_t cached = 0;
  int width = 0;
  int height = 0;
  uint32_t frames = 0;
  uint32_t decoded = 0;
  uint32_t captureUs = 0;
  uint32_t convertUs = 0;
  uint32_t decodeUs = 0;
  uint32_t cycleUs = 0;

  if (mutex_ != nullptr) {
    xSemaphoreTake(mutex_, portMAX_DELAY);
    latestSeq = latestSeq_;
    oldestSeq = oldestSequenceLocked();
    cached = eventCount_;
    width = decodeWidth_;
    height = decodeHeight_;
    frames = frameCount_;
    decoded = decodedCount_;
    captureUs = lastCaptureUs_;
    convertUs = lastConvertUs_;
    decodeUs = lastDecodeUs_;
    cycleUs = lastCycleUs_;
    xSemaphoreGive(mutex_);
  }

  String json;
  json.reserve(500);
  json += F("{\"type\":\"status\",\"protocol\":\"wenshu-scanner/1\",\"deviceId\":\"");
  json += deviceId_;
  json += F("\",\"boot\":\"");
  json += bootId_;
  json += F("\",\"ready\":");
  json += ready_ ? F("true") : F("false");
  json += F(",\"latestSeq\":");
  json += String(static_cast<unsigned long>(latestSeq));
  json += F(",\"oldestSeq\":");
  json += String(static_cast<unsigned long>(oldestSeq));
  json += F(",\"cached\":");
  json += String(static_cast<unsigned long>(cached));
  json += F(",\"capacity\":");
  json += String(static_cast<unsigned long>(kEventCapacity));
  json += F(",\"scanMode\":\"");
  json += scannerScanLegacyModeName();
  json += F("\",\"viewMode\":\"");
  json += scannerViewLegacyModeName();
  json += F("\",\"scanRes\":\"");
  json += scannerScanResolution().id;
  json += F("\",\"viewRes\":\"");
  json += scannerViewResolution().id;
  json += '"';
  json += F(",\"width\":");
  json += String(width);
  json += F(",\"height\":");
  json += String(height);
  json += F(",\"frames\":");
  json += String(static_cast<unsigned long>(frames));
  json += F(",\"decoded\":");
  json += String(static_cast<unsigned long>(decoded));
  json += F(",\"captureUs\":");
  json += String(static_cast<unsigned long>(captureUs));
  json += F(",\"convertUs\":");
  json += String(static_cast<unsigned long>(convertUs));
  json += F(",\"decodeUs\":");
  json += String(static_cast<unsigned long>(decodeUs));
  json += F(",\"cycleUs\":");
  json += String(static_cast<unsigned long>(cycleUs));
  json += F(",\"freePsram\":");
  json += String(static_cast<unsigned long>(
      heap_caps_get_free_size(MALLOC_CAP_SPIRAM)));
  json += F(",\"freeHeap\":");
  json += String(static_cast<unsigned long>(ESP.getFreeHeap()));
  json += F("}");
  return json;
}

String WenshuScanner::eventsJson(const String &boot, uint32_t since, size_t limit,
                                 bool &more) {
  more = false;
  if (!ready_ || mutex_ == nullptr || events_ == nullptr) {
    return F("{\"type\":\"error\",\"message\":\"scanner not ready\"}");
  }
  if (limit == 0) {
    limit = kMaxEventsPerResponse;
  }
  if (limit > kMaxEventsPerResponse) {
    limit = kMaxEventsPerResponse;
  }

  xSemaphoreTake(mutex_, portMAX_DELAY);
  const uint32_t effectiveSince =
      (!boot.isEmpty() && boot != bootId_) ? 0 : since;
  String json;
  json.reserve(320 + limit * 160);
  json += F("{\"type\":\"events\",\"deviceId\":\"");
  json += deviceId_;
  json += F("\",\"boot\":\"");
  json += bootId_;
  json += F("\",\"latestSeq\":");
  json += String(static_cast<unsigned long>(latestSeq_));
  json += F(",\"oldestSeq\":");
  json += String(static_cast<unsigned long>(oldestSequenceLocked()));
  json += F(",\"cached\":");
  json += String(static_cast<unsigned long>(eventCount_));
  json += F(",\"events\":[");

  size_t emitted = 0;
  const size_t oldestIndex = (eventHead_ + kEventCapacity - eventCount_) % kEventCapacity;
  for (size_t offset = 0; offset < eventCount_; ++offset) {
    const WenshuScanEvent &event =
        events_[(oldestIndex + offset) % kEventCapacity];
    if (event.seq <= effectiveSince) {
      continue;
    }
    if (emitted >= limit) {
      more = true;
      break;
    }
    if (emitted > 0) {
      json += ',';
    }
    json += F("{\"seq\":");
    json += String(static_cast<unsigned long>(event.seq));
    json += F(",\"ms\":");
    json += String(static_cast<unsigned long>(event.ms));
    json += F(",\"payload\":");
    appendJsonEscaped(json, event.payload, event.len);
    json += '}';
    emitted++;
  }

  json += F("],\"more\":");
  json += more ? F("true") : F("false");
  json += F("}");
  xSemaphoreGive(mutex_);
  return json;
}

String WenshuScanner::eventNotificationJson(const WenshuScanEvent &event) const {
  String json;
  json.reserve(320);
  json += F("{\"type\":\"event\",\"deviceId\":\"");
  json += deviceId_;
  json += F("\",\"boot\":\"");
  json += bootId_;
  json += F("\",\"seq\":");
  json += String(static_cast<unsigned long>(event.seq));
  json += F(",\"ms\":");
  json += String(static_cast<unsigned long>(event.ms));
  json += F(",\"payload\":");
  appendJsonEscaped(json, event.payload, event.len);
  json += '}';
  return json;
}
