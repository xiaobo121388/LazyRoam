# LazyRoam · 第三方声明

Copyright © 2026 LazyRoam contributors. LazyRoam 原创代码按 [GNU GPL 第 3 版](LICENSE)（`GPL-3.0-only`）发布，不提供任何担保。第三方代码、构建工具与数据适用各自的许可。

应用内打开 **菜单 → 关于乐躺 → GPLv3 与第三方许可** 可离线查阅[许可全文及依赖声明](app/src/main/assets/licenses.txt)。

## 地图与数据

| 内容 | 来源与许可 |
| --- | --- |
| APK 内置的海陆、水域、河流和城市概览 | 由 [Natural Earth 1:50m](https://www.naturalearthdata.com/about/terms-of-use/) 公有领域数据生成。[生成工具](tools/build_overview.py)负责简化和编码。 |
| 选择下载的街道、地点数据库，以及文档截图中的街道数据 | © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)，[ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/)。地图和地点包由 [Mapsforge](https://download.mapsforge.org/) 提供，可选 [Hochschule Esslingen 镜像](https://ftp-stud.hs-esslingen.de/pub/Mirrors/download.mapsforge.org/)。区域数据库不随 APK 或源码包发布。 |
| 示例路线 | [公园环线](examples/park-loop.gpx) 是为验证导入和回放构造的示例轨迹，不能用作导航。 |

## 软件组件

- [Mapsforge 0.25.0](https://github.com/mapsforge/mapsforge/tree/0.25.0) 用于读取和渲染本地矢量地图。适用 LGPLv3 和项目在[许可说明](https://github.com/mapsforge/mapsforge/blob/0.25.0/README.md#license)中对第 4(d)、4(e) 项的豁免。
- [AndroidSVG](https://github.com/BigBadaboom/androidsvg)、[Kotlin 标准库](https://github.com/JetBrains/kotlin)及 JetBrains 注解使用 Apache License 2.0。构建所用的 [Gradle Wrapper](https://github.com/gradle/gradle) 保留原文件及 Apache License 2.0 声明。
- [SQLite](https://sqlite.org/copyright.html) 属于公有领域。Android 构建通过 rusqlite 链接 SQLite。
- Rust 组件及版本见 [Cargo.lock](Cargo.lock)，包括 jni、quick-xml、rusqlite、serde 和 serde_json。第三方组件的版权与许可声明随 [APK 许可文件](app/src/main/assets/licenses.txt) 提供。

## 致谢

[GoGoGo](https://github.com/ZCShou/GoGoGo) 提供了产品功能参考。LazyRoam 独立实现了 Rust 运动引擎、Android 界面和离线地图流程，与该项目分别维护。
