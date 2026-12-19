#include <Arduino.h>

#include "board_config.h"
#include "esp_camera.h"
#include "sensor.h"

namespace {

struct ProbeTarget {
  framesize_t frameSize;
  uint8_t fbCount;
};

/**
 * @brief 用指定帧大小、XCLK 和缓冲数量初始化摄像头。
 * @param frameSize 目标帧大小。
 * @param xclkHz XCLK 频率。
 * @param fbCount PSRAM 帧缓冲数量。
 * @return 摄像头是否初始化成功。
 */
bool initProbeCamera(framesize_t frameSize, uint32_t xclkHz, uint8_t fbCount) {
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
  config.fb_count = fbCount;
  config.jpeg_buffer_size = 0;
  return esp_camera_init(&config) == ESP_OK;
}

/**
 * @brief 尝试初始化某一帧大小并实际抓一帧。
 * @param target 目标帧大小与缓冲数量。
 * @param xclkHz XCLK 频率。
 * @param elapsedMs 输出抓帧耗时。
 * @param bytes 输出帧字节数。
 * @param actualWidth 输出实际帧宽。
 * @param actualHeight 输出实际帧高。
 * @return 是否成功抓到帧。
 */
bool probe(framesize_t frameSize, uint32_t xclkHz, uint8_t fbCount,
           uint32_t &elapsedMs, uint32_t &bytes, uint32_t &actualWidth,
           uint32_t &actualHeight) {
  if (!initProbeCamera(frameSize, xclkHz, fbCount)) {
    return false;
  }
  const uint32_t start = millis();
  camera_fb_t *fb = esp_camera_fb_get();
  elapsedMs = millis() - start;
  if (fb == nullptr) {
    esp_camera_deinit();
    return false;
  }
  actualWidth = fb->width;
  actualHeight = fb->height;
  bytes = fb->len;
  esp_camera_fb_return(fb);
  esp_camera_deinit();
  return true;
}

}  // namespace

void setup() {
  Serial.begin(115200);
  delay(300);
  Serial.println();
  Serial.println("PROBE_ALL_BEGIN");

  const ProbeTarget targets[] = {
      {FRAMESIZE_96X96, 2},
      {FRAMESIZE_QQVGA, 2},
      {FRAMESIZE_128X128, 2},
      {FRAMESIZE_QCIF, 2},
      {FRAMESIZE_HQVGA, 2},
      {FRAMESIZE_240X240, 2},
      {FRAMESIZE_QVGA, 2},
      {FRAMESIZE_320X320, 2},
      {FRAMESIZE_CIF, 2},
      {FRAMESIZE_HVGA, 2},
      {FRAMESIZE_VGA, 2},
      {FRAMESIZE_SVGA, 1},
      {FRAMESIZE_XGA, 1},
      {FRAMESIZE_HD, 1},
      {FRAMESIZE_SXGA, 1},
      {FRAMESIZE_UXGA, 1},
  };
  const uint32_t xclkCandidates[] = {20000000, 10000000, 8000000, 6000000};

  for (const ProbeTarget &target : targets) {
    const uint32_t width = resolution[target.frameSize].width;
    const uint32_t height = resolution[target.frameSize].height;
    bool ok = false;
    for (const uint32_t xclkHz : xclkCandidates) {
      uint32_t elapsedMs = 0;
      uint32_t bytes = 0;
      uint32_t actualWidth = 0;
      uint32_t actualHeight = 0;
      Serial.printf("PROBE_BEGIN %ux%u xclk=%luMHz fb=%u free_psram=%lu\n",
                    width, height, static_cast<unsigned long>(xclkHz / 1000000UL),
                    target.fbCount, static_cast<unsigned long>(ESP.getFreePsram()));
      if (probe(target.frameSize, xclkHz, target.fbCount, elapsedMs, bytes,
                actualWidth, actualHeight)) {
        Serial.printf("PROBE_OK requested=%ux%u xclk=%luMHz fb=%u frame=%ux%u bytes=%lu elapsed=%lums\n",
                      width, height, static_cast<unsigned long>(xclkHz / 1000000UL),
                      target.fbCount, actualWidth, actualHeight,
                      static_cast<unsigned long>(bytes),
                      static_cast<unsigned long>(elapsedMs));
        ok = true;
        break;
      }
      delay(150);
    }
    if (!ok) {
      Serial.printf("PROBE_FAILED %ux%u fb=%u\n", width, height, target.fbCount);
    }
    delay(200);
  }
  Serial.println("PROBE_ALL_DONE");
}

void loop() {
  delay(1000);
}
