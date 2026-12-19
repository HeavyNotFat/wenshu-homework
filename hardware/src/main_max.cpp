#include <Arduino.h>
#include "board_config.h"
#include "esp32-hal-ledc.h"
#include "esp_camera.h"
#include "img_converters.h"

namespace {

constexpr uint32_t kSerialBaud = 115200;
constexpr uint8_t kJpegQuality = 85;

struct CameraSelection {
  framesize_t frameSize = FRAMESIZE_INVALID;
  uint32_t xclkHz = 0;
};

/**
 * @brief 用指定帧大小和 XCLK 初始化 RGB565 摄像头，仅保留一帧 PSRAM 缓冲。
 * @param frameSize 要尝试的帧大小。
 * @param xclkHz 摄像头输入时钟频率。
 * @return 初始化是否成功。
 */
bool initCamera(framesize_t frameSize, uint32_t xclkHz) {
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
  config.xclk_freq_hz = xclkHz;
  config.frame_size = frameSize;
  config.pixel_format = PIXFORMAT_RGB565;
  config.grab_mode = CAMERA_GRAB_LATEST;
  config.fb_location = CAMERA_FB_IN_PSRAM;
  config.jpeg_quality = 12;
  config.fb_count = 1;
  config.jpeg_buffer_size = 0;

  const esp_err_t err = esp_camera_init(&config);
  if (err != ESP_OK) {
    Serial.printf("CAMERA_INIT_FAILED size=%d err=0x%x (%s)\n", frameSize, err, esp_err_to_name(err));
    return false;
  }
  return true;
}

/**
 * @brief 初始化指定配置并实际抓一帧，确认分辨率与 XCLK 组合可用。
 * @param frameSize 帧大小。
 * @param xclkHz 摄像头输入时钟频率。
 * @param fbWidth 输出实际帧宽。
 * @param fbHeight 输出实际帧高。
 * @return 是否能成功出帧。
 */
bool probeCamera(framesize_t frameSize, uint32_t xclkHz, uint32_t& fbWidth, uint32_t& fbHeight) {
  if (!initCamera(frameSize, xclkHz)) {
    return false;
  }

  const uint32_t startedAt = millis();
  camera_fb_t* fb = esp_camera_fb_get();
  const uint32_t elapsed = millis() - startedAt;
  if (fb == nullptr) {
    Serial.printf(
        "PROBE_FAILED %ux%u xclk=%luMHz elapsed=%lums\n",
        resolution[frameSize].width,
        resolution[frameSize].height,
        static_cast<unsigned long>(xclkHz / 1000000UL),
        static_cast<unsigned long>(elapsed)
    );
    esp_camera_deinit();
    return false;
  }

  fbWidth = fb->width;
  fbHeight = fb->height;
  Serial.printf(
      "PROBE_OK requested=%ux%u xclk=%luMHz frame=%ux%u bytes=%u elapsed=%lums\n",
      resolution[frameSize].width,
      resolution[frameSize].height,
      static_cast<unsigned long>(xclkHz / 1000000UL),
      fb->width,
      fb->height,
      static_cast<unsigned>(fb->len),
      static_cast<unsigned long>(elapsed)
  );
  esp_camera_fb_return(fb);
  return true;
}

/**
 * @brief 从最大分辨率开始，找到能真正出帧的最高分辨率和对应 XCLK。
 * @return 选中的摄像头配置；全部失败时 frameSize 为 FRAMESIZE_INVALID。
 */
CameraSelection selectMaxCamera() {
  const framesize_t candidates[] = {
      FRAMESIZE_UXGA,
      FRAMESIZE_SXGA,
      FRAMESIZE_HD,
      FRAMESIZE_XGA,
      FRAMESIZE_SVGA,
      FRAMESIZE_VGA,
  };
  // GC2145 的高分辨率模式对 PCLK 很敏感，先降 XCLK 再逐步回退到 20MHz。
  const uint32_t xclkCandidates[] = {
      10000000,
      8000000,
      6000000,
      20000000,
  };

  for (const framesize_t frameSize : candidates) {
    for (const uint32_t xclkHz : xclkCandidates) {
      Serial.printf(
          "PROBE_BEGIN requested=%ux%u xclk=%luMHz free_psram=%lu\n",
          resolution[frameSize].width,
          resolution[frameSize].height,
          static_cast<unsigned long>(xclkHz / 1000000UL),
          static_cast<unsigned long>(ESP.getFreePsram())
      );
      uint32_t fbWidth = 0;
      uint32_t fbHeight = 0;
      if (probeCamera(frameSize, xclkHz, fbWidth, fbHeight)) {
        CameraSelection selection;
        selection.frameSize = frameSize;
        selection.xclkHz = xclkHz;
        return selection;
      }
      delay(100);
    }
  }
  return CameraSelection{};
}

/**
 * @brief 把 JPEG 编码回调产生的数据按长度前缀分块写到串口。
 * @param arg 累计发送字节数的指针。
 * @param index 编码器内部的输出偏移，未使用。
 * @param data 当前块数据。
 * @param len 当前块长度。
 * @return 实际写出的字节数。
 */
size_t serialJpegChunk(void* arg, size_t index, const void* data, size_t len) {
  (void)index;
  auto* total = static_cast<size_t*>(arg);
  const uint32_t chunkLength = static_cast<uint32_t>(len);
  Serial.write(reinterpret_cast<const uint8_t*>(&chunkLength), sizeof(chunkLength));
  const size_t written = Serial.write(static_cast<const uint8_t*>(data), len);
  *total += written;
  return written;
}

/**
 * @brief 打开闪光灯，等待自动曝光稳定后抓取一帧并流式编码为 JPEG 输出。
 */
void captureMaxResolution() {
  Serial.println("CAPTURE_START");
  ledcWrite(LED_GPIO_NUM, 255);
  delay(1500);

  // 丢帧让 AEC 适应闪光灯，否则首帧可能过曝或过暗。
  for (int i = 0; i < 4; ++i) {
    camera_fb_t* dropped = esp_camera_fb_get();
    if (dropped != nullptr) {
      esp_camera_fb_return(dropped);
    }
    delay(150);
  }

  camera_fb_t* fb = esp_camera_fb_get();
  if (fb == nullptr) {
    Serial.println("CAPTURE_FAILED");
    ledcWrite(LED_GPIO_NUM, 0);
    return;
  }

  Serial.printf(
      "CAPTURE %ux%u format=%d bytes=%u free_psram=%lu\n",
      fb->width,
      fb->height,
      fb->format,
      static_cast<unsigned>(fb->len),
      static_cast<unsigned long>(ESP.getFreePsram())
  );
  Serial.println("JPEG_BEGIN");

  size_t total = 0;
  const bool encoded = frame2jpg_cb(fb, kJpegQuality, serialJpegChunk, &total);
  const uint32_t endMarker = 0;
  Serial.write(reinterpret_cast<const uint8_t*>(&endMarker), sizeof(endMarker));
  Serial.println();
  Serial.println("JPEG_END");
  Serial.printf(
      "JPEG_RESULT %s %lu\n",
      encoded ? "ok" : "failed",
      static_cast<unsigned long>(total)
  );

  esp_camera_fb_return(fb);
  ledcWrite(LED_GPIO_NUM, 0);
  Serial.println("CAPTURE_DONE");
}

}

void setup() {
  Serial.begin(kSerialBaud);
  delay(300);
  Serial.println();

  CameraSelection selection = selectMaxCamera();
  if (selection.frameSize == FRAMESIZE_INVALID) {
    Serial.println("MAX_CAPTURE_INIT_FAILED");
    return;
  }

  // 摄像头占用 LEDC 通道 0 生成 XCLK，闪光灯必须在摄像头初始化后再接管通道。
  ledcAttach(LED_GPIO_NUM, 5000, 8);

  sensor_t* sensor = esp_camera_sensor_get();
  camera_sensor_info_t* info = sensor != nullptr ? esp_camera_sensor_get_info(&sensor->id) : nullptr;
  Serial.printf(
      "MAX_CAPTURE_READY sensor=%s resolution=%ux%u xclk=%luMHz format=RGB565 free_psram=%lu\n",
      info != nullptr ? info->name : "unknown",
      resolution[selection.frameSize].width,
      resolution[selection.frameSize].height,
      static_cast<unsigned long>(selection.xclkHz / 1000000UL),
      static_cast<unsigned long>(ESP.getFreePsram())
  );
  Serial.println("Send 'c' to capture");
}

void loop() {
  if (Serial.available() > 0) {
    const int command = Serial.read();
    if (command == 'c' || command == 'C') {
      captureMaxResolution();
    }
  }
  delay(20);
}
