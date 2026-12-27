# 从源码构建 LazyRoam

[回到首页](../README.md) · [使用指南](GUIDE.md) · [验证报告](../TEST_REPORT.md)

## Windows 环境

本项目的 Windows 构建入口为 `tools/build.ps1`。本次测试环境使用 JDK 17、Android SDK Platform 37、Build Tools 37.0.0、Platform Tools、NDK 28.2.13676358、Rust 1.99、cargo-ndk 4.1.2、Python 3.12、Gradle Wrapper 9.6.1 及 AGP 9.5.0。确保 `JAVA_HOME` 与 `ANDROID_HOME` 已配置，系统路径可以执行 `java`、`keytool`、`cargo` 和 `python`。Windows 的 Rust MSVC 主机工具链需要 Visual Studio C++ 构建工具和 Windows SDK。

在 Windows PowerShell 中下载项目并准备工具链。要构建与本次发布对应的版本，在进入项目目录后执行 `git checkout v1.0.2`。

```powershell
git clone https://github.com/xiaobo121388/LazyRoam.git
Set-Location -LiteralPath LazyRoam
rustup component add rustfmt clippy
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked

# 手机正式版，运行检查并输出 APK 和 SHA-256
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\build.ps1 -Abi arm64-v8a -Check

# 模拟器调试版
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\build.ps1 -Abi x86_64 -Variant Debug -Check
```

默认构建 ARM64 Release，产物在 `dist/`。首次构建需要下载 Gradle、Maven 与 Cargo 依赖，依赖和 Gradle Wrapper 分发包均已缓存时可加 `-Offline`。离线概览已随源码提供，普通构建不用运行 `tools/build_overview.py`。非 ASCII 的 Windows 工程路径会将 Android 中间产物重定向到 Gradle 用户目录下的 `letang-work/`。

**签名备份**　首次 Release 构建会在本机创建 `.signing/letang.p12` 和 `.signing/release.properties`。后者含口令，请将两份文件一同加密备份到私密位置。未来覆盖更新须沿用同一签名。源码 ZIP 不含本机签名材料，解压到新目录后默认会生成新的发布身份。若已有签名，请在首次构建 Release 前恢复这两个文件。

### 项目结构

- `core/src/` 包含 Rust 运动引擎、坐标换算、GPX、SQLite 收藏与历史、地点搜索、正式版比较及 JNI 接口。
- `app/src/main/java/app/letang/location/` 包含原生界面、地图图层、前台定位服务、悬浮摇杆、权限和离线文件管理。
- `app/src/main/assets/` 包含概览数据、城市索引、街道样式以及第三方许可。
- `tools/` 包含构建、APK 校验、模拟器测试与源码打包工具。`python tools/package_source.py` 仅打包构建文件、源码、资源、许可证、文档、截图及示例。

详细测试命令、测量环境和已知边界见 [验证报告](../TEST_REPORT.md)。

## 可复现的检查步骤

```powershell
cargo test --workspace --locked
cargo fmt --all -- --check
cargo clippy --locked --all-targets -- -D warnings
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease
```

默认跳过需要真实地图数据的上海 POI 用例。准备好搜索包后，可按[验证报告](../TEST_REPORT.md)运行全部测试。模拟器回归工具只接受 Android Emulator 序列号。

## 生成发布包

版本名读取自 `core/Cargo.toml`，发布新版本时同步更新 `Cargo.lock` 和 `app/build.gradle` 里的 `versionCode`。执行以下命令会在本地编译、验签并打包。上传仓库和发布 Release 需另行执行。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\build.ps1 -Abi arm64-v8a -Check
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\build.ps1 -Abi x86_64 -Check
python tools/package_source.py --release
```

`dist/` 中的手机包为 `LazyRoam-v<版本>.apk`，模拟器包带 `-x86_64` 后缀。发布时同时提供对应的源码 ZIP、示例 GPX 和 `SHA256SUMS.txt`。上传前核对两个 APK 的签名证书、版本号和校验值。请勿上传签名文件、个人位置数据、日志或地图缓存。

### 应用更新检查

发布正式版时，使用 `v主版本.次版本.修订号` 标签（例如 `v1.0.2`），将它设为 GitHub 的 Latest，上传上文命名的两个 APK。将简短更新摘要放在发布说明的第一节，下载表格和安装指南放在后续小节。草稿和预发布版本不会作为正式版提醒。

Android 端的 `AppUpdates.kt` 匿名请求 `xiaobo121388/LazyRoam` 的最新 Release，在进程内使用 ETag 复用未变化的结果。遇到限流会暂缓 API 请求，期间继续核对官方最新发布链接。Rust 端的 `core/src/release.rs` 按数字比较版本，并按当前 APK 的构建架构选择文件。维护独立分支时，请同步调整仓库地址、发布文件名规则及相关测试。

应用标识保留为 `app.letang.location`，沿用早期乐躺的签名别名和本地偏好文件，确保同签名安装时能读取已有设置。自行构建的签名与公开 Release 的签名不同。需要迁移个人数据时，请先导出 GPX。
