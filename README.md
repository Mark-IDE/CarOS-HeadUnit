# CarOS · 九号车机仪表盘

> [!IMPORTANT]
> ### 请横屏使用
> 应用已在清单里锁定 **`sensorLandscape`**：竖着拿也不会转成竖屏，打开就是横的（支持左右翻转）。
> 界面按车机横屏设计，最小 848×480，竖屏设备请横过来放。

原生 Android 车机应用（Kotlin + Jetpack Compose），**只复用 NinebotDash（上游开源项目）的 BLE 协议栈与仪表盘渲染层，界面全部自研**。

面向九号（Segway-Ninebot）电动车仪表屏场景，可运行在车机、平板或普通手机上横屏使用。

`v1.22.0` · `versionCode 32` · Kotlin 2.x · Compose · GPL-3.0

> **[⬇ 下载安装包 APK / 完整工程包](https://github.com/Mark-IDE/CarOS-HeadUnit/releases/latest)** · 调试签名，Android 8.0+

---

## 下载

两种包，按需取，都在 [Releases](https://github.com/Mark-IDE/CarOS-HeadUnit/releases/latest) 页面：

| 文件 | 大小 | 内容 |
|---|---|---|
| **CarOS-v1.22.0.apk** | 18.9 MB | **安装包**。调试签名，Android 8.0+，与官方 App 签名不同可共存，不覆盖安装 |
| **CarOS-v1.22.0-full-project.zip** | 30.7 MB | **完整工程**。全部源码 + 104 张界面预览图与动画预览 + 5 份文档 + 同版本 APK，解压后 `./gradlew assembleDebug` 直接可编译（已实测通过） |

只要代码、不要预览图和 APK 的话，`git clone` 本仓库即可，体积 1.3 MB。

## 启动动画

![启动动画](启动画面/启动动画-节奏预览.gif)

圆环在 **850ms** 内扫过 300°，字标在 240–780ms 之间浮现，主界面上屏后 300ms 淡出，任意位置轻触可跳过。

时长是被真机现象反推出来的：

| 版本 | 时长 | 发生了什么 |
|---|---|---|
| 1.21.1 | 1200ms | 圆环扫到一半钉住——主界面首次组合占住主线程，动画还在跑就被冻在半路 |
| 1.21.2 | 1200ms | 把每帧开销压到最低（字距脱离动画、进度改在绘制阶段读），**方向错了**：组合还是和动画重叠 |
| 1.21.3 | **300ms** | 换成"动画先播完，主界面再挂载"，组合落在静止画面上，不再卡；但 300ms 只是够跑完的下限，观感一闪而过 |
| 1.21.4 | **850ms** | 顺序理顺后不必再压缩，时长还回去，缓动同步换成 S 形（easeOut 在长时长下会"猛转一下然后不动"） |

启动页左右两栏同时兼作自检：左边四项真实检测（定位、蓝牙权限、网易云、通知使用权），右边是屏幕 / 系统 / 机型 / 密度。全部走系统 API，没有写死的演示值——`SplashProbeTest` 用「授权前判红、授权后必须判绿」来守住这一点。橙黄和红是分开的：没装网易云不算故障，本地音乐照样能放。

核心不变量只有一条：**主界面挂载必须晚于动画结束**。`MainActivity` 只读 `SplashTimeline.MOUNT_DELAY_MS`，改时长时挂载点自动跟随，两边不会错位。

## 多品牌支持到哪一步

![多品牌设备列表](品牌支持/设备列表-多品牌.png)

1.22.0 起，扫描页不再只认九号。八个品牌的广播名都能识别，按品牌着色，左边的竖条一眼看出是哪家。

| 品牌 | 支持度 | 能读什么 |
|---|---|---|
| 九号 Segway-Ninebot | **完整遥测** | 车速 / 功率 / 电量 / 电压 / 里程 / 胎压 / 档位，支持仪表投屏 |
| 极核 ZEEHO | **部分** | 内置 PXC 投屏协议（Wi-Fi 反连）；BLE 侧读不到整车遥测 |
| 小牛 / 爱玛 / 雅迪 / 绿源 / 台铃 / 首驱 | **仅识别** | 认出品牌、能连上；数据取决于设备是否暴露标准 GATT 服务 |

**为什么别的牌子读不到数据**：这些厂商的应用层协议都没有公开文档。车速电量要走私有帧格式、校验和握手时序，只能从官方 App 里逆出来。硬编一套「看起来能读」的解析比明说读不到更糟——你会照着假数据判断还能不能骑回家。

非九号设备点「探测」会走标准 GATT 试一遍：

- `0x180F` Battery → 电量百分比
- `0x180A` Device Information → 型号 / 序列号 / 固件 / 厂商
- `0x1816` Cycling Speed & Cadence → 车轮累计转数，两帧差换算车速

读得到就显示，读不到就写「未暴露标准 GATT 服务」。**不拿 0 冒充电量。**

加新品牌只要在 `VehicleBrandCatalog` 加一项（广播名正则 + 服务 UUID + 支持度 + 说明），有协议再写 driver；没有就停在「仅识别」。

## 现在能做什么

| 能力 | 状态 |
|---|---|
| BLE 连接九号车辆、实时遥测（速度 / 电量 / 里程 / 温度 / 档位） | ✅ 真机可用 |
| 自绘仪表盘渲染，9 套主题，支持 `.carosdash` 自定义包 | ✅ 真机可用 |
| 848×480 / 1024×600 等分辨率自适应，宽屏双列布局 | ✅ 可用 |
| 骑行记录、轨迹、功率曲线、电池明细 | ✅ 可用 |
| 启动动画（850ms 圆环扫过，S 形缓动，主界面上屏后淡出，可点击跳过，动画期间不弹权限框） | ✅ 可用 |
| 启动自检（定位 / 蓝牙权限 / 网易云 / 通知使用权，真实查询；并列屏幕 / 系统 / 机型 / 密度） | ✅ 可用 |
| 多品牌识别（九号 / 小牛 / 极核 / 爱玛 / 雅迪 / 绿源 / 台铃 / 首驱，按广播名匹配，品牌色区分） | ✅ 可用 |
| BLE 投屏指令（`0x23:0x71`）让仪表进入接收态 | ✅ 真机可用 |
| 视频帧投送到车机（H.264 + RTP/UDP，含 JPEG / KCP 协议层） | ⚠️ 协议栈完整，实机未打通 |

## 明确做不到的

这些不是"待优化"，是当前方案的边界，写在这里免得你白折腾：

- **读不出车机热点密码**。`0x23` 特征只接受 3 个子命令（读寄存器 / 写寄存器 / 投屏开关），协议里没有回传 SSID 或 passphrase 的通道。
- **没有 Wi-Fi 密码破解**。WPA2 需要网卡监听模式抓四次握手包，Android 不开放该能力。App 里做的是"按出厂值顺序试连"（`12345678` 等 12 个候选），赌的是密码没被改过。
- **换电电池 BMS 未解析**。`0x8900` 私有服务无公开文档，出厂态全 `FF`，需先完成握手才能读电量。

## 编译

需要 JDK 17 与 Android SDK 35：

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk

./gradlew assembleDebug          # 产物 app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # 100 个单元测试（app）+ 126（core）
```

没有 `local.properties` 也能构建，SDK 路径走环境变量即可。

## 工程结构

```
app/                            应用层
  src/main/java/com/caros/headunit/
    ui/screens/                 各页面（投屏设置页 CastScreen 为最大单文件）
    ui/cast/                    投屏子系统，8 个文件
      CastConfig.kt             目标屏规格与偏好持久化
      CastNetwork.kt            网络状态、热点扫描、心跳探测
      WifiDirectLink.kt         Wi-Fi Direct 建组（组长让给车机）
      H264Encoder.kt            MediaCodec 编码，AVCC → Annex-B
      NinebotCastSession.kt     三线程：渲染 / 网络 / 心跳
      DashKeys.kt               出厂口令候选表
      DashKeyProbe.kt           逐个试连
      AutoConnect.kt            一键连五步编排
    ui/                         Compose 主题、组件、ViewModel
    ble/                        BLE 桥接层
  src/main/assets/dashboards/   4 套内置仪表盘
core/                           上游 NinebotDash 核心（只读复用）
  ble/                          BLE 协议、特征读写、状态机
  stream/                       投屏协议全栈：RTP / JPEG / KCP / PXC
  render/                       仪表盘渲染引擎
```

`app` 依赖 `core`，反向没有依赖。

## 投屏链路

```
仪表盘渲染 (LegacyDashboard.renderFrame, 离屏 Bitmap)
    → MediaCodec H.264 (Surface 输入)
    → AVCC 转 Annex-B
    → NinebotPacketizer: 1380 字节 NAL 分片 + 20 字节心跳
    → UDP 5012 推流 / 5013 心跳
    → 车机 (默认 192.168.1.1)
```

同时在 BLE 侧下发 `0x23 / 0x71 / 0x01` 让仪表进入接收态——不发这条，画面推过去没人接。

848×480 是上游主题的原生坐标系，渲染 1:1 无缩放。

## 已知限制

- **投屏未在真机打通**：卡在网络层（热点密码未知 / Wi-Fi Direct 建组返回 `ERROR`），协议层代码完整但缺一次成功验证。
- **P2P 组长能力未验证**：部分固件不做 Group Owner，需实际设备确认。
- **`WifiNetworkSpecifier` 逐次试连**在部分 ROM 上会被系统退避限流。
- 7 寸 KCP 与极核 PXC 两种屏只实现了协议层，UI 未接。

## 许可

GPL-3.0，与上游 NinebotDash 一致。修改说明见 [`NOTICE-CarOS-修改声明.md`](NOTICE-CarOS-修改声明.md)。

本项目仅供个人车辆自用与学习研究，与九号公司无关，未获其授权或背书。请勿用于商业用途或他人车辆。
