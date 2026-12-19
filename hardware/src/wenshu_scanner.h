#pragma once

#include <Arduino.h>
#include <stddef.h>
#include <stdint.h>

#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"

struct quirc;
struct quirc_data;

struct WenshuScanEvent {
  uint32_t seq;
  uint32_t ms;
  uint16_t len;
  char payload[192];
};

class WenshuScanner {
 public:
  static constexpr size_t kEventCapacity = 512;
  static constexpr size_t kMaxPayload = sizeof(WenshuScanEvent::payload) - 1;
  static constexpr uint8_t kPresenceFrames = 2;
  static constexpr size_t kMaxEventsPerResponse = 20;

  using EventListener = void (*)(const WenshuScanEvent &);

  /**
   * @brief 初始化二维码解码器、事件缓存和设备身份。
   * @return 所需内存和 quirc 对象是否全部创建成功。
   */
  bool begin();

  /** @brief 抓取一帧并识别二维码，结果写入本机缓存。 */
  void poll();

  /** @brief 释放 quirc 工作区，供切换摄像头分辨率前腾出连续 PSRAM。 */
  void releaseFrame();

  /**
   * @brief 设置新扫码事件回调。
   * @param listener 事件写入缓存后调用；在扫描任务上下文中执行。
   */
  void setEventListener(EventListener listener);

  /** @brief 当前设备状态 JSON。 */
  String statusJson();

  /**
   * @brief 读取扫码事件。
   * @param boot 客户端上次记录的启动 ID；不匹配时从头返回缓存。
   * @param since 客户端已处理的最大事件序号。
   * @param limit 本次最多返回的事件数。
   * @param more 输出是否还有未返回的事件。
   * @return 包含事件数组和游标信息的 JSON。
   */
  String eventsJson(const String &boot, uint32_t since, size_t limit, bool &more);

  /** @brief 实时扫码事件的单行 JSON，供蓝牙推送。 */
  String eventNotificationJson(const WenshuScanEvent &event) const;

  /** @brief 设备 MAC 字符串。 */
  const char *deviceId() const { return deviceId_; }

  /** @brief 本次启动 ID，设备重启后变化。 */
  const char *bootId() const { return bootId_; }

 private:
  struct SeenEntry {
    uint32_t hash;
    uint32_t lastSeenFrame;
  };

  static void *allocateLarge(size_t bytes);
  static uint32_t hashPayload(const uint8_t *data, size_t len);
  static void appendJsonEscaped(String &out, const char *data, size_t len);

  bool shouldEmit(uint32_t hash);
  void recordEvent(const uint8_t *payload, size_t len, uint32_t now);
  uint32_t oldestSequenceLocked() const;

  bool ready_ = false;
  SemaphoreHandle_t mutex_ = nullptr;
  WenshuScanEvent *events_ = nullptr;
  quirc *quirc_ = nullptr;
  quirc_data *decodeData_ = nullptr;

  char deviceId_[18] = {};
  char bootId_[9] = {};
  uint32_t nextSeq_ = 1;
  uint32_t latestSeq_ = 0;
  size_t eventHead_ = 0;
  size_t eventCount_ = 0;

  int decodeWidth_ = 0;
  int decodeHeight_ = 0;
  uint32_t frameId_ = 0;
  uint32_t frameCount_ = 0;
  uint32_t decodedCount_ = 0;
  uint32_t lastPollMs_ = 0;
  uint32_t lastFrameMs_ = 0;
  uint32_t lastCaptureUs_ = 0;
  uint32_t lastConvertUs_ = 0;
  uint32_t lastDecodeUs_ = 0;
  uint32_t lastCycleUs_ = 0;
  SeenEntry seen_[32] = {};

  EventListener listener_ = nullptr;
};

extern WenshuScanner scanner;
