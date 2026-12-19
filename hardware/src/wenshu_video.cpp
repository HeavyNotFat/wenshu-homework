#include "wenshu_video.h"

#include <Arduino.h>
#include <WiFi.h>
#include <algorithm>

// 调试时可临时改为 1，让取景服务接入现有路由器网络，便于从电脑验证最高画质输出。
#define WENSHU_PREVIEW_USE_STA 0
#include <ctype.h>
#include <esp_camera.h>
#include <esp_heap_caps.h>
#include <esp_http_server.h>
#include <img_converters.h>
#include <stdio.h>
#include <string.h>

#include "app_config.h"
#include "wenshu_quality.h"
#include "wenshu_scanner.h"

namespace {

constexpr uint8_t kViewJpegQuality = 100;
constexpr uint32_t kPreviewStartDelayMs = 400;
constexpr uint32_t kExitGraceMs = 300;
constexpr uint32_t kPreviewIdleTimeoutMs = 90'000;

struct JpegChunk {
  httpd_req_t *req;
  size_t total;
};

httpd_handle_t videoHttpd = nullptr;
SemaphoreHandle_t captureMutex = nullptr;
bool videoRunning = false;
bool previewRequested = false;
uint32_t previewRequestedAt = 0;
uint32_t stopRequestedAt = 0;
uint32_t lastActivityAt = 0;
volatile bool captureInProgress = false;

const char kPreviewPage[] PROGMEM = R"html(<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>WenShu 扫码机取景</title>
<style>
html,body{margin:0;background:#000;color:#fff;font-family:sans-serif}
.bar{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 14px;font-size:14px}
.bar button{border:0;border-radius:8px;padding:8px 14px;background:#d6e4ff;color:#13233f;font-weight:600}
#view{display:block;width:100%;height:auto;background:#000}
#tip{padding:0 14px 12px;color:#b9c4d8;font-size:12px}
</style></head><body>
<div class="bar"><span>WenShu 扫码机取景</span><button id="stop" onclick="stopPreview()">退出取景</button></div>
<img id="view" alt="camera">
<div id="tip">{{RESOLUTION}}，JPEG {{QUALITY}}，取景期间暂停本地扫码和 BLE</div>
<script>
const view=document.getElementById('view');
const stopButton=document.getElementById('stop');
function loadFrame(){ view.src='/capture?t='+Date.now(); }
view.onload=function(){ setTimeout(loadFrame, {{DELAY}}); };
view.onerror=function(){ setTimeout(loadFrame, {{RETRY}}); };
loadFrame();
function stopPreview(){
  stopButton.disabled=true;
  fetch('/stop', {cache:'no-store'}).catch(function(){}).finally(function(){
    setTimeout(function(){ window.location.href='wenshucam://exit'; }, 300);
  });
}
</script></body></html>)html";

void touchActivity() {
  lastActivityAt = millis();
}

void putBmp16(uint8_t *out, uint16_t value) {
  out[0] = static_cast<uint8_t>(value & 0xFF);
  out[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
}

void putBmp32(uint8_t *out, uint32_t value) {
  out[0] = static_cast<uint8_t>(value & 0xFF);
  out[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
  out[2] = static_cast<uint8_t>((value >> 16) & 0xFF);
  out[3] = static_cast<uint8_t>((value >> 24) & 0xFF);
}

void buildBmp565Header(uint8_t *header, uint32_t width, uint32_t height) {
  memset(header, 0, 66);
  const uint32_t imageSize = width * height * 2;
  const uint32_t fileSize = 66 + imageSize;
  header[0] = 'B';
  header[1] = 'M';
  putBmp32(header + 2, fileSize);
  putBmp32(header + 10, 66);
  putBmp32(header + 14, 40);
  putBmp32(header + 18, width);
  putBmp32(header + 22, static_cast<uint32_t>(-static_cast<int32_t>(height)));
  putBmp16(header + 26, 1);
  putBmp16(header + 28, 16);
  putBmp32(header + 30, 3);
  putBmp32(header + 34, imageSize);
  putBmp32(header + 54, 0x0000F800);
  putBmp32(header + 58, 0x000007E0);
  putBmp32(header + 62, 0x0000001F);
}

size_t encodeChunk(void *arg, size_t index, const void *data, size_t len) {
  auto *chunk = static_cast<JpegChunk *>(arg);
  if (index == 0) {
    chunk->total = 0;
  }
  if (httpd_resp_send_chunk(chunk->req, static_cast<const char *>(data), len) != ESP_OK) {
    return 0;
  }
  chunk->total += len;
  return len;
}

esp_err_t pageHandler(httpd_req_t *req) {
  touchActivity();
  const ScannerResolution &view = scannerViewResolution();
  String page = kPreviewPage;
  page.replace("{{RESOLUTION}}", String(view.width) + "x" + String(view.height));
  page.replace("{{QUALITY}}", String(static_cast<unsigned>(kViewJpegQuality)));
  // 浏览器会等当前图片加载完成后才切下一张，这里不额外等待以最大化取景帧率。
  page.replace("{{DELAY}}", "0");
  page.replace("{{RETRY}}", "800");
  httpd_resp_set_type(req, "text/html; charset=utf-8");
  httpd_resp_set_hdr(req, "Cache-Control", "no-store");
  return httpd_resp_send(req, page.c_str(), page.length());
}

esp_err_t captureHandler(httpd_req_t *req) {
  if (!videoRunning) {
    return httpd_resp_send_500(req);
  }
  touchActivity();
  if (xSemaphoreTake(captureMutex, pdMS_TO_TICKS(15'000)) != pdTRUE) {
    return httpd_resp_send_500(req);
  }

  captureInProgress = true;
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame == nullptr) {
    captureInProgress = false;
    xSemaphoreGive(captureMutex);
    return httpd_resp_send_500(req);
  }

  httpd_resp_set_type(req, "image/jpeg");
  httpd_resp_set_hdr(req, "Cache-Control", "no-store");
  httpd_resp_set_hdr(req, "Access-Control-Allow-Origin", "*");

  const uint32_t encodeStart = millis();
  esp_err_t result = ESP_OK;
  size_t encodedBytes = 0;
  if (frame->format == PIXFORMAT_JPEG) {
    encodedBytes = frame->len;
    result = httpd_resp_send(req, reinterpret_cast<const char *>(frame->buf), frame->len);
  } else {
    JpegChunk chunk = {req, 0};
    if (!frame2jpg_cb(frame, kViewJpegQuality, encodeChunk, &chunk)) {
      result = ESP_FAIL;
    }
    encodedBytes = chunk.total;
    httpd_resp_send_chunk(req, nullptr, 0);
  }
  Serial.printf("Preview: capture %s %ux%u bytes=%u encode_ms=%lu free_heap=%u\n",
                result == ESP_OK ? "ok" : "fail", frame->width, frame->height,
                static_cast<unsigned>(encodedBytes),
                static_cast<unsigned long>(millis() - encodeStart),
                static_cast<unsigned>(ESP.getFreeHeap()));
  esp_camera_fb_return(frame);
  captureInProgress = false;
  touchActivity();
  xSemaphoreGive(captureMutex);
  return result;
}

/**
 * @brief 直接输出 RGB565 原始帧的无损 BMP，避免 UXGA 软件 JPEG 编码耗时。
 */
esp_err_t rawFrameHandler(httpd_req_t *req) {
  if (!videoRunning) {
    return httpd_resp_send_500(req);
  }
  touchActivity();
  if (xSemaphoreTake(captureMutex, pdMS_TO_TICKS(15'000)) != pdTRUE) {
    return httpd_resp_send_500(req);
  }

  captureInProgress = true;
  const uint32_t captureStart = millis();
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame == nullptr) {
    captureInProgress = false;
    xSemaphoreGive(captureMutex);
    return httpd_resp_send_500(req);
  }
  const size_t pixelBytes = static_cast<size_t>(frame->width) * frame->height * 2;
  if (frame->format != PIXFORMAT_RGB565 || (frame->width & 1) || frame->len < pixelBytes) {
    esp_camera_fb_return(frame);
    captureInProgress = false;
    xSemaphoreGive(captureMutex);
    return httpd_resp_send_500(req);
  }

  // BMP 的 RGB565 像素按小端存放，而摄像头帧为大端，发送前原地交换字节。
  const size_t wordCount = static_cast<size_t>(frame->width) * frame->height;
  uint16_t *words = reinterpret_cast<uint16_t *>(frame->buf);
  for (size_t i = 0; i < wordCount; ++i) {
    words[i] = static_cast<uint16_t>((words[i] >> 8) | (words[i] << 8));
  }

  uint8_t header[66];
  buildBmp565Header(header, frame->width, frame->height);
  httpd_resp_set_type(req, "image/bmp");
  httpd_resp_set_hdr(req, "Cache-Control", "no-store");
  httpd_resp_set_hdr(req, "Access-Control-Allow-Origin", "*");

  esp_err_t result = httpd_resp_send_chunk(req,
                                           reinterpret_cast<const char *>(header),
                                           sizeof(header));
  constexpr size_t kChunkBytes = 8 * 1024;
  for (size_t offset = 0; result == ESP_OK && offset < pixelBytes; offset += kChunkBytes) {
    const size_t length = std::min(kChunkBytes, pixelBytes - offset);
    result = httpd_resp_send_chunk(
        req, reinterpret_cast<const char *>(frame->buf) + offset, length);
  }
  httpd_resp_send_chunk(req, nullptr, 0);
  const uint16_t frameWidth = frame->width;
  const uint16_t frameHeight = frame->height;
  esp_camera_fb_return(frame);
  captureInProgress = false;
  touchActivity();
  xSemaphoreGive(captureMutex);

  Serial.printf("Preview: bmp %ux%u bytes=%u time_ms=%lu\n", frameWidth, frameHeight,
                static_cast<unsigned>(pixelBytes),
                static_cast<unsigned long>(millis() - captureStart));
  return result;
}

esp_err_t stopHandler(httpd_req_t *req) {
  touchActivity();
  httpd_resp_set_type(req, "text/plain; charset=utf-8");
  httpd_resp_set_hdr(req, "Cache-Control", "no-store");
  httpd_resp_send(req, "取景已停止，请返回 App。", HTTPD_RESP_USE_STRLEN);
  stopRequestedAt = millis();
  if (stopRequestedAt == 0) {
    stopRequestedAt = 1;
  }
  return ESP_OK;
}

String makeApSsid() {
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
  String name = F("WenShu-CAM");
  if (!compact.isEmpty()) {
    name += '-';
    name += compact;
  }
  return name;
}

}  // namespace

String scannerVideoApSsid() {
  return makeApSsid();
}

const char *scannerVideoApPassword() {
  return AP_PASSWORD;
}

void scannerVideoRequestPreview() {
  previewRequested = true;
  previewRequestedAt = millis();
}

bool scannerVideoTakePreviewRequest() {
  if (!previewRequested) {
    return false;
  }
  if (static_cast<uint32_t>(millis() - previewRequestedAt) < kPreviewStartDelayMs) {
    return false;
  }
  previewRequested = false;
  return true;
}

bool scannerVideoStart() {
  if (videoRunning) {
    return true;
  }
  if (captureMutex == nullptr) {
    captureMutex = xSemaphoreCreateMutex();
    if (captureMutex == nullptr) {
      Serial.println("Preview: failed to create capture mutex");
      return false;
    }
  }

  const String ssid = makeApSsid();
  WiFi.persistent(false);
  String previewUrl;
#if WENSHU_PREVIEW_USE_STA
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  const uint32_t stationStart = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - stationStart < 20000) {
    delay(200);
  }
  if (WiFi.status() != WL_CONNECTED) {
    Serial.printf("Preview: STA connect failed ssid=%s free_heap=%u\n", WIFI_SSID,
                  static_cast<unsigned>(ESP.getFreeHeap()));
    WiFi.mode(WIFI_OFF);
    return false;
  }
  previewUrl = String("http://") + WiFi.localIP().toString() + "/";
#else
  WiFi.mode(WIFI_AP);
  WiFi.softAPConfig(IPAddress(192, 168, 4, 1), IPAddress(192, 168, 4, 1),
                    IPAddress(255, 255, 255, 0));
  if (!WiFi.softAP(ssid.c_str(), AP_PASSWORD)) {
    Serial.printf("Preview: AP start failed ssid=%s free_heap=%u\n", ssid.c_str(),
                  static_cast<unsigned>(ESP.getFreeHeap()));
    WiFi.mode(WIFI_OFF);
    return false;
  }
  previewUrl = String("http://") + WiFi.softAPIP().toString() + "/";
#endif

  httpd_config_t config = HTTPD_DEFAULT_CONFIG();
  config.server_port = 80;
  config.max_uri_handlers = 4;
  config.max_open_sockets = 2;
  config.lru_purge_enable = true;
  // UXGA 软件 JPEG 编码的调用栈远大于默认 4KB，栈溢出会直接触发看门狗重启。
  config.stack_size = 16 * 1024;
  if (httpd_start(&videoHttpd, &config) != ESP_OK) {
    Serial.printf("Preview: HTTP start failed free_heap=%u\n",
                  static_cast<unsigned>(ESP.getFreeHeap()));
    WiFi.softAPdisconnect(true);
    WiFi.mode(WIFI_OFF);
    return false;
  }

  httpd_uri_t pageUri = {
      .uri = "/",
      .method = HTTP_GET,
      .handler = pageHandler,
      .user_ctx = nullptr};
  httpd_uri_t captureUri = {
      .uri = "/capture",
      .method = HTTP_GET,
      .handler = captureHandler,
      .user_ctx = nullptr};
  httpd_uri_t rawFrameUri = {
      .uri = "/frame.bmp",
      .method = HTTP_GET,
      .handler = rawFrameHandler,
      .user_ctx = nullptr};
  httpd_uri_t stopUri = {
      .uri = "/stop",
      .method = HTTP_GET,
      .handler = stopHandler,
      .user_ctx = nullptr};
  httpd_register_uri_handler(videoHttpd, &pageUri);
  httpd_register_uri_handler(videoHttpd, &captureUri);
  httpd_register_uri_handler(videoHttpd, &rawFrameUri);
  httpd_register_uri_handler(videoHttpd, &stopUri);

  stopRequestedAt = 0;
  lastActivityAt = millis();
  videoRunning = true;
  const ScannerResolution &view = scannerViewResolution();
  Serial.printf("Preview: ready res=%s %ux%u ssid=%s url=%s free_heap=%u\n",
                view.id, view.width, view.height, ssid.c_str(),
                previewUrl.c_str(), static_cast<unsigned>(ESP.getFreeHeap()));
  return true;
}

bool scannerVideoTakeExitRequest() {
  if (!videoRunning) {
    return false;
  }
  if (stopRequestedAt != 0 &&
      static_cast<uint32_t>(millis() - stopRequestedAt) >= kExitGraceMs &&
      !captureInProgress) {
    return true;
  }
  if (!captureInProgress &&
      static_cast<uint32_t>(millis() - lastActivityAt) > kPreviewIdleTimeoutMs) {
    return true;
  }
  return false;
}

void scannerVideoStop() {
  if (videoHttpd != nullptr) {
    httpd_stop(videoHttpd);
    videoHttpd = nullptr;
  }
  WiFi.softAPdisconnect(true);
  WiFi.disconnect(true);
  WiFi.mode(WIFI_OFF);
  videoRunning = false;
  stopRequestedAt = 0;
  previewRequested = false;
  captureInProgress = false;
  Serial.printf("Preview: stopped free_heap=%u\n", static_cast<unsigned>(ESP.getFreeHeap()));
}

bool scannerVideoRunning() {
  return videoRunning;
}
