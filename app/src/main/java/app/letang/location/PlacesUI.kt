package app.letang.location

import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.concurrent.Executors

fun EditText.onChange(block: (String) -> Unit) {
    addTextChangedListener(
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                block(s.toString())
            }
        }
    )
}

inline fun <T> MainActivity.background(crossinline work: () -> T, crossinline done: (T) -> Unit) {
    io.execute {
        val result = runCatching { work() }
        main.post {
            if (!isDestroyed && !isFinishing)
                result.fold({ done(it) }, { toast(it.message ?: "操作失败") })
        }
    }
}

fun MainActivity.confirm(title: String, message: String, button: String = "删除", yes: () -> Unit) {
    val sheet = Sheet(this, title)
    sheet.note(message)
    sheet.body.add(
        pill(button, p.danger, p.danger.fade(.12f), corner = 16, font = 16) {
            sheet.dismiss()
            yes()
        },
        h = 50,
        t = 10,
    )
    sheet.show()
}

fun MainActivity.coordinateDialog(initial: Geo? = null, editIndex: Int? = null) {
    if (Live.running) {
        toast("请先停止当前模拟")
        return
    }
    val point =
        initial ?: if (Draft.mode == Mode.ROUTE) scene.center else Draft.point ?: scene.center
    val ctx = this
    val sheet = Sheet(this, "输入坐标")
    var index = 0
    val lat = input("纬度，例如 31.2304", p, point.lat.toString(), true)
    val lon = input("经度，例如 121.4737", p, point.lon.toString(), true)
    fun done() {
        val a = lat.text.toString().trim().toDoubleOrNull()
        val b = lon.text.toString().trim().toDoubleOrNull()
        if (a == null || b == null || !a.isFinite() || !b.isFinite()) {
            toast("请输入有效的经纬度")
            return
        }
        val source = listOf("WGS84", "GCJ02", "BD09")[index]
        runCatching {
            Geo(Native.ask("convert", js("source" to source, "point" to Geo(a, b).json())))
        }
            .onSuccess { g ->
                sheet.dismiss()
                if (editIndex != null && editIndex in Draft.path.indices) {
                    Draft.change { set(editIndex, g) }
                    Draft.selected = editIndex
                    pathChanged()
                } else choose(g, "坐标位置")
                scene.go(g, if (scene.covers(g)) 16 else maxOf(8, scene.zoom))
            }
            .onFailure { toast(it.message ?: "坐标错误") }
    }
    with(sheet) {
        caption("输入坐标系")
        body.add(segment(listOf("WGS84", "GCJ-02", "BD-09"), 0) { index = it }, h = 46)
        note("GPS 和 GPX 使用 WGS84，高德常用 GCJ-02，百度常用 BD-09。转换结果可能存在偏差。")
        caption("纬度   −90° 至 90°")
        body.add(lat, h = 50)
        caption("经度   −180° 至 180°")
        body.add(lon, h = 50)
        val actions = ctx.row()
        actions.add(
            pill("地图中心", p.primary, p.soft) {
                val mid = scene.center
                val formattedLat = "%.7f".format(java.util.Locale.US, mid.lat)
                val formattedLon = "%.7f".format(java.util.Locale.US, mid.lon)
                lat.setText(formattedLat)
                lon.setText(formattedLon)
                if (index != 0) {
                    dismiss()
                    coordinateDialog(mid, editIndex)
                }
            },
            0,
            FILL,
            1f,
            r = 10,
        )
        actions.add(
            primary(
                if (editIndex != null) "更新节点" else if (Draft.mode == Mode.ROUTE) "添加节点" else "选中位置"
            ) {
                done()
            },
            0,
            FILL,
            1.4f,
        )
        body.add(actions, h = 52, t = 18)
        lon.imeOptions = EditorInfo.IME_ACTION_DONE
        lon.setOnEditorActionListener { _, key, _ ->
            if (key == EditorInfo.IME_ACTION_DONE) {
                done()
                true
            } else false
        }
        show()
    }
}

private val searchWorker = Executors.newSingleThreadExecutor()

private data class Match(val name: String, val geo: Geo, val detail: String, val icon: Icon)

private data class SearchResponse(val rows: List<Match>, val packages: Int, val failed: Int)

internal fun parsePair(text: String): Geo? {
    val parts = text.trim().split(Regex("[,，;；\\s]+"))
    if (parts.size != 2) return null
    val lat = parts[0].toDoubleOrNull() ?: return null
    val lon = parts[1].toDoubleOrNull() ?: return null
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    return Geo(lat, lon)
}

fun MainActivity.searchDialog() {
    if (Live.running) {
        toast("请先停止当前模拟再选择新地点")
        return
    }
    val sheet = Sheet(this, "查找位置", true)
    val field = input("地名或纬度, 经度", p)
    field.imeOptions = EditorInfo.IME_ACTION_SEARCH
    val results = stack()
    val shortcuts = row()
    var generation = 0
    var callback: Runnable? = null
    fun chooseMatch(m: Match) {
        val query = field.text.toString().trim()
        if (query.isNotBlank())
            io.execute { runCatching { Native.ask("queries", js("query" to query)) } }
        sheet.dismiss()
        choose(m.geo, m.name)
        scene.go(m.geo, if (scene.covers(m.geo)) 16 else if (m.icon == Icon.PIN) 8 else 7)
    }
    fun showMatches(response: SearchResponse, query: String) {
        results.removeAllViews()
        if (response.packages == 0) {
            results.add(
                item(Icon.DOWNLOAD, "下载离线地点搜索包", "当前可搜索城市、收藏地点和坐标") {
                    sheet.dismiss()
                    downloads()
                }
            )
        } else if (response.failed > 0) {
            results.add(label("有 ${response.failed} 个搜索包不可用，请重新下载", 13, p.danger), t = 8, b = 8)
        }
        val matches = response.rows
        if (matches.isEmpty())
            results.add(
                label(
                    if (query.isEmpty()) "地图中心附近没有离线地点" else "未找到该地点，可试试更短的名称",
                    14,
                    p.muted,
                    true,
                    true,
                ),
                h = 72,
            )
        matches.forEach { m -> results.add(item(m.icon, m.name, m.detail) { chooseMatch(m) }) }
    }
    fun find(query: String, nearby: Boolean = false) {
        callback?.let { main.removeCallbacks(it) }
        generation++
        val task = generation
        Native.ask("cancelSearch")
        results.removeAllViews()
        if (query.isEmpty() && !nearby) {
            background({ Native.ask("queries").getJSONArray("items") }) { list ->
                if (!sheet.isShowing || task != generation) return@background
                val head = row()
                head.add(label("最近搜索", 14, p.muted, true), 0, WRAP, 1f)
                if (list.length() > 0)
                    head.add(
                        image(Icon.TRASH, p.muted, "清除搜索记录", 11) {
                            background({ Native.ask("queries", js("clear" to true)) }) { find("") }
                        },
                        42,
                        42,
                    )
                results.add(head, h = 44)
                if (list.length() == 0)
                    results.add(label("试试输入城市名称，或下载地点搜索包查找更多地点。", 14, p.muted), t = 6, b = 12)
                for (i in 0 until list.length()) {
                    val text = list.getString(i)
                    results.add(
                        item(Icon.CLOCK, text) {
                            field.setText(text)
                            field.setSelection(text.length)
                        }
                    )
                }
                results.add(
                    item(Icon.DOWNLOAD, "离线地图与搜索包", "无需联网搜索，数据仅在本地读取") {
                        sheet.dismiss()
                        downloads()
                    }
                )
            }
            return
        }
        val center = scene.center
        results.add(label("正在查找…", 14, p.muted, true, true), h = 64)
        callback = Runnable {
            searchWorker.execute {
                val result = runCatching {
                    val matches = mutableListOf<Match>()
                    parsePair(query)?.let { matches.add(Match("坐标位置", it, it.pretty(), Icon.GRID)) }
                    if (query.isNotBlank()) {
                        Native.ask("list", js("favorite" to true)).getJSONArray("items").rows {
                            entry ->
                            if (
                                entry.getInt("count") == 1 &&
                                    entry.getString("name").contains(query, true)
                            )
                                matches.add(
                                    Match(
                                        entry.getString("name"),
                                        Geo(entry),
                                        "已收藏 · " + Geo(entry).pretty(),
                                        Icon.STAR,
                                    )
                                )
                        }
                        Atlas.cities
                            .asSequence()
                            .filter {
                                it.name.contains(query, true) || it.english.contains(query, true)
                            }
                            .take(10)
                            .forEach { city ->
                                matches.add(
                                    Match(
                                        city.name,
                                        city.geo,
                                        "城市 · " + city.geo.pretty(),
                                        Icon.MAP,
                                    )
                                )
                            }
                    }
                    val files = Packages.searchFiles()
                    val rows =
                        Native.ask(
                            "search",
                            js("files" to files, "query" to query, "center" to center.json()),
                        )
                    rows.getJSONArray("items").rows { entry ->
                        matches.add(
                            Match(
                                entry.getString("name"),
                                Geo(entry),
                                "距地图中心 " + distance(entry.getDouble("distance")),
                                Icon.PIN,
                            )
                        )
                    }
                    SearchResponse(
                        matches.distinctBy { it.name to it.geo }.take(42),
                        files.length(),
                        rows.optInt("failed"),
                    )
                }
                main.post {
                    if (sheet.isShowing && generation == task)
                        result.fold(
                            { showMatches(it, query) },
                            {
                                results.removeAllViews()
                                results.add(label(it.message ?: "搜索失败", 14, p.danger))
                            },
                        )
                }
            }
        }
        main.postDelayed(callback!!, if (nearby) 0 else 240)
    }
    field.onChange { find(it.trim()) }
    field.setOnEditorActionListener { _, action, _ ->
        if (action == EditorInfo.IME_ACTION_SEARCH) {
            val query = field.text.toString().trim()
            val pair = parsePair(query)
            if (pair != null) chooseMatch(Match("坐标位置", pair, "", Icon.GRID))
            else {
                find(query)
                getSystemService(InputMethodManager::class.java)
                    .hideSoftInputFromWindow(field.windowToken, 0)
            }
            true
        } else false
    }
    shortcuts.add(
        pill("输入坐标", p.primary, p.soft, Icon.GRID, 14, 14) {
            sheet.dismiss()
            coordinateDialog()
        },
        0,
        FILL,
        1f,
        r = 6,
    )
    shortcuts.add(
        pill("附近地点", p.primary, p.soft, Icon.LOCATE, 14, 14) {
            field.setText("")
            find("", true)
        },
        0,
        FILL,
        1f,
        l = 6,
    )
    sheet.body.add(field, h = 52)
    sheet.body.add(shortcuts, h = 44, t = 10, b = 10)
    sheet.body.add(results)
    sheet.onClosed = {
        generation++
        callback?.let { main.removeCallbacks(it) }
        Native.ask("cancelSearch")
    }
    sheet.show()
    find("")
}
