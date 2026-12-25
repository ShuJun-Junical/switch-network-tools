# Switch 2 网络检查工具

轻量的 Android 原生小工具，使用 Kotlin + Jetpack Compose + Material 3（支持 Dynamic Color），单模块扁平结构。包含两个核心功能：

1. **DNS 下载测速**：以 Switch 2 `p01` 下载端点优先，逐个 DNS 实测 Nintendo 下载速度、TTFB 和解析耗时，并给出首选/备用 DNS 推荐。
2. **Wi-Fi 频段/信道检查**：展示当前频段、信道、频率、Wi-Fi 代数、协商速率、信号强度和默认 DNS；按 Switch 2 版本切换兼容性判断，手动扫描周围 Wi-Fi，并统计 5 GHz `36/40/44/48` 的空闲程度。

不 Root、不修改系统 DNS、不使用 VPN/代理；除 Nintendo 测速请求外只进行 DNS 查询，没有统计/上报。

## 构建与安装

要求：JDK 17+、Android SDK Platform 35、Build-Tools 35。

```bash
# 在项目根目录
./gradlew assembleDebug

# 产物
app/build/outputs/apk/debug/app-debug.apk

# 手机开启 USB 调试后安装
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

也可以直接用 Android Studio 打开根目录，等待 Gradle Sync 后运行 `app`。应用最低 Android 8.0（API 26），targetSdk 35。

## 文件结构

```text
app/src/main/java/com/switch2/networktools/
├── MainActivity.kt                 # Scaffold + TopAppBar + NavigationBar，两个底部 Tab
├── model/
│   ├── DnsServer.kt                # DNS 服务器纯数据
│   ├── BenchResult.kt              # 结果、端点、ATUM、推荐等纯数据
│   ├── WifiStatus.kt               # 当前 Wi-Fi 状态
│   ├── ScannedWifi.kt              # 扫描到的 Wi-Fi
│   ├── BenchRanking.kt             # 排序 / 取消标记 / 首选备用（纯规则）
│   ├── WifiChannels.kt             # 信道换算、SSID 聚合、空闲信道（纯规则）
│   └── SwitchRegion.kt             # 版本枚举 + 信道兼容性矩阵
├── data/
│   ├── DnsPresets.kt               # 23 个内置 DNS、默认 DNS 置顶/去重、自定义 DNS 存取
│   ├── DnsResolver.kt              # DatagramSocket 手写 RFC 1035 UDP 53 A 查询
│   ├── SpeedTester.kt              # 预检、ATUM 探测、限时流式下载
│   └── WifiInspector.kt            # 仅平台边界：读 WifiInfo、单次扫描
└── ui/
    ├── Theme.kt                    # Material 3 + Dynamic Color
    ├── MainViewModel.kt            # StateFlow：测速进度、取消、DNS/扫描状态
    ├── DnsBenchScreen.kt           # DNS 测速页
    └── WifiScanScreen.kt           # Wi-Fi 检查页
```

依赖只有 AndroidX、Compose Material 3、Kotlin Coroutines、OkHttp 和测试用 JUnit；没有 Hilt、Room 或多模块架构。

分层约定：`data/` 只做平台与网络 I/O，`model/` 只放纯数据与纯规则（可单测、不碰 Android 运行时），`ui/` 只做状态与渲染。

### 关于两处“手写”的取舍

- `DnsResolver` 手写 UDP 查询是需求前提：`android.net.DnsResolver` 只能使用系统当前网络配置的解析器，无法指定“向 223.5.5.5 发查询”，而这个功能的核心正是逐个 DNS 实测。
- `DnsPresets.isValidIpv4` 未改用 `InetAddresses`，因为它属于 Guava（引入整个依赖为 6 行校验不值当）。
- 测速 client 使用自定义 `TrustManager` 处理任天堂私有 CA，但**不覆盖** `hostnameVerifier`，保留 OkHttp 自带的主机名校验；请求 host 硬锁 `*.nintendo.net`、关闭重定向。

## DNS 下载测速

- **端点与预检**：启动测速时先用 `HEAD` 预检 `https://ctest-dl.p01.lp1.ctest.srv.nintendo.net/30m`；不可达才回退到 `https://ctest-dl-lp1.cdn.nintendo.net/30m`。
- **请求头**：所有 Nintendo 请求固定携带 `User-Agent: NintendoSwitch/1.0`。
- **ATUM 探测**：同一轮测速中解析 `atum.p01.lp1.d4c.srv.nintendo.net`，记录 DNS 耗时与 HTTPS/TLS 握手耗时（OkHttp `EventListener`）。ATUM 返回 HTTP 403 是正常的，TLS 握手成功即可。
- **请求级 DNS**：每个 DNS 先用 `DatagramSocket` 向 UDP 53 发送 A 查询；再用 OkHttp 自定义 `Dns` 强制连接到解析出的 IP。URL host、TLS SNI 与 Host 头仍保持目标域名。
- **自定义 TLS 信任**：Nintendo 测速节点使用私有 CA；测速专用 OkHttpClient 配置自定义 `SSLSocketFactory` / `TrustManager`。主机名校验保持开启、重定向关闭、URL host 限制为 `*.nintendo.net`。该客户端只用于测速，不用于其他请求。
- **串行限时**：默认 6 秒/节点（界面可调 3–15 秒）；计时包含连接、TLS 与下载，DNS 解析另计并最长等待 3 秒。流式读取并统计 `MB/s`、`Mbps`、`TTFB(ms)`。速度按十进制显示：1 MB = 1,000,000 bytes。
- **停止**：进行中时，主按钮和顶部 AppBar 都可停止当前 DNS 查询或下载；停止后只保留已开始测试的节点结果。
- **默认 DNS 对照**：通过 `ConnectivityManager.getLinkProperties()` 读取当前 Wi-Fi DNS，排到列表最前并标记“本机默认”；与内置/自定义项重复时只保留一条。
- **相同 IP 复用**：多个 DNS 解析出同一 IP 时，默认只下载一次并复用速度/TTFB，仍分别测量 DNS 解析耗时，标记“复用”。可在界面关闭该开关。
- **排序与推荐**：测完按下载速度降序；推荐从包含本机默认 DNS 的有效结果中选出最快且属于不同 `/24` 网段的两个地址，并支持一键复制“首选 + 备用”。
- **VPN 提示**：`NetworkCapabilities.hasTransport(TRANSPORT_VPN)` 为真时在页面顶部显示警示条。VPN/TUN 开启时，UDP 查询与下载也可能经过代理，结果不能代表真实直连速度。
- **内置列表**：23 个（国内 7、日韩港澳台 9、国际 7）；自定义 DNS 仅接受 IPv4，保存在 `SharedPreferences`。

### 已知限制

- 部分网络/路由器会拦截 UDP 53，导致某些 DNS 解析超时、被劫持或返回 SERVFAIL；这是 DNS 本身的网络问题，应用会逐项显示失败原因。
- HTTP 超时、系统代理行为、运营商透明代理都会影响测速结果；测速不能替代在 Switch 2 上实际测试。
- 30m 文件实际为 31,457,280 bytes；如果带宽很高，文件下载完会提前结束该节点。

## Wi-Fi 频段/信道检查

### 当前 Wi-Fi（无需定位权限）

从 `WifiInfo` 读取并展示：频段（2.4/5/6 GHz）、信道号与频率、Wi-Fi 代数（系统提供时为 Wi-Fi 4/5/6/7）、协商链路速率、信号强度、默认 DNS。使用 `NetworkCapabilities.getTransportInfo()` 获取 `WifiInfo`，不读取当前网络的 SSID/BSSID。

Wi-Fi 代数依赖 Android 11+ 的 `WifiInfo.getWifiStandard()`；Android 8–10 或驱动不提供时显示“系统未提供”。协商速率是链路速率，不等于实际吞吐。

### 按需扫描与权限

- 初次进入页面**不申请任何权限**，也不主动扫描。
- 点击“扫描周围 Wi-Fi”后才：
  1. 检查系统定位开关，关闭则弹出引导对话框并可跳到系统定位设置；
  2. 申请权限：Android 12 及以下申请 `ACCESS_FINE_LOCATION`；Android 13+ 同时申请 `NEARBY_WIFI_DEVICES` 与 `ACCESS_FINE_LOCATION`。实测某些 Android 13+ 系统只授予“附近的设备”仍会让 `startScan()` 返回 false，因此两者一起申请最稳妥；
  3. 调用一次 `WifiManager.startScan()`，用 `SCAN_RESULTS_AVAILABLE_ACTION` 广播等待结果（最长 10 秒），**没有轮询**。
- 受 Android 9+ 扫描节流影响，`startScan()` 可能返回 false 或只返回缓存结果；界面会明确提示并保留已有结果，稍后手动重试即可。
- 扫描结果按 **SSID 聚合**：同一名称的 2.4/5/6 GHz 多个 BSS 放在一张卡里，逐行展示频段、主信道、频率、频宽（20/40/80/160/80+80/320 MHz，取决于驱动）、信号强度、Wi-Fi 代数与兼容性标签；当前手机关联的那条链路标记“已连接”。隐藏网络按 BSSID 分开，避免误合并。

### 当前信道会变吗？

- 手机同一时刻只关联 **一个 BSS**，所以“当前连接的 Wi-Fi”只有一个频段和一个主信道；路由器切换信道（自动选信道、DFS 雷达避让）、Band Steering 或漫游都会让它变化。
- 应用在进入 Wi-Fi 页、网络可用性/链路属性变化时会重新读取，不是启动时缓存的固定值。
- 多频同名 SSID 实际是多个 BSS，Android 不扫描就只知道已关联的那一个；其余频段只有手动扫描后才会出现在列表里，并按 SSID 合并展示。

### 信道兼容性与数据说明

应用内置两个下拉框：**设备**（Switch 2 / Switch（上代），上代含 OLED、Lite）与**销售版本**（美版、澳版、日版、欧版/英版、港版、台版、韩版、新加坡版），选择会保存并在下次打开时恢复。矩阵表随设备与版本联动：

| 频段 / 信道 | 美/澳 | 日 | 欧/英 | 港台韩新 |
| --- | --- | --- | --- | --- |
| 2.4 GHz | ✓ | ✓ | ✓ | ✓ |
| 5G 36–48 | ✓ | ✓ | ✓ | ✓ |
| 5G 52–64（DFS） | △ | △ | △ | △ |
| 5G 100–140（DFS） | △ | △ | △ | △ |
| 5G 144（DFS） | △ | ✕ | ✕ | ✕ |
| 5G 149–165 | ✓ | ✕ | ✕ | ✕ |
| 6 GHz | ✕ | ✕ | ✕ | ✕ |

上表为 **Switch 2**；切换到 **Switch（上代）** 后，非美/澳版只保留 2.4 GHz 与 5G 36–48，美/澳版与 Switch 2 相同。

✓ 支持；△ 支持但属 DFS（可能需要雷达检测）；✕ 不支持。

**重要说明**：任天堂官方只公开频段与无线标准（Switch 2：2.4/5 GHz、802.11ax；上代 Switch：2.4/5 GHz、802.11ac），没有发布按销售地区/型号划分的逐信道白名单。上表是依据官方频段/认证资料、地区 5 GHz 信道规划和公开实机反馈的归纳，不是任天堂官方列表；港/台/韩/新为保守汇总，具体批次、固件和路由器地区设置可能改变结果，请以实机搜索为准。页面里的“数据说明”也展示了同样的来源与口径。

已核对资料：

- [Nintendo Support — Compatible Wireless Modes and Wireless Security Types（KA 498）](https://en-americas-support.nintendo.com/app/answers/detail/a_id/498/p/1095)：Switch 2 为 2.4/5 GHz、802.11a/b/g/n/ac/ax；上代 Switch 为 2.4/5 GHz、802.11b/g/n/ac；两者均无 6 GHz。
- [Nintendo Switch 2 Important Information（欧洲版 PDF）](https://www.nintendo.com/eu/media/downloads/support_1/nintendoswitch2/NSwitch2_ImportantInformation_EUR.pdf)：2.4 GHz `2412–2472 MHz`；5 GHz `5180–5250`、`5250–5320`、`5500–5700 MHz`。
- [Nintendo Support（日本）— 无线连接](https://support.nintendo.com/jp/switch2/play/use/internet/wireless/index.html)：支持规格与故障排查，可用频段/信道由无线接入点决定。
- [Nintendo Support — Wireless Regulatory Info for U.S.A. and Canada](https://en-americas-support.nintendo.com/app/answers/detail/a_id/22269/p/1095)：`5150–5350 MHz` 限室内使用。
- [Nintendo Switch 2 功能与规格（日本）](https://www.nintendo.com/jp/hardware/switch2/specs/index.html)：无线 LAN 为 Wi-Fi 6（802.11ax），无 6 GHz 频段。

任何版本遇到信道兼容问题时，最稳妥的做法都是把路由器 5 GHz 固定到 `36–48`，并使用 WPA2/WPA3 AES 加密。

## 已验证

- `./gradlew assembleDebug`：通过，生成 `app/build/outputs/apk/debug/app-debug.apk`（约 10 MB）。
- `./gradlew testDebugUnitTest`：20 个核心逻辑测试通过（RFC 1035 查询/应答解析、NXDOMAIN、内置 DNS 数量/地址、默认 DNS 置顶去重、IPv4 校验、设备/版本兼容性、新加坡版分组、多频 SSID 聚合、隐藏网络分行、信道计算、空闲信道统计、结果排序、取消标记、首选/备用推荐与 MB/s 派生）。
- Android 模拟器（Android 17 / API 37，`Medium_Phone`）冒烟测试：应用启动、两个 Tab、信息卡与矩阵、数据说明对话框、设备与版本切换（含新加坡版）及重启后恢复、手动扫描权限流程、SSID 聚合结果与“已连接”标记、DNS 预检、ATUM TLS 探测、真实串行下载、相同 IP 复用、停止、推荐与剪贴板复制均正常。

## 测试命令

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```
