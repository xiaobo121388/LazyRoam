package app.letang.location

import android.content.Intent
import android.net.Uri
import android.widget.*
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import org.json.JSONObject

fun MainActivity.saveDialog(existing: JSONObject? = null, after: (() -> Unit)? = null) {
    val ctx = this
    if (
        existing == null &&
            (Draft.points.isEmpty() || (Draft.mode == Mode.ROUTE && Draft.points.size < 2))
    ) {
        toast("请先选择位置或至少两个路线节点")
        return
    }
    val id = existing?.optLong("id") ?: Draft.savedId
    val name = existing?.optString("name") ?: Draft.title
    val folder = existing?.optString("folder") ?: Draft.folder
    val pinned = existing?.optBoolean("pinned") ?: Draft.pinned
    val sheet =
        Sheet(
            ctx,
            if (id != 0L && (existing == null || existing.optBoolean("favorite"))) "编辑收藏"
            else "加入收藏",
        )
    val nameBox = input("地点或路线名称", p, name)
    val groupBox = input("可选，例如 校园、公园", p, folder)
    val pin =
        Switch(ctx).apply {
            text = "置顶显示"
            textSize = 16f
            setTextColor(p.text)
            isChecked = pinned
        }
    val task = if (existing == null) Draft.trip() else null
    with(sheet) {
        caption("名称")
        body.add(nameBox, h = 50)
        caption("分组")
        body.add(groupBox, h = 50)
        body.add(pin, h = 54, t = 6)
        fun store(writeId: Long) {
            val title = nameBox.text.toString().trim()
            val group = groupBox.text.toString().trim()
            val priority = pin.isChecked
            if (title.isEmpty() || title.length > 120 || group.length > 120) {
                toast("请输入名称，名称和分组最多 120 字")
                return
            }
            background({
                val fields = task?.json() ?: Native.ask("load", js("id" to id))
                fields
                    .put("id", writeId)
                    .put("name", title)
                    .put("folder", group)
                    .put("pinned", priority)
                Native.ask("save", fields).getLong("id")
            }) { savedId ->
                dismiss()
                if (task != null || Draft.savedId == savedId) {
                    Draft.savedId = savedId
                    Draft.pinned = priority
                    Draft.folder = group
                    if (Draft.mode == Mode.ROUTE) Draft.routeName = title else Draft.name = title
                    update()
                }
                toast("已保存到收藏")
                after?.invoke()
            }
        }
        val save = ctx.primary("保存收藏") { store(id) }
        body.add(save, h = 52, t = 6)
        if (id != 0L && task != null)
            body.add(pill("另存一份", p.primary, p.soft) { store(0) }, h = 46, t = 8)
        show()
    }
}

fun MainActivity.library(initialFavorites: Boolean = true) {
    val ctx = this
    val sheet = Sheet(this, "收藏与历史", true)
    var favorites = initialFavorites
    var kind = 0
    var folder = ""
    var all = listOf<JSONObject>()
    var generation = 0
    var page = 0
    val search = input("按名称或分组查找", p)
    val rows = stack()
    val groupRow = row()
    val bottom = row()
    val groups =
        HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(groupRow)
        }
    val date = SimpleDateFormat("MM-dd HH:mm", Locale.SIMPLIFIED_CHINESE)
    lateinit var refresh: () -> Unit
    fun rebuild() {
        val text = search.text.toString().trim()
        val items = all.filter { entry ->
            (kind == 0 || ((entry.getInt("count") == 1) == (kind == 1))) &&
                (folder.isEmpty() || entry.optString("folder") == folder) &&
                (text.isEmpty() ||
                    entry.getString("name").contains(text, true) ||
                    entry.optString("folder").contains(text, true))
        }
        groupRow.removeAllViews()
        val categories = all.map { it.optString("folder") }.filter { it.isNotEmpty() }.distinct()
        if (favorites && categories.isNotEmpty()) {
            for (group in listOf("") + categories) {
                val on = group == folder
                groupRow.add(
                    pill(
                        group.ifBlank { "全部分组" },
                        if (on) p.primary else p.muted,
                        if (on) p.soft else p.faint,
                        corner = 17,
                        font = 13,
                    ) {
                        folder = group
                        page = 0
                        rebuild()
                    },
                    WRAP,
                    36,
                    r = 7,
                    t = 8,
                    b = 4,
                )
            }
        }
        rows.removeAllViews()
        if (items.isEmpty()) {
            rows.add(
                label(
                    when {
                        all.isNotEmpty() -> "没有匹配的记录"
                        favorites -> "还没有收藏"
                        else -> "暂无模拟历史"
                    },
                    18,
                    p.text,
                    true,
                    true,
                ),
                h = 65,
                t = 15,
            )
            rows.add(
                label(
                    if (favorites) "选好位置或路线后，点星标即可保存。" else "成功启动模拟后，这里会显示最近的地点和路线。",
                    14,
                    p.muted,
                    false,
                    true,
                ),
                b = 18,
            )
        }
        page = page.coerceIn(0, (items.size - 1).coerceAtLeast(0) / 30)
        for (entry in items.drop(page * 30).take(30)) {
            val id = entry.getLong("id")
            val count = entry.getInt("count")
            val title = entry.getString("name")
            val tags = mutableListOf<String>()
            if (favorites) {
                if (entry.optBoolean("pinned")) tags.add("置顶")
                if (entry.optString("folder").isNotEmpty()) tags.add(entry.getString("folder"))
            } else tags.add(date.format(Date(entry.getLong("time"))))
            tags.add(
                if (count == 1) Geo(entry).pretty()
                else "$count 点 · " + distance(entry.getDouble("distance"))
            )
            val holder = row()
            holder.add(
                item(
                    if (count == 1) Icon.PIN else Icon.ROUTE,
                    title,
                    tags.joinToString("  ·  "),
                    arrow = false,
                ) {
                    if (Live.running) toast("请先停止当前模拟")
                    else
                        background({ Native.ask("load", js("id" to id)) }) { res ->
                            sheet.dismiss()
                            loaded(res)
                        }
                },
                0,
                WRAP,
                1f,
            )
            holder.add(
                image(Icon.MORE, p.muted, "管理 $title", 11) {
                    val options = Sheet(ctx, title)
                    options.body.add(
                        item(Icon.STAR, if (entry.optBoolean("favorite")) "编辑收藏" else "加入收藏") {
                            options.dismiss()
                            saveDialog(entry) { refresh() }
                        }
                    )
                    options.body.add(
                        item(Icon.UPLOAD, "导出 GPX") {
                            options.dismiss()
                            prepareExport(id, title)
                        }
                    )
                    options.body.add(
                        item(Icon.TRASH, if (favorites) "取消收藏" else "移除历史记录", accent = p.danger) {
                            options.dismiss()
                            confirm(
                                "移除记录",
                                if (favorites) "取消「$title」的收藏，已有历史会保留。"
                                else "移除「$title」的历史记录，已收藏内容会保留。",
                            ) {
                                background({
                                    Native.ask("remove", js("id" to id, "favorite" to favorites))
                                }) {
                                    if (favorites && id == Draft.savedId) {
                                        Draft.detach()
                                        update()
                                    }
                                    refresh()
                                }
                            }
                        }
                    )
                    options.show()
                },
                44,
                44,
            )
            rows.add(holder)
        }
        if (items.size > 30) {
            val nav = row()
            if (page > 0)
                nav.add(
                    pill("上一页", p.primary, p.soft) {
                        page--
                        rebuild()
                    },
                    0,
                    FILL,
                    1f,
                )
            nav.add(
                label("${page+1} / ${(items.size+29)/30}", 14, p.muted, true, true),
                0,
                FILL,
                1f,
            )
            if ((page + 1) * 30 < items.size)
                nav.add(
                    pill("下一页", p.primary, p.soft) {
                        page++
                        rebuild()
                    },
                    0,
                    FILL,
                    1f,
                )
            rows.add(nav, h = 44, t = 10)
        }
        bottom.removeAllViews()
        bottom.add(
            pill("导入 GPX", p.primary, p.soft, Icon.DOWNLOAD) {
                sheet.dismiss()
                selectFile(GPX_READ)
            },
            0,
            FILL,
            1f,
        )
        if (!favorites)
            bottom.add(
                pill("清空历史", p.danger, p.danger.fade(.1f)) {
                    confirm("清空历史", "模拟历史和搜索记录将被清空，收藏不受影响。", "清空") {
                        background({ Native.ask("clearHistory") }) { refresh() }
                    }
                },
                0,
                FILL,
                1f,
                l = 8,
            )
    }
    refresh = {
        val version = ++generation
        val fav = favorites
        background({
            Native.ask("list", js("favorite" to fav)).getJSONArray("items").rows { it }
        }) {
            if (sheet.isShowing && version == generation) {
                all = it
                if (folder.isNotEmpty() && all.none { row -> row.optString("folder") == folder })
                    folder = ""
                rebuild()
            }
        }
    }
    with(sheet) {
        body.add(
            segment(listOf("收藏", "历史"), if (favorites) 0 else 1) {
                favorites = it == 0
                folder = ""
                page = 0
                refresh()
            },
            h = 46,
        )
        body.add(search, h = 48, t = 10)
        body.add(
            segment(listOf("全部", "地点", "路线"), 0) {
                kind = it
                page = 0
                rebuild()
            },
            h = 44,
            t = 10,
        )
        body.add(groups)
        body.add(rows, t = 4)
        body.add(bottom, h = 46, t = 12)
        search.onChange {
            page = 0
            rebuild()
        }
        show()
    }
    refresh()
}

fun MainActivity.nodes() {
    val sheet = Sheet(this, "路线节点", true)
    val list = stack()
    var page = Draft.selected.coerceAtLeast(0) / 30
    fun render() {
        list.removeAllViews()
        val n = Draft.path.size
        if (n == 0) list.add(label("点击地图或输入坐标添加节点", 15, p.muted, true, true), h = 84)
        page = page.coerceIn(0, (n - 1).coerceAtLeast(0) / 30)
        if (n > 30) {
            val nav = row()
            if (page > 0)
                nav.add(
                    pill("上一页", p.primary, p.soft) {
                        page--
                        render()
                    },
                    0,
                    FILL,
                    1f,
                )
            nav.add(label("${page+1} / ${(n+29)/30}", 14, p.text, true, true), 0, FILL, 1f)
            if (n > (page + 1) * 30)
                nav.add(
                    pill("下一页", p.primary, p.soft) {
                        page++
                        render()
                    },
                    0,
                    FILL,
                    1f,
                )
            list.add(nav, h = 44, t = 8)
        }
        for (i in page * 30 until min(n, (page + 1) * 30)) {
            val point = Draft.path[i]
            val line = row()
            line.add(
                item(
                    if (i == Draft.selected) Icon.CHECK else Icon.PIN,
                    "第 ${i+1} 个节点",
                    point.pretty(),
                    arrow = false,
                ) {
                    Draft.selected = i
                    scene.go(point)
                    scene.drawDraft()
                    update()
                    sheet.dismiss()
                },
                0,
                WRAP,
                1f,
            )
            line.add(
                image(Icon.EDIT, p.primary, "编辑节点", 11) {
                    sheet.dismiss()
                    coordinateDialog(point, i)
                },
                42,
                42,
            )
            line.add(
                image(Icon.TRASH, p.danger, "删除节点", 11) {
                    Draft.change { removeAt(i) }
                    pathChanged()
                    render()
                },
                42,
                42,
            )
            list.add(line)
        }
    }
    sheet.body.add(
        primary("输入坐标添加节点") {
            sheet.dismiss()
            coordinateDialog()
        },
        h = 48,
    )
    sheet.body.add(
        pill("清空路线", p.danger, p.danger.fade(.1f)) {
            confirm("清空路线", "已保存的收藏不会被删除。", "清空") {
                Draft.change { clear() }
                Draft.routeName = ""
                pathChanged()
                sheet.dismiss()
            }
        },
        h = 44,
        t = 8,
    )
    sheet.body.add(list, t = 8)
    render()
    sheet.show()
}

const val GPX_READ = 201
const val GPX_WRITE = 202
const val PACK_READ = 203

fun MainActivity.gpxOptions() {
    val sheet = Sheet(this, "GPX 文件")
    sheet.body.add(
        item(Icon.DOWNLOAD, "导入 GPX", "地点和每段轨迹会分别加入 GPX 收藏分组") {
            sheet.dismiss()
            selectFile(GPX_READ)
        }
    )
    sheet.body.add(
        item(Icon.UPLOAD, "导出当前选择", Draft.title) {
            sheet.dismiss()
            if (Draft.points.isEmpty() || (Draft.mode == Mode.ROUTE && Draft.points.size < 2))
                toast("请选择地点或至少两个节点")
            else prepareExport(0, Draft.title)
        }
    )
    sheet.note("支持 GPX 1.0 / 1.1 的航点、路线和轨迹。导出使用 WGS84 坐标和名称，未包含原文件的时间、海拔和扩展字段。")
    sheet.show()
}

@Suppress("DEPRECATION")
fun MainActivity.selectFile(type: Int) {
    val intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            this.type = "*/*"
        }
    runCatching { startActivityForResult(intent, type) }.onFailure { toast("找不到系统文件选择器") }
}

@Suppress("DEPRECATION")
private fun MainActivity.prepareExport(id: Long, title: String) {
    val task = if (id == 0L) Draft.trip() else null
    background({
        val fields = task?.json() ?: Native.ask("load", js("id" to id))
        val xml = Native.ask("export", fields).getString("xml")
        java.io.File(cacheDir, "pending.gpx").writeText(xml)
    }) {
        val intent =
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/gpx+xml"
                putExtra(Intent.EXTRA_TITLE, title.replace('/', '-').take(64) + ".gpx")
            }
        runCatching { startActivityForResult(intent, GPX_WRITE) }
            .onFailure {
                discardPending()
                toast("找不到文件保存位置")
            }
    }
}

fun MainActivity.discardPending() {
    java.io.File(cacheDir, "pending.gpx").delete()
}

fun MainActivity.fileReceived(code: Int, uri: Uri) {
    when (code) {
        GPX_READ -> {
            toast("正在读取 GPX…")
            background({
                val bytes = ByteArrayOutputStream()
                val stream = contentResolver.openInputStream(uri) ?: error("无法打开 GPX")
                stream.use {
                    val b = ByteArray(65536)
                    while (true) {
                        val n = it.read(b)
                        if (n < 0) break
                        check(bytes.size() + n <= 12 * 1024 * 1024) { "GPX 文件不得超过 12 MB" }
                        bytes.write(b, 0, n)
                    }
                }
                val info = Native.ask("import", js("xml" to bytes.toString("UTF-8")))
                val first = Native.ask("load", js("id" to info.getLong("id")))
                info.getInt("count") to first
            }) { (count, first) ->
                toast("已导入 $count 条记录到收藏")
                if (!Live.running) loaded(first)
                if (count > 1) library()
            }
        }
        GPX_WRITE ->
            background({
                val file = java.io.File(cacheDir, "pending.gpx")
                try {
                    check(file.isFile) { "缓存已清理，请重新导出" }
                    val stream = contentResolver.openOutputStream(uri, "wt") ?: error("无法写入所选文件")
                    stream.use { out -> file.inputStream().use { it.copyTo(out) } }
                } finally {
                    file.delete()
                }
            }) {
                toast("GPX 已导出")
            }
        PACK_READ -> {
            toast("正在校验离线文件…")
            background({ Packages.importFile(uri) }) { center ->
                scene.reload()
                scene.go(center, 10)
                toast("离线数据已就绪")
            }
        }
    }
}
