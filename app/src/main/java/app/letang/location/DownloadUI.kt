package app.letang.location

import android.view.Gravity
import android.widget.*
import java.util.Locale

private fun mb(size: Long): String {
    return if (size >= 1024L * 1024 * 1024) "%.1f GB".format(Locale.US, size / 1073741824.0)
    else "%.1f MB".format(Locale.US, size / 1048576.0)
}

private fun extTitle(ext: String) = if (ext == "map") "地图" else "搜索"

private data class PackageState(
    val list: List<Pack>,
    val jobs: List<JobStatus>,
    val available: Long,
)

fun MainActivity.downloads() {
    val ctx = this
    val sheet = Sheet(this, "离线地图", true)
    val storage = label("", 13, p.muted)
    val city = input("搜索省份、直辖市或地区", p)
    val entries = stack()
    val source = label("", 13, p.primary, true, true)
    var mirror = prefs.getBoolean("mirror", true)
    var hasOnly = false
    var latest = PackageState(emptyList(), emptyList(), 0)
    var refreshTask: Runnable? = null
    lateinit var refresh: () -> Unit
    fun sourceName() {
        source.text = if (mirror) "下载源 · Esslingen 镜像" else "下载源 · Mapsforge 主站"
    }
    fun install(region: Region, ext: String) {
        val targetMirror = mirror
        background({ Packages.enqueue(region, ext, targetMirror) }) {
            toast("已加入系统下载队列")
            refresh()
        }
    }
    fun manage(pack: Pack, region: Region?, ext: String) {
        val detail = Sheet(ctx, pack.title + " · " + extTitle(ext))
        detail.note("已下载 " + mb(pack.size))
        detail.body.add(
            item(Icon.MAP, "前往所在区域") {
                detail.dismiss()
                sheet.dismiss()
                scene.reload()
                scene.go(pack.center, 10)
            }
        )
        if (region != null) {
            detail.body.add(
                item(Icon.LOOP, "检查更新", "检查文件大小和更新时间") {
                    val selected = mirror
                    background({ Packages.checkUpdate(region, ext, selected) }) { changed ->
                        if (changed)
                            confirm("发现更新", "更新期间可继续使用当前版本。", "立即更新") {
                                detail.dismiss()
                                install(region, ext)
                            }
                        else toast("当前是最新版本")
                    }
                }
            )
            detail.body.add(
                item(Icon.DOWNLOAD, "重新下载", "校验通过后替换原数据") {
                    detail.dismiss()
                    install(region, ext)
                }
            )
        }
        detail.body.add(
            item(Icon.TRASH, "删除本地文件", accent = p.danger) {
                confirm("删除离线数据", "将释放 ${mb(pack.size)}，收藏和历史记录会保留。") {
                    detail.dismiss()
                    background({ Packages.remove(pack.name) }) {
                        scene.reload()
                        refresh()
                    }
                }
            }
        )
        detail.show()
    }
    fun render() {
        val state = latest
        val q = city.text.toString().trim()
        val installed = state.list.associateBy { it.name }
        val jobs = state.jobs.associateBy { it.fileName }
        storage.text =
            getString(R.string.disk_summary, mb(state.list.sumOf { it.size }), mb(state.available))
        entries.removeAllViews()
        val names = regions.map { it.key }.toSet()
        for (pack in
            state.list.filter {
                it.name.substringBefore('.') !in names && it.title.contains(q, true)
            }) {
            val ext = pack.name.substringAfterLast('.')
            entries.add(
                item(Icon.MAP, pack.title, extTitle(ext) + " · " + mb(pack.size)) {
                    manage(pack, null, ext)
                }
            )
        }
        for (region in regions) {
            if (!region.title.contains(q, true) && !region.key.contains(q, true)) continue
            if (
                hasOnly &&
                    installed.keys.none { it.startsWith(region.key + ".") } &&
                    jobs.keys.none { it.startsWith(region.key + ".") }
            )
                continue
            val row = ctx.row().apply { space(0, 6, 0, 6) }
            row.add(label(region.title, 15, p.text, true).oneLine(), 0, WRAP, 1f)
            for (ext in listOf("map", "poi")) {
                val name = region.key + "." + ext
                val job = jobs[name]
                val pack = installed[name]
                val size = region.megabytes(ext)
                val approx = if (size % 1 == 0.0) size.toInt().toString() else size.toString()
                val caption =
                    when {
                        job != null -> job.text + " ×"
                        pack != null -> "已下载"
                        else -> "约 $approx MB"
                    }
                val color = if (pack != null && job == null) p.green else p.primary
                val button =
                    stack().apply {
                        gravity = Gravity.CENTER
                        background =
                            surface(
                                if (pack != null && job == null) p.green.fade(.1f) else p.soft,
                                14,
                            )
                        add(label(extTitle(ext), 14, color, true, true))
                        add(label(caption, 11, color, false, true).oneLine(), t = 2)
                        contentDescription = region.title + extTitle(ext) + " " + caption
                        setOnClickListener {
                            when {
                                job != null ->
                                    confirm(
                                        "取消下载",
                                        "取消正在下载的${region.title}${extTitle(ext)}。",
                                        "取消下载",
                                    ) {
                                        background({ Packages.cancel(job.id) }) { refresh() }
                                    }
                                pack != null -> manage(pack, region, ext)
                                else -> install(region, ext)
                            }
                        }
                    }
                row.add(button, 0, 52, 1f, l = 6)
            }
            entries.add(row)
        }
        if (entries.childCount == 0)
            entries.add(
                label(if (hasOnly) "还没有匹配的离线包" else "未找到该地区", 15, p.muted, false, true),
                h = 84,
            )
    }
    refresh = {
        refreshTask?.let { main.removeCallbacks(it) }
        background({
            val jobs = Packages.status()
            PackageState(Packages.installed(), jobs, Packages.available())
        }) { next ->
            scene.reload()
            if (sheet.isShowing) {
                if (next != latest) {
                    latest = next
                    render()
                }
                if (next.jobs.isNotEmpty()) {
                    refreshTask = Runnable { if (sheet.isShowing) refresh() }
                    main.postDelayed(refreshTask!!, 1200)
                }
            }
        }
    }
    with(sheet) {
        note("地图和地点搜索可分别下载。点击蓝色按钮开始下载，可能使用移动数据。实际大小随数据更新变化。")
        body.add(storage, t = 3, b = 10)
        body.add(
            segment(listOf("全部地区", "已下载 / 下载中"), 0) {
                hasOnly = it == 1
                render()
            },
            h = 46,
        )
        body.add(city, h = 46, t = 10, b = 6)
        city.onChange { render() }
        val controls = ctx.row()
        sourceName()
        source.background = surface(p.faint, 12)
        source.setOnClickListener {
            mirror = !mirror
            prefs.edit().putBoolean("mirror", mirror).apply()
            sourceName()
            toast("下载源已切换")
        }
        controls.add(source, 0, FILL, 1.6f, r = 8)
        controls.add(
            pill("本地导入", p.primary, p.soft, corner = 12, font = 13) {
                dismiss()
                selectFile(PACK_READ)
            },
            0,
            FILL,
            1f,
        )
        body.add(controls, h = 42, t = 4, b = 8)
        body.add(entries)
        note(
            "支持导入 Mapsforge .map 文件与 v4/v5 .poi 文件。详细地图在放大至街道区域后显示。\n© OpenStreetMap 贡献者 · ODbL 1.0"
        )
        onClosed = {
            refreshTask?.let { main.removeCallbacks(it) }
            scene.reload()
        }
        show()
    }
    refresh()
}
