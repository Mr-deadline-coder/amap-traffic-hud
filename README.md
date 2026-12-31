# AmapTrafficHUD（高德红绿灯 HUD 悬浮窗）

一个轻量、纯净、完全开源的 Android 车机红绿灯倒计时与行车信息悬浮窗组件。

基于高德地图车机版（AMap Auto）公开的标准 Android 广播协议 `AUTONAVI_STANDARD_BROADCAST_SEND`，**零广告、零 VIP 付费墙、无需联网、无需 Root**，适用于各类安卓车机（Android 8.0–14 / API 26–34，如高通 8155 / 8295 车机）。

---

## 核心特性

- **红绿灯读秒悬浮胶囊**：支持红/绿/黄灯倒计时、主副双方向灯（如直行 + 左转）、等灯轮数提示；无红绿灯时自动回退显示当前转向箭头与路段剩余距离。
- **道路、车道与电子眼提醒**：显示当前道路名、下一路段距离、车速、限速圆标（超速自动变红提醒）、电子眼距离及推荐车道箭头（`KEY_TYPE = 13012`）。
- **车机友好交互**：
  - 悬浮窗自由拖拽并记忆坐标
  - 支持缩放比例（80%–150%）、不透明度调节（40%–100%）
  - 支持**行车锁定位置**（防误触拖动）、**无广播自动隐藏**、**开机自启**
- **内置驻车模拟演示**：点击「模拟演示」即可在车内驻车时预览红绿灯切换、限速和车道效果，方便调整位置与大小。
- **实时广播调试监视器（Debug）**：展示高德发出的 `KEY_TYPE` 与字段摘要，支持一键复制，方便适配不同车机版本。

---

## 支持的高德标准广播协议

监听 Action：`AUTONAVI_STANDARD_BROADCAST_SEND`

| `KEY_TYPE` | 用途 | 解析字段 |
|---|---|---|
| `10001` | 导航/巡航引导信息 | `CUR_ROAD_NAME`, `NEXT_ROAD_NAME`, `CUR_SPEED`, `LIMITED_SPEED`, `ICON`/`NEW_ICON`, `SEG_REMAIN_DIS`, `CAMERA_DIST`, `CAMERA_SPEED`, `TRAFFIC_LIGHT_NUM`, `EXTRA_TRAFFIC_LIGHT` 等 |
| `10019` | 导航/巡航状态与昼夜切换 | `EXTRA_STATE`（8/10 开启，9/11/12 退出，16/17 昼夜） |
| `13012` | 车道引导 | `EXTRA_DRIVE_WAY` JSON 车道数组 |
| 扩展字段 | 红绿灯 JSON / 扁平字段 | 自动兼容 `EXTRA_TRAFFIC_LIGHT`、`TRAFFIC_LIGHT_INFO`、`TRAFFIC_LIGHT_STATUS` + `TRAFFIC_LIGHT_COUNTDOWN` |

> **说明**：需搭配发送标准广播的**公版高德地图车机版**使用。部分车企深度定制导航（仅走内部 IPC 给仪表盘）可能不对外发送 `AUTONAVI_STANDARD_BROADCAST_SEND`，可通过本应用内置的「实时高德广播监视器」快速验证。

---

## 编译与安装

### 方式 1：GitHub Actions 自动云编译（推荐，本地无需装 Android Studio）

1. 将本项目推送到你的 GitHub 仓库（`main` 分支）。
2. 打开仓库的 **Actions → Build Android APK**，等待约 2 分钟即可在 Artifacts 中直接下载编译好的 `app-debug.apk` 与 `app-release.apk`。
3. 如需在云端编译时自定义包名（`applicationId`），点击 **Run workflow** 并填写 `app_id` 参数即可。

### 方式 2：本地 Android Studio / Gradle 编译

```bash
# 默认包名编译
gradle assembleRelease

# 自定义包名编译
gradle assembleRelease -PAPP_ID=com.example.myhud
```

### 车机 ADB 安装与悬浮窗授权

部分车机隐藏了系统悬浮窗设置入口，推荐通过 ADB 一键安装并授权：

```bash
adb install -r app-release.apk
adb shell appops set io.github.amaptraffichud SYSTEM_ALERT_WINDOW allow
adb shell dumpsys deviceidle whitelist +io.github.amaptraffichud
```

*(如使用了自定义 `APP_ID`，请将命令中的 `io.github.amaptraffichud` 替换为你的实际包名。)*

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎 Fork、提 Issue 和 PR 补充更多高德车机版广播字段适配。
