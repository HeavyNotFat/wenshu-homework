# WenshuHardware ESP32-CAM 扫码机

## 当前模式

设备平时作为 BLE 扫码机使用：摄像头在本机识别二维码，扫描事件进入内存缓存；手机通过 BLE 连接后读取缓存并接收实时事件。手机端再解密二维码、记入当前班级和作业，并继续使用原有的云端同步。

除 WiFi 取景外，还支持低帧率蓝牙画面：手机在纯机器扫码页点“机器画面”，扫码机按当前取景分辨率切换摄像头、暂停二维码扫描，把软件 JPEG 分块通过 BLE 发给当前手机。BLE 连接不断开、不切换 WiFi；这是低帧率辅助画面，不是流畅视频。UXGA 1600x1200 不支持蓝牙画面，只能使用 WiFi 取景。

扫码和取景分辨率都可在手机设置页从 GC2145 的全部支持分辨率中选择，设置保存在 NVS。默认扫码 VGA 640x480，默认取景 QQVGA 160x120；可选范围从 96x96 到 1600x1200。

手机在设置页请求“视频取景”时，扫码机会暂停本地扫码和 BLE，启动自己的 WiFi 热点和 HTTP 取景页；退出取景后再重启 BLE 扫码。整个切换不重启设备，内存里的扫码缓存保留。

设备广播名由 MAC 地址后四位生成，例如 `WenShu-Scanner-XXXX`；取景热点名使用同一后缀，例如 `WenShu-CAM-XXXX`。

## 隐私配置

仓库不包含真实 WiFi 密码或取景热点密码。`include/app_config.h` 中只保留占位值，烧录前请在本地改成自己的配置，不要提交真实密码。

## 硬件

已确认：ESP32-D0WD-V3、4MB Flash、4MB PSRAM、GC2145 摄像头、USB 转串口 CH340（COM3）。GC2145 不支持硬件 JPEG；扫码由 quirc 在本地识别二维码，取景使用软件 JPEG。

分辨率表：

- 96x96、128x128、QQVGA 160x120、QCIF 176x144、HQVGA 240x176、240x240、QVGA 320x240、320x320、CIF 400x296、HVGA 480x320、VGA 640x480：XCLK 20MHz，PSRAM 双帧缓冲，抓取最新帧。
- SVGA 800x600、XGA 1024x768、HD 1280x720、SXGA 1280x1024、UXGA 1600x1200：XCLK 10MHz，PSRAM 单帧缓冲；UXGA 使用 6MHz。高分辨率与 BLE 同时工作时曾出现取帧超时，因此从 800x600 起降低 XCLK。
- RGB565 帧为大端字节序，手机端和扫码端都必须按高字节在前解释。扫码端先转换成亮度灰度，再原位复用帧内存交给 quirc，不额外分配灰度图。
- 事件缓存 512 条。
- 同一码连续出现在相邻帧中不重复计数，需要离开视野至少两帧才会再次触发。
- 摄像头必须在事件缓存和 quirc 之后初始化；切换分辨率前释放 quirc 工作区并释放旧帧缓冲，保证切回 UXGA 时仍有 3.84MB 连续 PSRAM。

`esp32cam_probe` 环境已实测全部 16 种帧大小都能初始化并抓帧；带 BLE 运行时 SVGA、XGA、HD、SXGA 以及低分辨率可保持 BLE 连接直接切换，UXGA 需要先让 BLE 让出内存。

默认扫码周期约 0.3 秒/帧（首次取景后约 0.8 秒/帧）；最高 UXGA 扫码约 2.9 秒/帧。识别结果依赖镜头焦距、二维码尺寸、光线和印刷对比度。

## BLE 协议

服务使用 Nordic UART Service：

- 服务 UUID：`6e400001-b5a3-f393-e0a9-e50e24dcca9e`
- 手机写入命令：`6e400002-b5a3-f393-e0a9-e50e24dcca9e`
- 设备通知数据：`6e400003-b5a3-f393-e0a9-e50e24dcca9e`

协议按行收发，每行一个 UTF-8 JSON。BLE 通知会在任意字节处分包，手机端必须自己拼接换行缓冲。

手机可发送的命令：

```text
STATUS
EVENTS <boot> <since> <limit>
PING
RES SCAN|VIEW <resolution>
MODE SCAN|VIEW FAST|MAX
PREVIEW
BLEVIEW START|STOP|NEXT
```

- `STATUS` 返回设备状态，其中 `scanRes`、`viewRes` 是当前分辨率 ID。
- `EVENTS` 返回指定启动批次中序号大于 `since` 的缓存事件，`limit` 最大为 20；`boot` 为 `-` 或与当前批次不一致时从头返回。
- `PING` 返回 `{"type":"pong"}`。
- `RES SCAN|VIEW <resolution>` 设置扫码或取景分辨率。分辨率 ID 为 `96X96`、`128X128`、`QQVGA`、`QCIF`、`HQVGA`、`240X240`、`QVGA`、`320X320`、`CIF`、`HVGA`、`VGA`、`SVGA`、`XGA`、`HD`、`SXGA`、`UXGA`。扫码分辨率改变后应答，再由主循环重建摄像头；除 UXGA 外 BLE 保持连接。取景分辨率在下次取景生效。
- `MODE SCAN|VIEW FAST|MAX` 仅用于兼容 3.2 及更早的 App：扫码 FAST 对应 VGA、MAX 对应 UXGA；取景 FAST 对应 QQVGA、MAX 对应 UXGA。
- `PREVIEW` 返回取景热点信息，随后扫码机停止 BLE、按当前取景分辨率重建摄像头、启动 WiFi 和取景页。取景结束后通过 HTTP `/stop` 或 90 秒无请求自动退出。
- `BLEVIEW START` 请求低帧率蓝牙画面：扫码机按当前取景分辨率切换摄像头、暂停二维码扫描、保持 BLE 连接，摄像头切换完成后返回 `bleview` 状态。每帧先发 `frame` 帧头，再依次发多个 `chunk` 分块；手机收到完整帧后发 `BLEVIEW NEXT` 才会发送下一帧。查看期间只处理 `NEXT` 和 `STOP`，避免帧和命令应答交错。UXGA 取景分辨率不支持蓝牙画面。
- `BLEVIEW NEXT` 确认上一帧已收齐，允许扫码机发送下一帧。一次只发送一帧，避免 BLE 通知队列堆积。
- `BLEVIEW STOP` 退出蓝牙画面并恢复扫码分辨率。手机断开或超过 10 分钟会自动退出。若当前扫码分辨率是 UXGA，退出时会短暂停 BLE 再恢复，App 自动重连。

分辨率应答示例：

```json
{"type":"res","scan":"XGA","view":"QQVGA"}
```

蓝牙画面启停应答示例（宽高跟随取景分辨率）：

```json
{"type":"bleview","active":true,"w":640,"h":480,"q":60,"intervalMs":400}
```

蓝牙画面帧头和分块示例（`data` 是 Base64 编码的 JPEG 片段，`crc` 覆盖完整 JPEG）：

```json
{"type":"frame","seq":7,"w":640,"h":480,"q":60,"bytes":14313,"chunks":48,"crc":1208390796}
{"type":"chunk","seq":7,"i":0,"data":"/9j/4AAQSkZJRg..."}
```

取景应答示例：

```json
{"type":"preview","ssid":"WenShu-CAM-XXXX","password":"CHANGE_ME_AP_PASSWORD","url":"http://192.168.4.1/","viewMode":"fast","viewRes":"QQVGA"}
```

状态示例：

```json
{"type":"status","protocol":"wenshu-scanner/1","deviceId":"AA:BB:CC:DD:EE:FF","boot":"A1B2C3D4","ready":true,"latestSeq":0,"oldestSeq":0,"cached":0,"capacity":512,"scanMode":"fast","viewMode":"fast","scanRes":"VGA","viewRes":"QQVGA","width":640,"height":480,"frames":19,"decoded":0,"captureUs":72000,"convertUs":140000,"decodeUs":159000,"cycleUs":372000,"freePsram":2825800,"freeHeap":58900}
```

缓存事件示例：

```json
{"type":"events","deviceId":"AA:BB:CC:DD:EE:FF","boot":"A1B2C3D4","latestSeq":9,"oldestSeq":1,"cached":9,"events":[{"seq":8,"ms":1200,"payload":"..."}],"more":true}
```

实时事件示例：

```json
{"type":"event","deviceId":"AA:BB:CC:DD:EE:FF","boot":"A1B2C3D4","seq":9,"ms":2300,"payload":"..."}
```

`boot` 每次上电随机生成，手机端用它区分扫码机重启。事件序号在本次启动内递增；扫码机重启后内存缓存清空，序号重新开始。多台手机可以同时连接同一台扫码机，实时事件会广播给所有已订阅的手机；缓存读取会按每个手机请求中的游标单独返回。

## 取景模式

取景使用扫码机自己的 WiFi 热点：

- 热点名 `WenShu-CAM` 加 MAC 后四位，例如 `WenShu-CAM-XXXX`。
- 密码来自 `include/app_config.h` 的 `AP_PASSWORD`；仓库默认是占位值，烧录前修改。
- 地址 `http://192.168.4.1/`。
- HTTP 接口：`/` 取景页、`/capture` 软件 JPEG 质量 100、`/stop` 退出取景。`/frame.bmp` 保留为无损 RGB565 诊断接口，但 Android Chrome/WebView 不支持 16 位 BMP，取景页不使用它。
- 取景分辨率使用设置页选择的 `viewRes`，默认 QQVGA 160x120。
- 取景期间扫码机停止 BLE 和二维码扫描，缓存内容保持在内存中；退出后按当前扫码分辨率恢复摄像头和 BLE。
- 当前扫码机最长保留取景状态 90 秒没有页面请求，随后自动退出。

取景性能：

- QQVGA 160x120、JPEG 100：页面预热后单次抓图约 0.1～0.2 秒。
- 320x240 及以上可逐档选择；UXGA 1600x1200、JPEG 100 实测单帧约 11 秒（随画面复杂度变化）。
- GC2145 没有硬件 JPEG，分辨率越高编码和传输越慢；最大分辨率保留为可选档。
- 无损 RGB565 BMP 每帧 3.84MB，实测约 14 秒；16 位 BMP 在 Android Chrome/WebView 上不能显示，因此只保留为诊断接口。
- 软件 JPEG 的调用栈远大于默认 4KB，HTTP 任务栈需要 16KB；全分辨率扫码解码把 loopTask 栈提高到 16KB。

## 手机端配套

蓝牙机器画面需要 App 3.5 与扫码机固件同步更新。Android 端在“设置 > 扫码机”里配对扫码机。扫码页按保存的 BLE 地址自动连接，再按“设备 ID + boot”的游标用 `EVENTS` 补传缓存；补传和实时事件都会记入当前班级和作业并触发云端同步。

扫码机设置页有“扫码分辨率”和“取景分辨率”两个下拉框，覆盖全部 16 种支持分辨率，默认扫码 640x480、取景 160x120。设置写入 NVS，断电后保持。切换扫码分辨率时大多数情况 BLE 不断开；UXGA 需要暂停 BLE 重建摄像头，App 会自动重连。连接意外中断时，扫码页和设置页都会自动重试。

作业项卡片主按钮固定为“手机扫码”，顶部“开始扫码”也固定使用手机扫码；卡片操作栏合并为一行，机器扫码入口收在最右侧的小菜单里，点击后才显示，未配对时直接引导到扫码机设置页。纯机器扫码页里有“机器画面”按钮，打开后按取景分辨率显示扫码机通过 BLE 分块回传的低帧率画面；每次显示完整帧才请求下一帧，查看时暂停机器扫码，关闭后自动恢复。手机离开扫码页后扫码机继续本地扫码并缓存；扫码页再次打开时自动补传。取景结束后回到扫码页会自动重连。

手机仍不增加后台常驻服务；离开扫码页会断开 BLE，扫码机保持本地扫码/缓存待机，回来自动重连。

## 稳定性与诊断

- 分辨率设置只在主循环写入 NVS，不在蓝牙回调任务里写 flash，降低 BLE 任务栈和存储阻塞风险。
- 除 UXGA 外，扫码分辨率切换不会停 BLE；UXGA 和取景切换会短暂断链，App 自动重连。
- 蓝牙连接参数使用较低 MTU（247）以节省连接缓冲；App 连接成功后请求高连接优先级。
- 启动串口日志会打印 `Reset reason`（如 `poweron`、`panic`、`brownout`、`task_wdt`），蓝牙连接/断开也会打印对端地址和 `reason=0x..`。如果仍出现死机或掉线，保留 USB 串口日志即可定位是崩溃、看门狗、欠压还是对端断开。
- 扫码机摄像头、BLE 和 WiFi 瞬时电流较大；测试时请使用稳定的 5V 电源和较短的数据线，避免用带限流的串口适配器 5V 直接供电导致 brownout 重启。

## 编译与烧录

工具链、框架和缓存都在 D 盘，`flash.cmd` 会设置路径：

- `PLATFORMIO_CORE_DIR=D:\PlatformIO`
- `PIP_CACHE_DIR=D:\pip-cache`
- `TEMP` / `TMP` 指向 `D:\PlatformIO\temp`

重新编译并烧录扫码固件：

```powershell
.\flash.cmd
```

只编译：

```powershell
pio run -e esp32cam
```

分辨率探测固件（会依次测试所有帧大小和 XCLK，不启动 BLE 和取景）：

```powershell
pio run -e esp32cam_probe -t upload
```

当前平台为 `espressif32@9.0.0`，Arduino 框架为 4.0.0。扫码模式不连路由器；`include/app_config.h` 中的 `WIFI_SSID` 只用于调试取景服务，`AP_PASSWORD` 用于取景热点。`wenshu_video.cpp` 中的 `WENSHU_PREVIEW_USE_STA` 正常构建必须保持 0。

## 串口调试

串口 COM3，115200。扫码机启动后会打印复位原因、设备 ID、boot、广播名称和可用堆。串口单字符命令：

- `s`：打印当前扫描状态 JSON。
- `t`：抓取一帧并测试软件 JPEG 编码。
- `d`：抓取一帧，以 `JPEG_BEGIN <长度>`、JPEG 字节和 `JPEG_END` 输出。
- `l`：切换闪光灯。
- `v`：不使用手机 BLE，直接请求进入取景模式，便于本机验证。
- `1` / `2`：把扫码分辨率切到 VGA / UXGA（兼容旧档位）。
- `3` / `4`：把取景分辨率切到 QQVGA / UXGA（兼容旧档位）。
- `n` / `m`：把扫码 / 取景分辨率按顺序切到下一档。
- `p`：打印全部支持的分辨率、XCLK 和帧缓冲数量。
- `w` / `W`：调试用开关蓝牙画面；没有手机连接时也会编码并打印帧大小，便于检查摄像头和 JPEG。
- `B` / `b`：调试用启动/停止 BLE。

扫码触发时串口会打印 `Scanner event: seq=... payload=...`，便于没有手机时先确认本机解码。

## 限制

- 事件缓存位于内存，设备断电后清空；缓存容量 512 条，超过后旧事件被覆盖。
- 扫码分辨率越高，单帧耗时越长；UXGA 约每 3 秒一帧。实物二维码的识别距离、角度、光线、焦距需要现场验证。此前固件还错误地按小端读取大端 RGB565 帧，导致灰度图和二维码识别异常；该字节序问题已修正。
- 首次进入取景后 WiFi 协议栈会保留约 20KB 内部 RAM，重复取景不再继续下降；退出后 BLE 仍能启动和连接。取景期间扫码机暂停 BLE。
- 扫码分辨率切换到 UXGA 时会暂时停止 BLE，手机端自动重连；其他分辨率保持连接。
- 蓝牙画面跟随取景分辨率，JPEG 质量 60，按完整帧确认后再发下一帧；分辨率越高，单帧越大、帧率越低，带宽远低于 WiFi，不能当作流畅视频。UXGA 只能使用 WiFi 取景。查看期间扫码机暂停二维码扫描，退出后恢复。若扫码分辨率是 UXGA，退出蓝牙画面会短暂断开 BLE 再重连。
- 手机 App 的相机扫码功能保持原样；作业项卡片主按钮固定为手机扫码，机器扫码收在卡片右侧小菜单里。

## 辅助固件与文件

- `src/main.cpp`：摄像头全分辨率热切换、扫码循环、取景切换、复位原因日志和串口自检。
- `src/wenshu_quality.*`：全分辨率表、NVS 迁移/持久化、旧 fast/max 兼容和切换请求。
- `src/wenshu_scanner.*`：RGB565 转灰度、quirc 解码、事件缓存、设备 ID 和状态 JSON。
- `src/wenshu_bluetooth.*`：BLE NUS 服务、RES/MODE/PREVIEW/BLEVIEW 命令解析、蓝牙画面分块发送、事件通知和 BLE 启停。
- `src/wenshu_video.*`：取景热点、HTTP 取景页、全分辨率 JPEG 输出和诊断 BMP。
- `lib/quirc/`：从上游引入的 quirc，在 ESP32 上改为优先使用 PSRAM 分配，并支持外部图像和切换分辨率前释放工作区。
- `src/app_httpd.cpp`、`include/camera_index.h`：原相机网页服务，当前扫码固件不启动；`setupLedFlash()` 仍由扫码固件调用。
- `include/board_config.h`：AI-Thinker ESP32-CAM 引脚定义。
- `src/main_max.cpp`、`tools/capture_maxres.py`：独立的最大分辨率抓拍固件和上位机脚本，可用 `.\flash.cmd esp32cam_max` 烧录。
- `src/probe_res.cpp`：独立分辨率探测固件，对应 `esp32cam_probe` 环境。
