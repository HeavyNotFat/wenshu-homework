#pragma once

// 仅调试取景服务（WENSHU_PREVIEW_USE_STA=1）时连接路由器 WiFi。
// 仓库只保留占位值，烧录前改成自己的网络信息。
#define WIFI_SSID "YOUR_WIFI_SSID"
#define WIFI_PASSWORD "YOUR_WIFI_PASSWORD"

// 取景热点名由 MAC 后四位自动生成；热点密码必须为 8-63 个字符。
#define AP_SSID "ESP32-CAM-Wenshu"
#define AP_PASSWORD "CHANGE_ME_AP_PASSWORD"

#define HOSTNAME "esp32cam"
