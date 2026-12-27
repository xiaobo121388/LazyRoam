<p align="center">
  <img src="docs/images/icon.svg" width="84" height="84" alt="LazyRoam">
</p>

<h1 align="center">LazyRoam · 乐躺</h1>

<p align="center"><strong>Stay Relaxed. Roam Anywhere.</strong></p>

<p align="center">
  <strong>简体中文</strong> · <a href="README.en.md">English</a> · <a href="https://github.com/xiaobo121388/LazyRoam/releases/latest">最新版本</a> · <a href="docs/GUIDE.md">使用指南</a> · <a href="docs/BUILDING.md">构建说明</a>
</p>

**乐躺是一款轻量的 Android 模拟定位工具。** 在自己的测试设备上选一个坐标、沿 GPX 路线回放，或用摇杆实时控制方向和速度。运动计算和离线检索由 Rust 完成，界面使用 Kotlin 原生 Views。无需账号或地图密钥。

<p align="center">
  <img src="docs/images/location.png" width="30%" alt="定点模拟与离线街道地图">
  <img src="docs/images/night.png" width="30%" alt="深色模式中的公园环线路线编辑器">
  <img src="docs/images/joystick.png" width="30%" alt="向东移动的锁定摇杆和速度面板">
</p>

<p align="center"><sub>定点 · 路线编辑 · 摇杆移动锁定　｜　截图使用可选的上海街道包，地图数据 © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap 贡献者</a></sub></p>

## 下载

适用于 **Android 10 及以上**。大多数新款手机请选择 ARM64 版。两个安装包均已签名，支持与原签名一致的「乐躺」覆盖升级。

| v1.0.2 | 适用场景 |
| --- | --- |
| **[下载手机 APK · 2.63 MB](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/LazyRoam-v1.0.2.apk)** | ARM64 手机或平板 |
| [下载 x86_64 APK · 2.67 MB](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/LazyRoam-v1.0.2-x86_64.apk) | x86_64 Android 模拟器 |
| [公园环线 GPX](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/park-loop.gpx) | 6 个节点，约 317 米，可直接导入 |
| [完整源码](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/LazyRoam-v1.0.2-source.zip) · [SHA-256 校验清单](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/SHA256SUMS.txt) | 自行构建或核对下载文件 |

**从 v1.0.1 升级**　请先手动下载上方同架构的 APK，直接覆盖安装一次。从 v1.0.2 起，乐躺每次启动或从后台回到前台时都会检查 GitHub 最新正式版。只有发现新版才会弹窗。点 **稍后再说** 可关闭本次提示，也可以在 **菜单 → 关于乐躺 → 检查更新** 中随时重查。

## 第一次使用

1. 打开乐躺，进入 **菜单 → 权限与启动引导**，开启系统定位并允许使用期间访问位置。
2. 打开系统 **开发者选项 → 选择模拟位置信息应用**，选择 **乐躺**。非中文系统中应用名显示为 **LazyRoam**。
3. 回到地图，点选位置，选择 **定点 → 开始模拟**。想试路线回放，可从 **菜单 → GPX 文件 → 导入 GPX** 打开上面的公园环线，再点 **开始回放**。
4. 测试结束后，在应用或运行通知中点 **停止模拟**。暂停或松开摇杆仍会保留模拟位置。

> Android 会为模拟位置加上系统标记，设备上的其他应用可能接收、忽略或缓存这些位置。请在已获授权的设备上测试。若进程被强制结束，请保持乐躺的模拟位置授权并重新打开应用，让它清理上一次的测试定位。

## 三种模拟方式

| 模式 | 可以做什么 |
| --- | --- |
| **定点** | 点地图、搜索城市或输入「纬度，经度」。支持 WGS84、GCJ-02 和 BD-09 输入，内部与 GPX 统一使用 WGS84。 |
| **路线** | 手绘路线、拖动节点，或导入 GPX 航点、路线和分段轨迹。支持调速、暂停、循环和导出。节点之间直接插值，不自动沿道路规划。 |
| **摇杆** | 推动控制方向和速度，默认松手即停。开启 **移动锁定** 后，松手仍按原方向和力度移动。点中心停住，再次推杆可转向。 |

**移动锁定** 支持应用内与[悬浮摇杆](docs/images/overlay-lock.png)同步控制。隐藏悬浮窗或切到后台后仍会移动。展开通知可直接解除锁定，停止模拟会重置锁定。悬浮窗和通知授权均可选。

## 地图与隐私

- 首次安装即可离线浏览概览地图、搜索 1,251 个城市、输入坐标和回放路线。
- 在 **离线地图** 中按需下载 34 个地区的街道包或地点搜索包。两种文件可分别安装，也可从本地导入。地图数据由 [Mapsforge](https://download.mapsforge.org/) 提供。
- 收藏、分组、历史和搜索词保存在设备上。地图下载和地图更新检查会访问地图源。应用版本检查只向 GitHub 查询公开发布信息，不上传位置或轨迹。断网不影响本地使用。
- 发现新版后，由你选择是否打开下载链接。乐躺不会静默下载或安装 APK，没有广告、分析 SDK 或账号同步。
- [详细操作和常见问题](docs/GUIDE.md)涵盖坐标、GPX 导出字段、恢复定位和数据迁移。

## 开发与验证

在已配置 Android SDK 37、NDK 28.2.13676358、JDK 17、Rust、cargo-ndk 和 Python 的 Windows 环境中运行以下命令。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\build.ps1 -Abi arm64-v8a -Check
```

[构建指南](docs/BUILDING.md)说明完整工具链、签名与打包过程。[验证报告](TEST_REPORT.md)记录自动化测试、Android 10 和 Android 17 模拟器验证及尚未覆盖的场景。反馈问题时请附系统版本、设备架构和复现步骤，隐去个人坐标和轨迹。

## 许可与致谢

Copyright © 2026 LazyRoam contributors. 项目原创代码按 [GNU GPL 第 3 版](LICENSE)（`GPL-3.0-only`）发布，不提供任何担保。

使用场景参考 [GoGoGo](https://github.com/ZCShou/GoGoGo)，代码独立实现。内置概览由 [Natural Earth](https://www.naturalearthdata.com/) 数据生成。街道与地点数据 © [OpenStreetMap 贡献者](https://www.openstreetmap.org/copyright)，适用 ODbL 1.0。各项依赖和数据保留原许可，详见[第三方声明](NOTICE.md)。
