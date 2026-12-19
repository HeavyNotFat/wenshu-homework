#pragma once

#include <Arduino.h>

/**
 * @brief 启动 BLE NUS 服务，允许手机查询缓存和接收实时扫码事件。
 * @return BLE 协议栈和广播是否启动成功。
 */
bool scannerBluetoothBegin();

/** @brief 当前已连接的 BLE 客户端数量。 */
size_t scannerBluetoothPeerCount();

/**
 * @brief 停止 BLE 服务并释放协议栈运行时内存，供取景模式切换 WiFi 使用。
 * @return 是否执行了停止流程。
 */
bool scannerBluetoothStop();

/** 低帧率蓝牙画面参数；分辨率跟随扫码机设置的取景分辨率。 */
constexpr uint8_t kScannerBleViewQuality = 60;
constexpr uint32_t kScannerBleViewIntervalMs = 400;
constexpr uint16_t kScannerBleViewChunkBytes = 300;

/** @brief 记录手机发来的蓝牙画面启停请求，由主循环执行摄像头切换。 */
void scannerBluetoothRequestBleView(bool active);

/** @brief 请求主循环发送下一帧；手机确认收到完整帧后发送。 */
void scannerBluetoothRequestBleViewNext();

/** @brief 取走下一帧请求，保证一次只发送一帧。 */
bool scannerBluetoothTakeBleViewNextRequest();

/** @brief 手机是否已请求退出画面；用于在发送分块之间尽快中止。 */
bool scannerBluetoothBleViewStopRequested();

/**
 * @brief 取走待处理的蓝牙画面启停请求。
 * @param active 输出请求进入(true)或退出(false)画面。
 * @return 是否有待处理请求。
 */
bool scannerBluetoothTakeBleViewRequest(bool &active);

/**
 * @brief 标记主循环是否正在连续发送蓝牙画面。
 *
 * 发送期间蓝牙回调只接受画面 NEXT 和退出请求，避免命令应答和帧通知同时写 GATT。
 */
void scannerBluetoothSetBleViewStreaming(bool streaming);

/** @brief 发起蓝牙画面的手机是否仍在连接。 */
bool scannerBluetoothBleViewPeerConnected();

/**
 * @brief 把一行蓝牙画面 JSON 发给发起查看的手机，未发完的字节会继续重试。
 * @param line 不含换行符的 JSON。
 * @return 整行是否发送完成。
 */
bool scannerBluetoothSendBleViewJson(const String &line);
