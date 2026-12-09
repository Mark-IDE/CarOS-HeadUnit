# 修改声明 / Modification Statement

本交付物「CarOS 智能车机」（包名 `com.caros.headunit`）是对
[NinebotDash](https://github.com/zyfzsi/NinebotDash)（作者 Fancy / zyfzsi，GPL-3.0-only）
的**非官方修改版本 / 衍生作品**，依 GPL-3.0 §5(a) 与上游 NOTICE §7(c)(4) 作出如下声明。

**修改日期：2026-12-07（v1.14.0 更新）**

## 一、本作品与原版的区别

| 部分 | 来源 | 说明 |
|---|---|---|
| `core/`（BLE 配对、加密、只读遥测） | 上游原样复用 | 仅作为协议库调用，未改动协议逻辑 |
| `renderer/`（26 套上游主题 + 基础设施，2.21 万行） | 上游复制 | 其中 25 套**未修改任何一行**；`AsukaTheme.kt` 与 `AndroidDashCanvas.kt` 的改动见下两行 |
| `renderer/generated/AsukaTheme.kt` | 上游复制 + **本作品修改** | v1.12.0：`asukaDrawPilot` 加了立绘层帧缓存（姿态不变时贴复用位图）。画面完全一致，只是省掉重复的矢量填充 |
| `renderer/AndroidDashCanvas.kt` | 上游复制 + **本作品修改** | v1.12.0：新增 `drawBitmapDirect()`，供上面的图层缓存贴回 |
| 「钛曜巨盘」（apex）主题 | **本作品自研重写** | v1.10.0 起，上游 `generated/ApexDialTheme.kt` 已删除，改由 `ui/dashboard/CarApexDial.kt`（532 行，仅用 `android.graphics`）绘制 |
| 全部界面（驾驶舱/车辆/音乐/天气/设置/仪表盘） | 本作品重写 | `com.caros.headunit`，Jetpack Compose，未使用原版 UI |
| `core/bms/`（8 种保护板协议驱动，5326 行） | 上游原样复制 | 未修改任何一行，只在其上加了 `CarBmsBridge` 做扫描/日志/状态转发 |
| 电池页与 BMS 桥接（v1.13.0） | **本作品原创** | `ble/CarBmsBridge.kt`、`ui/screens/BatteryScreen.kt`、`data/BmsPrefs.kt`；协议解析仍走上游驱动 |
| 声明式仪表盘包系统 | 本作品原创 | 与你提到的上游「主题」是两套独立机制 |
| 霓虹脉冲 / 熔岩核心 / 深空轨道（v1.11.0） | **本作品原创** | `ui/dashboard/carthemes/`，纯 `android.graphics` 绘制，与上游无代码关系 |
| 功率矩阵 / 功率台架 / 瓦特之眼（v1.14.0） | **本作品原创** | 同上目录，纯 `android.graphics` 绘制；构图参考公开的赛道仪表样式，未复制上游任何代码 |

## 二、明确的非官方身份

- 应用显示名称为「**CarOS 智能车机**」，**不是** `NinebotDash`；
- 包名为 `com.caros.headunit`，与上游 `com.zyfzsi.ninebotdash` **不同**，不会覆盖或冒充官方安装包；
- 应用图标为本作品自行生成，未使用上游图标与品牌素材；
- 本作品**与原作者无任何隶属、赞助、授权或背书关系**。

## 三、保留的署名

- 所有来自上游的源文件顶部**原样保留**版权头与 `SPDX-License-Identifier: GPL-3.0-only`；
- 上游 `LICENSE`（GPL-3.0 全文）与 `NOTICE`（含 §7 附加条款）随源码与 APK assets 一并分发；
- 主题画廊中保留每套社区主题的 `author` / `authorUrl` 署名。

## 四、授权

因仍包含 GPL-3.0 代码，**本作品整体按 GPL-3.0-only 授权**，并同样适用上游 NOTICE 中的 §7 附加条款。
其中 2.21 万行渲染器代码来自上游，非本作品原创；「钛曜巨盘」一套为仿照其视觉风格的自研实现，不包含上游源代码。

上表标注「本作品修改」的两个文件，改动处均有 `// CarOS 改动：` 注释说明，且只涉及渲染性能，
不改变任何主题的视觉输出（改动前后逐套渲染对比一致）。

## 五、第三方知识产权提示

`流萤·萨姆`（《崩坏：星穹铁道》，米哈游）、`明日香·贰号机`（《EVA》）等二次元主题为同人二创，
其角色与作品权利不因 GPL 授权而转移。**商用或公开发布前须移除或替换相关主题**，
详见上游 `NOTICE` 第 6 条。

`Ninebot` / `Segway` / `九号` / `ZEEHO` 为各自权利人商标，本作品仅将其用于互操作性描述。
