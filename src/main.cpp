#include <Arduino.h>
#include <esp_system.h>
#include <string.h>
#include "board_config.h"
#include "esp32-hal-ledc.h"
#include "esp_camera.h"
#include "img_converters.h"
#include "wenshu_bluetooth.h"
#include "wenshu_quality.h"
#include "wenshu_scanner.h"
#include "wenshu_video.h"

void setupLedFlash();

namespace {

const char *resetReasonName(esp_reset_reason_t reason) {
  switch (reason) {
    case ESP_RST_POWERON:
      return "poweron";
    case ESP_RST_EXT:
      return "external";
    case ESP_RST_SW:
      return "software";
    case ESP_RST_PANIC:
      return "panic";
    case ESP_RST_INT_WDT:
      return "int_wdt";
    case ESP_RST_TASK_WDT:
      return "task_wdt";
    case ESP_RST_WDT:
      return "wdt";
    case ESP_RST_DEEPSLEEP:
      return "deepsleep";
    case ESP_RST_BROWNOUT:
      return "brownout";
    case ESP_RST_SDIO:
      return "sdio";
    default:
      return "other";
  }
}

bool flashOn = false;
bool cameraReady = false;
const ScannerResolution *cameraResolution = nullptr;
bool cameraModeIsView = false;
bool bleViewActive = false;
bool bleViewDebugNoPeer = false;
uint32_t bleViewStartedAt = 0;
uint32_t bleViewLastFrameAt = 0;
uint32_t bleViewFrameSeq = 0;
constexpr uint32_t kBleViewMaxDurationMs = 10UL * 60UL * 1000UL;

/**
 * @brief 按 AI-Thinker 引脚初始化摄像头。
 * @param resolution 目标分辨率及对应 XCLK、帧缓冲数量。
 * @param view 是否用于取景，仅用于日志和状态区分。
 * @return 摄像头是否初始化成功。
 */
bool initCamera(const ScannerResolution &resolution, bool view) {
  camera_config_t config = {};
  config.ledc_channel = LEDC_CHANNEL_0;
  config.ledc_timer = LEDC_TIMER_0;
  config.pin_d0 = Y2_GPIO_NUM;
  config.pin_d1 = Y3_GPIO_NUM;
  config.pin_d2 = Y4_GPIO_NUM;
  config.pin_d3 = Y5_GPIO_NUM;
  config.pin_d4 = Y6_GPIO_NUM;
  config.pin_d5 = Y7_GPIO_NUM;
  config.pin_d6 = Y8_GPIO_NUM;
  config.pin_d7 = Y9_GPIO_NUM;
  config.pin_xclk = XCLK_GPIO_NUM;
  config.pin_pclk = PCLK_GPIO_NUM;
  config.pin_vsync = VSYNC_GPIO_NUM;
  config.pin_href = HREF_GPIO_NUM;
  config.pin_sccb_sda = SIOD_GPIO_NUM;
  config.pin_sccb_scl = SIOC_GPIO_NUM;
  config.pin_pwdn = PWDN_GPIO_NUM;
  config.pin_reset = RESET_GPIO_NUM;
  config.pixel_format = PIXFORMAT_RGB565;
  config.jpeg_quality = 12;
  config.jpeg_buffer_size = 0;

  const bool hasPsram = psramFound();
  ScannerResolution actual = resolution;
  if (!hasPsram) {
    // 没有 PSRAM 时只能用 DRAM 的低分辨率；当前板子带有 4MB PSRAM。
    actual = {"QQVGA", 160, 120, FRAMESIZE_QQVGA, 20000000, 1};
  }
  config.xclk_freq_hz = actual.xclk;
  config.frame_size = actual.frameSize;
  config.fb_count = hasPsram ? actual.fbCount : 1;
  config.fb_location = hasPsram ? CAMERA_FB_IN_PSRAM : CAMERA_FB_IN_DRAM;
  config.grab_mode = hasPsram ? CAMERA_GRAB_LATEST : CAMERA_GRAB_WHEN_EMPTY;

  Serial.printf("PSRAM: %s, camera resolution: %s %ux%u xclk=%luMHz fb=%u (%s), free heap: %lu\n",
                hasPsram ? "yes" : "no", actual.id, actual.width, actual.height,
                static_cast<unsigned long>(actual.xclk / 1000000UL),
                static_cast<unsigned>(config.fb_count), view ? "view" : "scan",
                static_cast<unsigned long>(ESP.getFreeHeap()));
  esp_err_t err = esp_camera_init(&config);
  if (err != ESP_OK) {
    Serial.printf("Camera init failed: 0x%x (%s)\n", err, esp_err_to_name(err));
    return false;
  }

  sensor_t* sensor = esp_camera_sensor_get();
  if (sensor == nullptr) {
    Serial.println("Camera sensor handle unavailable");
    esp_camera_deinit();
    return false;
  }

  camera_sensor_info_t* info = esp_camera_sensor_get_info(&sensor->id);
  Serial.printf(
      "Camera sensor: %s, PID: 0x%x, hardware JPEG: %s, framesize: %ux%u\n",
      info != nullptr ? info->name : "unknown",
      sensor->id.PID,
      info != nullptr && info->support_jpeg ? "yes" : "no",
      actual.width,
      actual.height
  );
  return true;
}

/**
 * @brief 切换摄像头分辨率；相同分辨率和用途不重建。
 * @param resolution 目标分辨率。
 * @param view 是否用于取景。
 * @return 摄像头是否已处于可用状态。
 */
bool ensureCamera(const ScannerResolution &resolution, bool view) {
  if (cameraReady && cameraResolution == &resolution && cameraModeIsView == view) {
    return true;
  }
  if (cameraReady) {
    esp_err_t err = esp_camera_deinit();
    if (err != ESP_OK) {
      Serial.printf("Camera deinit failed: 0x%x (%s)\n", err, esp_err_to_name(err));
    }
    cameraReady = false;
  }
  if (!initCamera(resolution, view)) {
    return false;
  }
  cameraReady = true;
  cameraResolution = &resolution;
  cameraModeIsView = view;
  return true;
}

/**
 * @brief 切换到扫码分辨率；目标初始化失败时退回 VGA，避免整机不可用。
 */
bool ensureScanCamera() {
  const ScannerResolution &wanted = scannerScanResolution();
  if (ensureCamera(wanted, false)) {
    return true;
  }
  if (strcmp(wanted.id, "VGA") != 0) {
    Serial.printf("Camera: scan %s init failed, falling back to VGA\n", wanted.id);
    bool valid = false;
    scannerSetScanResolution("VGA", valid);
    return ensureCamera(scannerScanResolution(), false);
  }
  return false;
}

/**
 * @brief 切换到取景分辨率；目标初始化失败时退回 QQVGA。
 */
bool ensureViewCamera() {
  const ScannerResolution &wanted = scannerViewResolution();
  if (ensureCamera(wanted, true)) {
    return true;
  }
  if (strcmp(wanted.id, "QQVGA") != 0) {
    Serial.printf("Camera: view %s init failed, falling back to QQVGA\n", wanted.id);
    bool valid = false;
    scannerSetViewResolution("QQVGA", valid);
    return ensureCamera(scannerViewResolution(), true);
  }
  return false;
}

/**
 * @brief 把 JPEG 字节编码成 Base64，供蓝牙画面 JSON 行使用。
 * @param data JPEG 数据。
 * @param length 数据长度。
 * @return Base64 文本。
 */
String encodeBase64(const uint8_t *data, size_t length) {
  static const char kTable[] =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  String out;
  out.reserve(((length + 2) / 3) * 4);
  size_t index = 0;
  while (index + 3 <= length) {
    const uint32_t value = (static_cast<uint32_t>(data[index]) << 16) |
                           (static_cast<uint32_t>(data[index + 1]) << 8) |
                           static_cast<uint32_t>(data[index + 2]);
    out += kTable[(value >> 18) & 0x3F];
    out += kTable[(value >> 12) & 0x3F];
    out += kTable[(value >> 6) & 0x3F];
    out += kTable[value & 0x3F];
    index += 3;
  }
  const size_t remaining = length - index;
  if (remaining == 1) {
    const uint32_t value = static_cast<uint32_t>(data[index]) << 16;
    out += kTable[(value >> 18) & 0x3F];
    out += kTable[(value >> 12) & 0x3F];
    out += "==";
  } else if (remaining == 2) {
    const uint32_t value = (static_cast<uint32_t>(data[index]) << 16) |
                           (static_cast<uint32_t>(data[index + 1]) << 8);
    out += kTable[(value >> 18) & 0x3F];
    out += kTable[(value >> 12) & 0x3F];
    out += kTable[(value >> 6) & 0x3F];
    out += '=';
  }
  return out;
}

/**
 * @brief 计算标准 CRC32，供手机端校验蓝牙画面分块。
 * @param data 数据。
 * @param length 数据长度。
 * @return CRC32 值。
 */
uint32_t crc32Bytes(const uint8_t *data, size_t length) {
  uint32_t crc = 0xFFFFFFFFUL;
  for (size_t i = 0; i < length; ++i) {
    crc ^= data[i];
    for (int bit = 0; bit < 8; ++bit) {
      crc = (crc >> 1) ^ (0xEDB88320UL & (0UL - (crc & 1UL)));
    }
  }
  return crc ^ 0xFFFFFFFFUL;
}

/**
 * @brief 进入低帧率蓝牙画面；使用当前取景分辨率，切换摄像头期间保持 BLE 连接。
 * @return 摄像头是否切换成功。
 */
bool startBleView() {
  const ScannerResolution &viewResolution = scannerViewResolution();
  // 先停止响应普通命令，保证后续帧通知不会和命令应答同时写 GATT。
  scannerBluetoothSetBleViewStreaming(true);
  if (viewResolution.frameSize == FRAMESIZE_UXGA) {
    scannerBluetoothSendBleViewJson(F("{\"type\":\"bleview\",\"active\":false}"));
    scannerBluetoothSetBleViewStreaming(false);
    Serial.println("BLEVIEW: UXGA needs WiFi preview");
    return false;
  }
  scanner.releaseFrame();
  if (!ensureCamera(viewResolution, true)) {
    scannerBluetoothSendBleViewJson(
        F("{\"type\":\"bleview\",\"active\":false,\"message\":\"camera unavailable\"}"));
    scannerBluetoothSetBleViewStreaming(false);
    ensureScanCamera();
    return false;
  }
  String response = F("{\"type\":\"bleview\",\"active\":true,\"w\":");
  response += String(static_cast<unsigned>(viewResolution.width));
  response += F(",\"h\":");
  response += String(static_cast<unsigned>(viewResolution.height));
  response += F(",\"q\":");
  response += String(static_cast<unsigned>(kScannerBleViewQuality));
  response += F(",\"intervalMs\":");
  response += String(static_cast<unsigned long>(kScannerBleViewIntervalMs));
  response += F("}");
  scannerBluetoothSendBleViewJson(response);
  scannerBluetoothRequestBleViewNext();
  bleViewActive = true;
  bleViewStartedAt = millis();
  bleViewLastFrameAt = 0;
  bleViewFrameSeq = 0;
  Serial.printf("BLEVIEW: started as %s free_heap=%u\n",
                cameraResolution != nullptr ? cameraResolution->id : "?",
                static_cast<unsigned>(ESP.getFreeHeap()));
  return true;
}

/**
 * @brief 退出低帧率蓝牙画面并恢复扫码摄像头。
 * @return 扫码摄像头是否恢复成功。
 */
bool stopBleView() {
  if (!bleViewActive) {
    return false;
  }
  const bool pauseBle = scannerScanResolution().frameSize == FRAMESIZE_UXGA;
  if (!pauseBle) {
    scannerBluetoothSendBleViewJson(F("{\"type\":\"bleview\",\"active\":false}"));
  }
  if (pauseBle) {
    scannerBluetoothStop();
  }
  scanner.releaseFrame();
  const bool cameraOk = ensureScanCamera();
  if (pauseBle) {
    scannerBluetoothBegin();
  } else {
    scannerBluetoothSetBleViewStreaming(false);
  }
  bleViewActive = false;
  bleViewDebugNoPeer = false;
  Serial.printf("BLEVIEW: stopped camera=%s free_heap=%u\n", cameraOk ? "ok" : "failed",
                static_cast<unsigned>(ESP.getFreeHeap()));
  return cameraOk;
}

/**
 * @brief 抓取一帧、软件编码为 JPEG 并通过 BLE 通知发送。
 */
void sendBleViewFrame() {
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame == nullptr) {
    Serial.println("BLEVIEW: capture failed");
    return;
  }
  uint8_t *jpeg = nullptr;
  size_t jpegLength = 0;
  const uint32_t encodeStart = millis();
  if (!frame2jpg(frame, kScannerBleViewQuality, &jpeg, &jpegLength)) {
    Serial.println("BLEVIEW: encode failed");
    esp_camera_fb_return(frame);
    return;
  }

  const uint32_t crc = crc32Bytes(jpeg, jpegLength);
  const size_t chunkCount =
      (jpegLength + kScannerBleViewChunkBytes - 1) / kScannerBleViewChunkBytes;
  String header = F("{\"type\":\"frame\",\"seq\":");
  header += String(static_cast<unsigned long>(bleViewFrameSeq));
  header += F(",\"w\":");
  header += String(static_cast<unsigned>(frame->width));
  header += F(",\"h\":");
  header += String(static_cast<unsigned>(frame->height));
  header += F(",\"q\":");
  header += String(static_cast<unsigned>(kScannerBleViewQuality));
  header += F(",\"bytes\":");
  header += String(static_cast<unsigned long>(jpegLength));
  header += F(",\"chunks\":");
  header += String(static_cast<unsigned long>(chunkCount));
  header += F(",\"crc\":");
  header += String(static_cast<unsigned long>(crc));
  header += F("}");
  bool sent = scannerBluetoothSendBleViewJson(header);
  const uint32_t sendStart = millis();
  for (size_t chunk = 0; sent && chunk < chunkCount; ++chunk) {
    if (scannerBluetoothBleViewStopRequested() || !scannerBluetoothBleViewPeerConnected()) {
      sent = false;
      break;
    }
    const size_t offset = chunk * kScannerBleViewChunkBytes;
    const size_t length = (offset + kScannerBleViewChunkBytes <= jpegLength)
                              ? kScannerBleViewChunkBytes
                              : jpegLength - offset;
    const String data = encodeBase64(jpeg + offset, length);
    String line = F("{\"type\":\"chunk\",\"seq\":");
    line += String(static_cast<unsigned long>(bleViewFrameSeq));
    line += F(",\"i\":");
    line += String(static_cast<unsigned long>(chunk));
    line += F(",\"data\":\"");
    line += data;
    line += F("\"}");
    sent = scannerBluetoothSendBleViewJson(line);
    if (sent) {
      // 分块之间让出时间，避免一次性把 BLE 发送队列塞满。
      delay(3);
    }
  }
  Serial.printf("BLEVIEW: frame %lu %ux%u jpeg=%u chunks=%u crc=%08lX encode_ms=%lu send_ms=%lu sent=%s\n",
                static_cast<unsigned long>(bleViewFrameSeq), frame->width, frame->height,
                static_cast<unsigned>(jpegLength), static_cast<unsigned>(chunkCount),
                static_cast<unsigned long>(crc),
                static_cast<unsigned long>(millis() - encodeStart),
                static_cast<unsigned long>(millis() - sendStart),
                sent ? "yes" : "no");
  free(jpeg);
  esp_camera_fb_return(frame);
  bleViewFrameSeq++;
  bleViewLastFrameAt = millis();
}

/**
 * @brief 抓取一帧并尝试软件 JPEG 编码，用于排查摄像头链路。
 */
void runCameraSelfTest() {
  camera_fb_t* fb = esp_camera_fb_get();
  if (fb == nullptr) {
    Serial.println("Self-test: capture failed");
    return;
  }

  Serial.printf("Self-test: frame %ux%u, format %d, %u bytes\n", fb->width, fb->height, fb->format, fb->len);

  uint8_t* jpg = nullptr;
  size_t jpgLength = 0;
  const bool encoded = frame2jpg(fb, 80, &jpg, &jpgLength);
  Serial.printf("Self-test: JPEG encode %s, %u bytes\n", encoded ? "ok" : "failed", jpgLength);
  if (encoded) {
    free(jpg);
  }
  esp_camera_fb_return(fb);
}

}

/**
 * @brief 覆盖 Arduino 默认的 loopTask 栈大小，UXGA 全分辨率识别会改动调用栈。
 */
size_t getArduinoLoopTaskStackSize() {
  return 16 * 1024;
}

void setup() {
  Serial.begin(115200);
  Serial.setDebugOutput(true);
  delay(300);
  Serial.println();
  Serial.printf("Reset reason: %s (%d)\n", resetReasonName(esp_reset_reason()),
                static_cast<int>(esp_reset_reason()));

  scannerQualityBegin();
  // 先分配事件缓存和 quirc，再初始化摄像头；否则流畅档的两个 VGA 缓冲会把 PSRAM
  // 切成小段，运行时切回 UXGA 需要 3.84MB 连续块时会失败。
  if (!scanner.begin()) {
    Serial.println("Scanner init failed");
  }
  if (!ensureScanCamera()) {
    Serial.println("Camera unavailable");
    delay(3000);
    ESP.restart();
  }
  scannerPersistResolutionSettings();

#if defined(LED_GPIO_NUM)
  setupLedFlash();
#endif

  if (!scannerBluetoothBegin()) {
    Serial.println("Bluetooth scanner channel unavailable");
  }
  Serial.printf("Scanner ready, free heap=%u\n",
                static_cast<unsigned>(ESP.getFreeHeap()));
}

/**
 * @brief 抓取一帧并以 JPEG 原始字节输出到串口，便于在上位机保存检查画面。
 */
void dumpJpegToSerial() {
  camera_fb_t* fb = esp_camera_fb_get();
  if (fb == nullptr) {
    Serial.println("JPEG_DUMP: capture failed");
    return;
  }

  uint8_t* data = fb->buf;
  size_t length = fb->len;
  bool allocated = false;
  if (fb->format != PIXFORMAT_JPEG) {
    if (!frame2jpg(fb, 80, &data, &length)) {
      Serial.println("JPEG_DUMP: encode failed");
      esp_camera_fb_return(fb);
      return;
    }
    allocated = true;
  }

  Serial.printf("JPEG_BEGIN %u\n", static_cast<unsigned>(length));
  Serial.write(data, length);
  Serial.print("\nJPEG_END\n");

  if (allocated) {
    free(data);
  }
  esp_camera_fb_return(fb);
}

void loop() {
  static bool previewActive = false;
  while (Serial.available() > 0) {
    const int command = Serial.read();
    if (command == 't' || command == 'T') {
      if (!previewActive && !bleViewActive) {
        runCameraSelfTest();
      }
    } else if (command == 'd' || command == 'D') {
      if (!previewActive && !bleViewActive) {
        dumpJpegToSerial();
      }
    } else if (command == 'l' || command == 'L') {
      flashOn = !flashOn;
      ledcWrite(LED_GPIO_NUM, flashOn ? 255 : 0);
      Serial.printf("Flash: %s\n", flashOn ? "on" : "off");
    } else if (command == 's' || command == 'S') {
      Serial.println(scanner.statusJson());
    } else if (command == 'B') {
      if (!previewActive && !bleViewActive) {
        Serial.println(scannerBluetoothBegin() ? "BLE started" : "BLE start failed");
        Serial.printf("free heap=%u\n", static_cast<unsigned>(ESP.getFreeHeap()));
      }
    } else if (command == 'b') {
      if (!previewActive && !bleViewActive) {
        scannerBluetoothStop();
        Serial.printf("free heap=%u\n", static_cast<unsigned>(ESP.getFreeHeap()));
      }
    } else if (command == 'w' || command == 'W') {
      if (!previewActive) {
        if (bleViewActive) {
          scannerBluetoothRequestBleView(false);
          Serial.println("BLEVIEW debug: stop requested");
        } else {
          bleViewDebugNoPeer = true;
          scannerBluetoothRequestBleView(true);
          Serial.println("BLEVIEW debug: start requested");
        }
      }
    } else if (command == 'v' || command == 'V') {
      if (!previewActive && !bleViewActive) {
        scannerVideoRequestPreview();
        Serial.println("Preview requested");
      }
    } else if (command >= '1' && command <= '4') {
      if (!previewActive && !bleViewActive) {
        const bool scan = command <= '2';
        const String mode = (command == '1' || command == '3') ? "FAST" : "MAX";
        bool valid = false;
        if (scan) {
          const bool changed = scannerSetScanLegacyMode(mode, valid);
          Serial.printf("Scan legacy mode: %s -> %s%s\n", mode.c_str(),
                        scannerScanResolution().id, changed ? " (applying)" : "");
          if (changed) {
            scannerRequestScanResolutionApply();
          }
        } else {
          scannerSetViewLegacyMode(mode, valid);
          Serial.printf("View legacy mode: %s -> %s\n", mode.c_str(),
                        scannerViewResolution().id);
        }
        Serial.printf("free heap=%u\n", static_cast<unsigned>(ESP.getFreeHeap()));
      }
    } else if (command == 'n' || command == 'N' || command == 'm' || command == 'M') {
      if (!previewActive && !bleViewActive) {
        const bool scan = command == 'n' || command == 'N';
        const ScannerResolution &current = scan ? scannerScanResolution() : scannerViewResolution();
        const size_t count = scannerResolutionCount();
        size_t index = 0;
        for (size_t i = 0; i < count; ++i) {
          if (strcmp(scannerResolutionAt(i).id, current.id) == 0) {
            index = i;
            break;
          }
        }
        const ScannerResolution &next = scannerResolutionAt((index + 1) % count);
        bool valid = false;
        const bool changed = scan
                                 ? scannerSetScanResolution(String(next.id), valid)
                                 : scannerSetViewResolution(String(next.id), valid);
        Serial.printf("%s resolution: %s%s\n", scan ? "Scan" : "View", next.id,
                      changed ? (scan ? " (applying)" : "") : "");
        if (scan && changed) {
          scannerRequestScanResolutionApply();
        }
        Serial.printf("free heap=%u\n", static_cast<unsigned>(ESP.getFreeHeap()));
      }
    } else if (command == 'p' || command == 'P') {
      Serial.printf("Resolutions (%u):\n", static_cast<unsigned>(scannerResolutionCount()));
      for (size_t i = 0; i < scannerResolutionCount(); ++i) {
        const ScannerResolution &resolution = scannerResolutionAt(i);
        Serial.printf("  %s %ux%u xclk=%luMHz fb=%u\n", resolution.id,
                      resolution.width, resolution.height,
                      static_cast<unsigned long>(resolution.xclk / 1000000UL),
                      static_cast<unsigned>(resolution.fbCount));
      }
    }
  }
  scannerPersistResolutionSettings();

  bool bleViewRequestActive = false;
  const bool hasBleViewRequest = scannerBluetoothTakeBleViewRequest(bleViewRequestActive);
  if (bleViewActive) {
    const bool stopRequested = hasBleViewRequest && !bleViewRequestActive;
    const bool noPeer = !bleViewDebugNoPeer && !scannerBluetoothBleViewPeerConnected();
    const bool timedOut = millis() - bleViewStartedAt > kBleViewMaxDurationMs;
    if (stopRequested || noPeer || timedOut) {
      stopBleView();
      delay(20);
      return;
    }
    if (millis() - bleViewLastFrameAt >= kScannerBleViewIntervalMs) {
      if (bleViewDebugNoPeer) {
        scannerBluetoothRequestBleViewNext();
      }
      if (scannerBluetoothTakeBleViewNextRequest()) {
        sendBleViewFrame();
      }
    }
    delay(5);
    return;
  }

  if (!bleViewActive && hasBleViewRequest && !bleViewRequestActive) {
    // 手机在主循环切摄像头前就关闭了画面；释放流状态，后续命令恢复响应。
    scannerBluetoothSetBleViewStreaming(false);
    delay(20);
    return;
  }

  if (!previewActive && hasBleViewRequest && bleViewRequestActive) {
    if (bleViewDebugNoPeer || scannerBluetoothBleViewPeerConnected()) {
      if (!startBleView()) {
        bleViewDebugNoPeer = false;
        Serial.println("BLEVIEW: start failed");
      }
    } else {
      scannerBluetoothSetBleViewStreaming(false);
    }
    delay(20);
    return;
  }

  if (!previewActive && scannerTakeScanResolutionApplyRequest()) {
    const ScannerResolution &target = scannerScanResolution();
    // UXGA 初始化需要 BLE 让出内存；低分辨率可以在保持连接的情况下重建摄像头。
    const bool stopBle = target.frameSize == FRAMESIZE_UXGA;
    Serial.printf("Scan resolution: rebuilding camera as %s %ux%u%s\n",
                  target.id, target.width, target.height,
                  stopBle ? " (BLE paused for memory)" : " (BLE stays up)");
    if (stopBle) {
      scannerBluetoothStop();
    }
    scanner.releaseFrame();
    if (!ensureScanCamera()) {
      Serial.println("Scan resolution: camera unavailable after switch");
    }
    if (stopBle) {
      scannerBluetoothBegin();
    }
    scannerPersistResolutionSettings();
    delay(20);
    return;
  }

  if (!previewActive && scannerVideoTakePreviewRequest()) {
    Serial.printf("Preview: pausing BLE and QR scanning for %s %ux%u\n",
                  scannerViewResolution().id, scannerViewResolution().width,
                  scannerViewResolution().height);
    scannerBluetoothStop();
    scanner.releaseFrame();
    const bool viewCameraOk = ensureViewCamera();
    if (!viewCameraOk) {
      Serial.println("Preview: view camera unavailable, restoring scan mode");
      ensureScanCamera();
      scannerBluetoothBegin();
    } else if (scannerVideoStart()) {
      previewActive = true;
    } else {
      Serial.println("Preview: start failed, restoring BLE");
      scannerVideoStop();
      ensureScanCamera();
      scannerBluetoothBegin();
    }
    scannerPersistResolutionSettings();
    delay(20);
    return;
  }

  if (previewActive) {
    if (scannerVideoTakeExitRequest()) {
      scannerVideoStop();
      scanner.releaseFrame();
      if (!ensureScanCamera()) {
        Serial.println("Preview: scan camera unavailable after exit");
      }
      scannerBluetoothBegin();
      previewActive = false;
      scannerPersistResolutionSettings();
      Serial.println("Preview: stopped, BLE scanning restored");
    }
    delay(30);
    return;
  }

  if (cameraReady) {
    scanner.poll();
  } else {
    delay(100);
  }
  delay(20);
}
