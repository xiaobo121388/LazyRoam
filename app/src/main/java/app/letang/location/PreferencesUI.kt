package app.letang.location

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import android.widget.*
import java.util.Locale

fun MainActivity.menu() {
    val sheet = Sheet(this, "乐躺")
    fun launch(action: () -> Unit) {
        sheet.dismiss()
        action()
    }
    with(sheet) {
        caption("外观")
        body.add(
            segment(listOf("跟随系统", "浅色", "深色"), prefs.getInt("theme", 0)) { which ->
                if (prefs.getInt("theme", 0) != which) {
                    prefs.edit().putInt("theme", which).apply()
                    dismiss()
                    recreate()
                }
            },
            h = 48,
        )
        caption("我的地图")
        body.add(item(Icon.BOOK, "收藏与历史", "地点、路线和分组") { launch { library() } })
        body.add(item(Icon.LAYERS, "离线地图", "按地区下载地图和搜索包") { launch { downloads() } })
        body.add(item(Icon.ROUTE, "GPX 文件", "导入或导出地点、路线") { launch { gpxOptions() } })
        caption("应用设置")
        body.add(
            item(
                Icon.TUNE,
                "运动与摇杆",
                Settings.modes[Settings.preset] + " · " + speedLabel(Settings.speed),
            ) {
                launch { parameters() }
            }
        )
        body.add(
            item(
                Icon.SHIELD,
                "权限与启动引导",
                if (Live.allowed(this@menu)) "已选为系统模拟位置应用" else "配置开发者选项和系统授权",
            ) {
                launch { permissions(false) }
            }
        )
        body.add(
            item(Icon.INFO, "关于乐躺", "v" + BuildConfig.VERSION_NAME + " · 隐私与开源许可") {
                launch { about() }
            }
        )
        show()
    }
}

fun MainActivity.overlaySettings() {
    runCatching {
            startActivity(
                Intent(
                    SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                )
            )
        }
        .onFailure { toast("请在系统设置中允许乐躺显示在其他应用上层") }
}

fun MainActivity.permissions(start: Boolean) {
    val ctx = this
    val sheet = Sheet(ctx, "启动准备")
    val manager = getSystemService(LocationManager::class.java)
    val location = Live.hasLocation(ctx)
    val enabled = manager.isLocationEnabled
    val mock = Live.allowed(ctx)
    val overlay = SystemSettings.canDrawOverlays(ctx)
    val notified = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    fun leave(action: () -> Unit) {
        sheet.dismiss()
        resumeToStart = start
        returnToPermission = true
        runCatching { action() }
            .onFailure {
                returnToPermission = false
                toast("请手动前往系统设置")
            }
    }
    fun row(ok: Boolean, title: String, desc: String, onTap: () -> Unit) {
        sheet.body.add(
            item(
                if (ok) Icon.CHECK else Icon.NEXT,
                title,
                desc,
                if (ok) p.green else p.primary,
                !ok,
            ) {
                if (!ok) leave(onTap)
            }
        )
    }
    with(sheet) {
        note("乐躺通过 Android 开发者选项模拟位置。运行期间，系统可能向其他应用提供模拟位置。")
        caption("必需设置")
        row(enabled, "系统定位", if (enabled) "已开启" else "打开设备的位置服务") {
            startActivity(Intent(SystemSettings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        row(location, "定位权限", if (location) "已允许使用期间访问" else "允许在使用应用时访问位置") {
            if (
                prefs.getBoolean("locationAsked", false) &&
                    !shouldShowRequestPermissionRationale(
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
            ) {
                startActivity(
                    Intent(
                        SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName"),
                    )
                )
            } else {
                prefs.edit().putBoolean("locationAsked", true).apply()
                requestPermissions(
                    arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    ),
                    102,
                )
            }
        }
        row(mock, "选择模拟位置应用", if (mock) "已选择乐躺" else "进入开发者选项，找到「选择模拟位置信息应用」，选择乐躺") {
            startActivity(Intent(SystemSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }
        if (!mock) note("如果找不到开发者选项，通常可在「关于手机」中连续点按版本号 7 次开启。不同系统入口可能不同。")
        caption("可选设置")
        row(notified, "运行通知", if (notified) "已开启，可从通知栏控制模拟" else "允许通知以便随时停止或暂停") {
            if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notificationAsked", false)) {
                prefs.edit().putBoolean("notificationAsked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 103)
            } else
                startActivity(
                    Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(SystemSettings.EXTRA_APP_PACKAGE, packageName)
                )
        }
        row(overlay, "悬浮摇杆", if (overlay) "已允许显示悬浮窗" else "不授权也可使用应用内摇杆") { overlaySettings() }
        val ready = enabled && location && mock
        body.add(
            primary(if (ready && start && !Live.running) "开始模拟" else if (ready) "完成" else "重新检查") {
                dismiss()
                if (!ready) permissions(start) else if (start && !Live.running) startSimulation()
            },
            h = 52,
            t = 12,
        )
        show()
    }
}

fun MainActivity.speedDialog() {
    val sheet = Sheet(this, "移动速度")
    with(sheet) {
        Settings.modes.forEachIndexed { i, name ->
            val speed = Settings.speedAt(i)
            body.add(
                item(
                    if (Settings.preset == i) Icon.CHECK else Icon.SPEED,
                    name,
                    speedLabel(speed) + "    " + pace(speed),
                    if (Settings.preset == i) p.primary else p.muted,
                    false,
                ) {
                    Settings.preset = i
                    Live.service?.control("speed", speed)
                    dismiss()
                    update()
                }
            )
        }
        body.add(
            pill("自定义参数", p.primary, p.soft) {
                dismiss()
                parameters()
            },
            h = 48,
            t = 14,
        )
        show()
    }
}

fun MainActivity.parameters() {
    val ctx = this
    val sheet = Sheet(ctx, "运动与摇杆", true)
    var chosen = Settings.preset
    fun field(name: String, default: String): EditText {
        val row = ctx.row()
        row.add(label(name, 15, p.text), 0, WRAP, 1f)
        val input = ctx.input(name, p, default, true)
        row.add(input, 124, 48)
        sheet.body.add(row, t = 8)
        return input
    }
    fun decimal(v: Double) = "%.2f".format(Locale.US, v).trimEnd('0').trimEnd('.')
    with(sheet) {
        caption("当前速度模式")
        body.add(segment(Settings.modes, chosen) { chosen = it }, h = 48)
        val speedFields =
            Settings.modes.mapIndexed { i, label ->
                field("$label · 米/秒", decimal(Settings.speedAt(i)))
            }
        caption("模拟位置")
        val alt = field("海拔 · 米", decimal(Settings.altitude))
        val accuracy = field("定位精度 · 米", decimal(Settings.accuracy.toDouble()))
        val interval = field("更新间隔 · 毫秒", Settings.interval.toString())
        note("更新间隔可设为 200–10000 毫秒。间隔越短，移动反馈越及时，也越耗电。")
        caption("悬浮摇杆")
        val size = field("直径 · dp", Settings.stickSize.toString())
        val opacity = field("不透明度 · %", prefs.getInt("opacity", 88).toString())
        note("摇杆直径 108–240 dp，不透明度 25–100%。")
        body.add(
            primary("保存设置") {
                fun EditText.number(label: String, min: Double, max: Double): Double {
                    val value = text.toString().trim().toDoubleOrNull()
                    require(value != null && value in min..max) {
                        "$label 需在 ${decimal(min)}–${decimal(max)} 范围内"
                    }
                    return value
                }
                try {
                    val editor = prefs.edit().putInt("preset", chosen)
                    speedFields.forEachIndexed { i, v ->
                        editor.putFloat(
                            "speed$i",
                            v.number(Settings.modes[i] + "速度", .1, 100.0).toFloat(),
                        )
                    }
                    editor
                        .putFloat("altitude", alt.number("海拔", -1000.0, 20000.0).toFloat())
                        .putFloat("accuracy", accuracy.number("精度", .1, 10000.0).toFloat())
                        .putInt("interval", interval.number("更新间隔", 200.0, 10000.0).toInt())
                        .putInt("stickSize", size.number("摇杆直径", 108.0, 240.0).toInt())
                        .putInt("opacity", opacity.number("不透明度", 25.0, 100.0).toInt())
                        .apply()
                    Live.service?.let { service ->
                        service.control("speed", Settings.speed)
                        if (service.overlayVisible) service.showStick(true)
                    }
                    update()
                    dismiss()
                    toast("设置已保存")
                } catch (e: IllegalArgumentException) {
                    toast(e.message.orEmpty())
                }
            },
            h = 52,
            t = 14,
        )
        show()
    }
}

fun MainActivity.about() {
    val ctx = this
    val sheet = Sheet(this, "关于乐躺")
    with(sheet) {
        val icon = ImageView(ctx).apply { setImageResource(R.mipmap.ic_launcher) }
        body.add(icon, 76, 76, t = 4)
        body.add(label("乐躺  LazyRoam", 23, p.text, true), t = 6)
        note("版本 ${BuildConfig.VERSION_NAME}  ·  Rust + Android")
        note("Stay Relaxed. Roam Anywhere.")
        body.add(
            item(Icon.LOOP, "检查更新", "每次进入应用时自动检查 GitHub 正式版") {
                dismiss()
                checkAppUpdate()
            }
        )
        caption("开源项目")
        note("© 2026 LazyRoam 贡献者。乐躺按 GNU GPL 第 3 版（GPL-3.0-only）发布，不提供任何担保。")
        fun link(name: String, url: String) {
            body.add(
                item(Icon.INFO, name) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { toast("无法打开外部链接") }
                }
            )
        }
        link("查看项目源码", "https://github.com/xiaobo121388/LazyRoam")
        body.add(
            item(Icon.BOOK, "GPLv3 与第三方许可") {
                val licenses = Sheet(ctx, "开源许可", true)
                val text = ctx.assets.open("licenses.txt").bufferedReader().use { it.readText() }
                licenses.body.add(label(text, 12, p.muted).apply { setTextIsSelectable(true) })
                licenses.show()
            }
        )
        caption("隐私和使用说明")
        note("地点、轨迹、搜索记录和偏好保存在本机。每次进入应用时会访问 GitHub 查询正式版，不发送位置或轨迹。地图下载、重试和更新检查会连接地图源。")
        note("本应用使用系统模拟位置接口，保留模拟标记。请用于开发与定位测试并遵守所用服务的规则。停止模拟后，其他应用可能仍显示缓存的位置。")
        caption("数据和开源组件")
        note(
            "详细地图及地点 © OpenStreetMap 贡献者，ODbL 1.0。数据由 Mapsforge 提供，下载镜像由 Hochschule Esslingen 提供。概览内置 Natural Earth 1:50m 海陆、河流和城市数据，仅供概览。"
        )
        link("OpenStreetMap 数据许可", "https://www.openstreetmap.org/copyright")
        link("Mapsforge 0.25.0 · LGPL 3.0", "https://github.com/mapsforge/mapsforge/tree/0.25.0")
        link("Natural Earth 数据来源", "https://www.naturalearthdata.com/")
        show()
    }
}
