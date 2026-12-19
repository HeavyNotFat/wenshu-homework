#pragma once

#include <Arduino.h>

/** @brief 取景模式热点名称。 */
String scannerVideoApSsid();

/** @brief 取景模式热点密码。 */
const char *scannerVideoApPassword();

/** @brief 手机通过 BLE 请求进入取景模式。 */
void scannerVideoRequestPreview();

/**
 * @brief 检查并取走待处理的取景请求；会留出时间让 BLE 应答发出。
 * @return 是否应立即停止 BLE 并启动取景。
 */
bool scannerVideoTakePreviewRequest();

/**
 * @brief 启动 WiFi 热点、HTTP 取景页和最高质量抓图接口。
 * @return 是否启动成功。
 */
bool scannerVideoStart();

/**
 * @brief 检查取景是否应结束，包括页面退出和长时间没有请求。
 * @return 是否应停止取景并恢复 BLE 扫码。
 */
bool scannerVideoTakeExitRequest();

/** @brief 停止 HTTP 服务和 WiFi 热点。 */
void scannerVideoStop();

/** @brief 当前是否正在取景。 */
bool scannerVideoRunning();
