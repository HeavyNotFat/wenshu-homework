#pragma once

#include <Arduino.h>
#include <sensor.h>

/** 可选摄像头分辨率及其采集参数。 */
struct ScannerResolution {
  const char *id;
  uint16_t width;
  uint16_t height;
  framesize_t frameSize;
  uint32_t xclk;
  uint8_t fbCount;
};

/** @brief 从 NVS 载入扫码/取景分辨率，并把 3.2 的 fast/max 档位迁移到新键。 */
void scannerQualityBegin();

/** @brief 支持的分辨率数量。 */
size_t scannerResolutionCount();

/**
 * @brief 按索引取分辨率。
 * @param index 索引，越界时返回默认扫码分辨率。
 */
const ScannerResolution &scannerResolutionAt(size_t index);

/**
 * @brief 按协议 ID 查分辨率，大小写不敏感。
 * @param id 例如 VGA、QQVGA、UXGA。
 * @return 找不到时返回 nullptr。
 */
const ScannerResolution *scannerFindResolution(const String &id);

/** @brief 当前扫码分辨率。 */
const ScannerResolution &scannerScanResolution();

/** @brief 当前取景分辨率。 */
const ScannerResolution &scannerViewResolution();

/** @brief 旧 App 使用的扫码 fast/max 字段，按当前分辨率推导。 */
const char *scannerScanLegacyModeName();

/** @brief 旧 App 使用的取景 fast/max 字段，按当前分辨率推导。 */
const char *scannerViewLegacyModeName();

/**
 * @brief 兼容旧 App 的 MODE SCAN FAST|MAX。
 * @param value fast 或 max，大小写不敏感。
 * @param valid 输出解析是否成功。
 * @return 分辨率是否发生变化。
 */
bool scannerSetScanLegacyMode(const String &value, bool &valid);

/**
 * @brief 兼容旧 App 的 MODE VIEW FAST|MAX。
 * @param value fast 或 max，大小写不敏感。
 * @param valid 输出解析是否成功。
 * @return 分辨率是否发生变化。
 */
bool scannerSetViewLegacyMode(const String &value, bool &valid);

/**
 * @brief 设置扫码分辨率。只在内存中修改并标记待保存，不在蓝牙任务里写 flash。
 * @param id 分辨率 ID。
 * @param valid 输出解析是否成功。
 * @return 分辨率是否发生变化。
 */
bool scannerSetScanResolution(const String &id, bool &valid);

/**
 * @brief 设置取景分辨率。只在内存中修改并标记待保存。
 * @param id 分辨率 ID。
 * @param valid 输出解析是否成功。
 * @return 分辨率是否发生变化。
 */
bool scannerSetViewResolution(const String &id, bool &valid);

/** @brief 请求主循环应用新的扫码分辨率，摄像头重建时保持 BLE 持续工作。 */
void scannerRequestScanResolutionApply();

/** @brief 取走待处理的扫码分辨率切换请求。 */
bool scannerTakeScanResolutionApplyRequest();

/** @brief 由主循环把修改过的分辨率写入 NVS，避免在蓝牙回调里占用栈和 flash。 */
void scannerPersistResolutionSettings();
