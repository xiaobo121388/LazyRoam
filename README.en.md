<p align="center">
  <img src="docs/images/icon.svg" width="84" height="84" alt="LazyRoam">
</p>

<h1 align="center">LazyRoam · 乐躺</h1>

<p align="center"><strong>Stay Relaxed. Roam Anywhere.</strong></p>

<p align="center">
  <a href="README.md">简体中文</a> · <strong>English</strong> · <a href="https://github.com/xiaobo121388/LazyRoam/releases/latest">Latest release</a> · <a href="LICENSE">GPLv3</a>
</p>

**LazyRoam is a small Android mock location tool for testing on devices you control.** Pin a location, replay a GPX track, or use a joystick to change direction and speed. The Rust core handles motion and offline search. The Android UI uses native Kotlin Views and currently displays its controls in Simplified Chinese.

<p align="center">
  <img src="docs/images/location.png" width="30%" alt="Fixed location on an offline street map">
  <img src="docs/images/night.png" width="30%" alt="Dark route editor with a six-point loop">
  <img src="docs/images/joystick.png" width="30%" alt="Joystick locked to eastward movement">
</p>

<p align="center"><sub>Fixed location · Route editing · Joystick lock. Screenshots use the optional Shanghai map. Data © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>.</sub></p>

## Install v1.0.2

Requires Android 10 or later. Pick one APK for your device. Both builds use the same signing certificate as the earlier 乐躺 builds.

| File | Use |
| --- | --- |
| [ARM64 APK · 2.63 MB](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/LazyRoam-v1.0.2.apk) | Most recent Android phones and tablets |
| [x86_64 APK · 2.67 MB](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/LazyRoam-v1.0.2-x86_64.apk) | x86_64 Android emulators |
| [Sample GPX](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/park-loop.gpx) | A 317 m test loop with six points |
| [Complete source](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/LazyRoam-v1.0.2-source.zip) · [SHA-256 checksums](https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.2/SHA256SUMS.txt) | Build or verify the release |

**Upgrading from v1.0.1?** Install the matching APK above once, without uninstalling LazyRoam. Starting in v1.0.2, the app checks GitHub for the latest stable release at launch and when you return from the background. Only a newer release triggers a dialog. Tap **稍后再说** to dismiss it until your next visit, or use **菜单 → 关于乐躺 → 检查更新** to check manually.

## Quick start

1. Turn on device location and grant location access while using the app. The setup checklist is under **菜单 → 权限与启动引导**.
2. In Android **Developer options → Select mock location app**, choose **LazyRoam** (乐躺 in Chinese).
3. Choose a point on the map. Tap **定点** (fixed location), then **开始模拟** (start). To replay the sample instead, open **GPX 文件 → 导入 GPX**, pick the file, and tap **开始回放**.
4. Tap **停止模拟** in the app or its notification to remove the test providers. Pausing movement keeps a mock location active.

> Mock locations affect the device and retain Android's mock flag. Other apps may ignore or cache them. If the process is killed, reopen LazyRoam with its mock app authorization intact to clear the previous test session.

## Controls

- **定点 · Fixed** — Pick a point or enter latitude, then longitude. The app accepts WGS84, GCJ-02 and BD-09 and uses WGS84 internally.
- **路线 · Route** — Draw or import a GPX route, move points, adjust speed, pause or loop. Paths interpolate between points without road routing. GPX exports include names and WGS84 coordinates. Keep the original file for timestamps, elevation and extensions.
- **摇杆 · Joystick** — Release to stop by default. Tap **移动锁定** to keep moving after lifting your finger. Push again to steer, tap the center to stop in place, or tap **解除锁定** to return to ordinary controls. The lock also works on the [floating joystick](docs/images/overlay-lock.png) and resets when the session ends.

## Offline data and privacy

The built-in overview and 1,251 cities work offline. Street maps and POI databases can be downloaded separately for 34 regions under **离线地图**. Local import accepts Mapsforge maps and compatible v4/v5 POI databases. Map downloads and map update checks contact the selected data source.

App update checks request public release information from GitHub. Locations, routes, searches and favorites stay on the device. A failed check leaves the map usable. Opening a download link requires a tap, and installation is up to you. LazyRoam has no accounts, ads or analytics SDKs.

## Build and test

On Windows, use JDK 17, Android SDK 37, Build Tools 37.0.0, NDK 28.2.13676358, Rust with the MSVC build tools and Python 3.12. Set `JAVA_HOME` and `ANDROID_HOME`, and add the tools to your path.

```powershell
rustup component add rustfmt clippy
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\build.ps1 -Abi arm64-v8a -Check
```

The script writes APKs to `dist/`. Your first release build creates a local signing identity in `.signing/`. Keep the keystore and its password file private and backed up together. New local signatures cannot upgrade the published app in place. See the [build guide](docs/BUILDING.md) and [test report](TEST_REPORT.md) in Chinese.

## License and credits

Copyright © 2026 LazyRoam contributors. The original code is distributed under the [GNU General Public License, version 3 only](LICENSE) (`GPL-3.0-only`), without warranty.

Inspired by [GoGoGo](https://github.com/ZCShou/GoGoGo) and implemented independently. Overview data comes from [Natural Earth](https://www.naturalearthdata.com/). Optional street and POI data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL 1.0. See the [third-party notices](NOTICE.md).
