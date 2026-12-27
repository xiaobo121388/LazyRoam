package app.letang.location

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.os.*
import android.provider.Settings as AndroidSettings
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import kotlin.math.*
import org.json.JSONObject

class MainActivity : Activity() {
    lateinit var p: Palette
        private set

    lateinit var scene: MapScene
        private set

    private lateinit var root: FrameLayout
    private lateinit var bottom: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var downloadChip: LinearLayout
    private lateinit var mapLabel: TextView
    private lateinit var layerText: TextView
    private lateinit var statusLabel: TextView
    private lateinit var title: TextView
    private lateinit var coords: TextView
    private lateinit var star: ImageView
    private lateinit var tabs: FrameLayout
    private lateinit var selection: View
    private val buttons = mutableListOf<LinearLayout>()
    private lateinit var actions: LinearLayout
    private lateinit var stats: LinearLayout
    private lateinit var routeControls: LinearLayout
    private lateinit var quickBar: LinearLayout
    private lateinit var tools: LinearLayout
    private lateinit var runInfo: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var padView: StickPad
    private lateinit var stickSlot: LinearLayout
    private lateinit var sheetHandle: FrameLayout
    private lateinit var locationButton: ImageView
    private var collapsed = false
    private var activeKey = ""
    private var lastTab = -1
    private var mapFlag: Boolean? = null
    private var compact = false
    private var side = 0
    private var started = false
    private var updateVisit: UpdateVisit? = null
    private var updateSheet: Sheet? = null
    private val updateProgress = Runnable {
        if (started && hasWindowFocus()) toast("正在检查更新…")
    }
    private var currentCancel: CancellationSignal? = null
    private var preventDouble = false
    var returnToPermission = false
    var resumeToStart = false
    var locateAfter = false

    override fun onCreate(state: Bundle?) {
        p = Palette(isDark(this))
        setTheme(
            if (p.dark) R.style.Theme_LazyRoam_Dark
            else android.R.style.Theme_Material_Light_NoActionBar
        )
        super.onCreate(state)
        updateVisit = lastNonConfigurationInstance as? UpdateVisit
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val mask =
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.post {
                window.decorView.windowInsetsController?.setSystemBarsAppearance(
                    if (p.dark) 0 else mask,
                    mask,
                )
            }
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    if (p.dark) 0
                    else
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        val config = resources.configuration
        compact = config.screenHeightDp < 560
        if (
            config.screenWidthDp >= 590 &&
                (compact || config.screenWidthDp > config.screenHeightDp * 1.35f)
        ) {
            side = (config.screenWidthDp * .46f).roundToInt().coerceIn(296, 386)
        }
        val gutter = if (side > 0) side + 20 else 0
        root = box()
        root.setBackgroundColor(if (side > 0) p.bg else p.land)
        if (Draft.point == null) {
            Draft.point =
                Geo(
                    prefs.getString("pointLat", null)?.toDoubleOrNull() ?: 31.2304,
                    prefs.getString("pointLon", null)?.toDoubleOrNull() ?: 121.4737,
                )
            Draft.name = prefs.getString("pointName", "上海市").orEmpty()
        }
        scene = MapScene(this)
        root.place(scene, FILL, FILL, r = gutter)
        // Keep system icons legible without making the entire map opaque.
        val shade =
            android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(p.paper.fade(.98f), p.paper.fade(.84f), p.paper.fade(0f)),
            )
        root.place(box().apply { background = shade }, FILL, 114, r = gutter)
        val foreground =
            box().apply {
                clipChildren = false
                clipToPadding = false
            }
        root.place(foreground, FILL, FILL)
        foreground.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars =
                    insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            insets
        }
        setContentView(root)
        val large = resources.configuration.screenWidthDp >= 620
        val width = if (large && side == 0) 398 else FILL
        val head =
            stack().apply {
                clipChildren = false
                clipToPadding = false
            }
        val bar =
            row().apply {
                clipChildren = false
                clipToPadding = false
            }
        val search =
            row().apply {
                background = surface(p.paper, 26)
                elevation = dp(5f)
                pad(5, 0)
                add(image(Icon.SEARCH, p.muted, "搜索", 11), 44, 44)
                val hint =
                    if (config.fontScale > 1.15f || config.screenWidthDp < 360 || side > 0) "搜索地点"
                    else "搜索地点或输入坐标"
                add(label(hint, 16, p.hint).oneLine(), 0, FILL, 1f)
                add(box().apply { background = solid(p.rule, 1) }, 1, 20, r = 1)
                add(image(Icon.GRID, p.primary, "输入坐标", 10) { coordinateDialog() }, 44, 44)
                contentDescription = "搜索地点"
                setOnClickListener { searchDialog() }
            }
        bar.add(search, 0, 52, 1f, r = 11)
        bar.add(
            image(Icon.MENU, p.text, "打开菜单", 14, p.paper, 28) { menu() }
                .apply { elevation = dp(5f) },
            52,
            52,
        )
        head.add(bar)
        downloadChip =
            row().apply {
                elevation = dp(2f)
                background = surface(p.paper.fade(.97f), 20)
                space(11, 0, 9, 0)
                add(image(Icon.LAYERS, p.primary, "", 0), 16, 16, r = 6)
                mapLabel = label("离线概览", 13, p.text, true)
                add(mapLabel, WRAP)
                add(image(Icon.NEXT, p.muted, "", 1), 16, 16, l = 4)
                setOnClickListener { downloads() }
                contentDescription = "离线地图"
            }
        head.add(downloadChip, WRAP, 34, t = 11)
        foreground.place(
            head,
            width,
            WRAP,
            Gravity.TOP or Gravity.START,
            l = 16,
            t = 10,
            r = 16 + gutter,
        )

        bottom =
            stack().apply {
                clipChildren = false
                clipToPadding = false
            }
        tools =
            stack().apply {
                clipChildren = false
                clipToPadding = false
                val zoom =
                    stack().apply {
                        background = solid(p.paper, 24)
                        elevation = dp(4f)
                        add(
                            image(Icon.PLUS, p.text, "放大地图", 13) {
                                scene.map.model.mapViewPosition.zoomIn()
                            },
                            46,
                            46,
                        )
                        add(box().apply { background = solid(p.rule, 0) }, 24, 1, l = 11)
                        add(
                            image(Icon.MINUS, p.text, "缩小地图", 13) {
                                scene.map.model.mapViewPosition.zoomOut()
                            },
                            46,
                            46,
                        )
                    }
                add(zoom, 46, 93, b = 10)
                locationButton =
                    image(Icon.LOCATE, p.primary, "回到当前位置", 11, p.paper, 25) { locate() }
                        .apply { elevation = dp(4f) }
                add(locationButton, 46, 46)
            }
        val toolFrame =
            box().apply {
                clipChildren = false
                clipToPadding = false
            }
        layerText =
            label("© Natural Earth", 10, p.text, true).apply {
                background = solid(p.paper.fade(.82f), 7)
                pad(6, 4)
                setOnClickListener { about() }
            }
        toolFrame.place(layerText, WRAP, WRAP, Gravity.START or Gravity.BOTTOM, l = 4)
        toolFrame.place(tools, WRAP, WRAP, Gravity.END or Gravity.BOTTOM, r = 5)
        if (side > 0)
            foreground.place(
                toolFrame,
                FILL,
                WRAP,
                Gravity.BOTTOM or Gravity.START,
                l = 10,
                b = 10,
                r = gutter + 8,
            )
        else bottom.add(toolFrame, b = 12)
        panel =
            stack().apply {
                background = solid(p.paper, 28)
                elevation = dp(9f)
                space(if (compact) 12 else 18, 0, if (compact) 12 else 18, if (compact) 10 else 17)
            }
        sheetHandle = box()
        sheetHandle.place(
            box().apply { background = solid(p.hint.fade(.34f), 4) },
            38,
            4,
            Gravity.CENTER,
        )
        sheetHandle.contentDescription = "收起或展开控制面板"
        sheetHandle.setOnClickListener { collapse(!collapsed) }
        installDrag()
        panel.add(sheetHandle, h = if (compact) 19 else 25)
        val headline = row()
        val text = stack()
        title = label("", 21, p.text, true).oneLine()
        coords =
            label("", 13, p.muted).oneLine().apply {
                typeface =
                    android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
                letterSpacing = .012f
                // Fit the full coordinates beside the status badge on narrow / large-text screens.
                setHorizontallyScrolling(false)
                setAutoSizeTextTypeUniformWithConfiguration(
                    10,
                    13,
                    1,
                    android.util.TypedValue.COMPLEX_UNIT_SP,
                )
            }
        text.add(title)
        text.add(coords, t = 5)
        text.setOnClickListener {
            if (Live.running) Live.fix?.let { scene.followNow(it.geo) }
            else if (Draft.mode == Mode.ROUTE) {
                if (Draft.path.isNotEmpty()) scene.fit(Draft.path) else coordinateDialog()
            } else coordinateDialog()
        }
        headline.add(text, 0, WRAP, 1f)
        statusLabel =
            label("模拟中", 13, p.green, true, true).apply {
                background = solid(p.green.fade(.12f), 20)
                pad(10, 7)
            }
        headline.add(statusLabel, WRAP, WRAP, l = 4)
        star = image(Icon.STAR, p.muted, "收藏", 11, p.faint, 22) { saveDialog() }
        headline.add(star, 44, 44, l = 6)
        headline.minimumHeight = dp(56)
        panel.add(headline, h = WRAP)
        val switch = row()
        tabs =
            box().apply {
                background = solid(p.faint, 17)
                pad(4)
            }
        selection =
            box().apply {
                background = solid(p.paper, 13, p.rule.fade(.35f))
                elevation = dp(1f)
            }
        tabs.place(selection, 1, FILL)
        Mode.entries.forEach { mode ->
            val button =
                row().apply {
                    gravity = Gravity.CENTER
                    isFocusable = true
                    contentDescription = mode.title
                    add(image(mode.icon, p.muted, "", 0), 18, 18)
                    add(label(mode.title, 15, p.muted, true), WRAP, WRAP, l = 6)
                    setOnClickListener { switchMode(mode) }
                }
            buttons.add(button)
            switch.add(button, 0, FILL, 1f)
        }
        switch.elevation = dp(2f)
        tabs.place(switch, FILL, FILL)
        tabs.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) moveTab(false)
        }
        panel.add(tabs, h = if (compact) 44 else 48, t = if (compact) 6 else 14)
        routeControls = row()
        panel.add(routeControls, h = 42, t = 10)
        quickBar = row()
        panel.add(quickBar, h = 40, t = 8)
        runInfo = stack()
        stats = row()
        runInfo.add(stats, h = 50)
        progress =
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 10000
                progressTintList = android.content.res.ColorStateList.valueOf(p.primary)
            }
        runInfo.add(progress, h = 8, t = 6)
        panel.add(runInfo, t = 10)
        stickSlot = row().apply { gravity = Gravity.CENTER }
        padView = StickPad(this, p)
        stickSlot.add(padView, 132, 132)
        panel.add(stickSlot, t = 8)
        actions = row()
        panel.add(actions, h = if (compact) 48 else 52, t = if (compact) 8 else 14)
        if (side > 0) {
            val viewport =
                ScrollView(this).apply {
                    clipToPadding = false
                    isVerticalScrollBarEnabled = false
                    addView(panel, FrameLayout.LayoutParams(FILL, WRAP))
                }
            bottom.add(viewport)
            foreground.place(
                bottom,
                side,
                WRAP,
                Gravity.END or Gravity.CENTER_VERTICAL,
                r = 10,
                b = 4,
                t = 4,
            )
        } else {
            bottom.add(panel)
            foreground.place(
                bottom,
                width,
                WRAP,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                l = 12,
                b = if (compact) 4 else 12,
                r = 12,
            )
        }
        scene.onViewChanged = { mapState() }
        mapState()
        update()
        if (Draft.mode == Mode.ROUTE) {
            measurePath()
            if (!Live.running) focusRouteWhenLaidOut()
        }
        if (state == null) panel.appear(24)
        if (Build.VERSION.SDK_INT >= 33)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                leave()
            }
    }

    // API 33+ uses the OnBackInvokedCallback above. 29–32 still dispatch to onBackPressed.
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        leave()
    }

    private fun leave() {
        if (!collapsed) collapse(true) else moveTaskToBack(true)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun installDrag() {
        var start = 0f
        sheetHandle.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    start = e.rawY
                    panel.animate().cancel()
                }
                MotionEvent.ACTION_MOVE ->
                    panel.translationY = ((e.rawY - start) * .6f).coerceIn(-dp(24f), dp(80f))
                MotionEvent.ACTION_UP -> {
                    val delta = e.rawY - start
                    if (abs(delta) > dp(16f)) collapse(delta > 0) else v.performClick()
                    panel.animate().translationY(0f).setDuration(190).start()
                }
                MotionEvent.ACTION_CANCEL ->
                    panel.animate().translationY(0f).setDuration(190).start()
            }
            true
        }
    }

    private fun collapse(value: Boolean) {
        if (value == collapsed) return
        val old = panel.height
        collapsed = value
        update()
        panel.addOnLayoutChangeListener(
            object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View,
                    l: Int,
                    t: Int,
                    r: Int,
                    b: Int,
                    ol: Int,
                    ot: Int,
                    or: Int,
                    ob: Int,
                ) {
                    v.removeOnLayoutChangeListener(this)
                    v.translationY = (v.height - old).toFloat() * .6f
                    v.animate()
                        .translationY(0f)
                        .setInterpolator(DecelerateInterpolator())
                        .setDuration(220)
                        .start()
                }
            }
        )
    }

    private fun mapState() {
        if (!::layerText.isInitialized) return
        val flag = scene.detailed
        if (flag == mapFlag) return
        mapFlag = flag
        mapLabel.text = if (flag) "离线街道" else "离线概览"
        layerText.text = if (flag) "© OpenStreetMap 贡献者" else "© Natural Earth"
    }

    private fun moveTab(animate: Boolean) {
        val n = Draft.mode.ordinal
        val width = (tabs.width - tabs.paddingLeft - tabs.paddingRight) / 3
        if (width <= 0) return
        if (selection.width != width)
            selection.layoutParams = selection.layoutParams.apply { this.width = width }
        val target = (width * n).toFloat()
        selection.animate().cancel()
        if (animate)
            selection
                .animate()
                .translationX(target)
                .setInterpolator(DecelerateInterpolator(2f))
                .setDuration(230)
                .start()
        else selection.translationX = target
        buttons.forEachIndexed { i, b ->
            val c = if (n == i) p.primary else p.muted
            (b.getChildAt(0) as ImageView).setColorFilter(c)
            (b.getChildAt(1) as TextView).setTextColor(c)
            b.isSelected = n == i
        }
        lastTab = n
    }

    fun switchMode(mode: Mode) {
        if (Live.running || Draft.mode == mode) return
        cancelLocate()
        Draft.mode = mode
        Draft.detach()
        if (mode == Mode.ROUTE) measurePath()
        scene.drawDraft()
        update()
    }

    fun choose(point: Geo, name: String) {
        cancelLocate()
        if (Live.running) {
            toast("请先停止当前模拟")
            return
        }
        if (Draft.mode == Mode.ROUTE) {
            if (Draft.path.size >= 50000) {
                toast("节点已达上限")
                return
            }
            Draft.change { add(point) }
            measurePath()
        } else {
            Draft.detach()
            Draft.point = point
            Draft.name = name
        }
        if (collapsed) collapse(false)
        scene.drawDraft()
        update()
    }

    fun measurePath() {
        val version = ++Draft.revision
        val points = Draft.path.toList()
        val repeat = Draft.repeat
        Draft.measuring = points.size >= 2
        if (!Draft.measuring) {
            Draft.total = 0.0
            return
        }
        geoWorker.execute {
            if (version != Draft.revision) return@execute
            val result = runCatching {
                Native.ask("measure", js("points" to points.pointsJson(), "repeat" to repeat))
                    .getDouble("distance")
            }
            main.post {
                if (version != Draft.revision || isDestroyed) return@post
                Draft.measuring = false
                Draft.total = result.getOrDefault(0.0)
                result.exceptionOrNull()?.message?.let(::toast)
                update()
            }
        }
    }

    fun loaded(row: JSONObject) {
        cancelLocate()
        if (Live.running) {
            toast("请先停止模拟")
            return
        }
        Draft.load(row)
        if (Draft.mode == Mode.ROUTE) measurePath()
        if (Draft.mode == Mode.ROUTE) focusRouteWhenLaidOut()
        else Draft.point?.let { scene.go(it, if (scene.covers(it)) 16 else 8, false) }
        scene.drawDraft()
        collapsed = false
        update()
    }

    private fun focusRouteWhenLaidOut() {
        // Wait for the editing tools to have their final height, including font scaling.
        root.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    if (!isDestroyed && Draft.mode == Mode.ROUTE && !Live.running)
                        scene.fit(Draft.path)
                    return true
                }
            }
        )
    }

    fun visibleMapArea(): android.graphics.Rect {
        val origin = IntArray(2)
        val panelPos = IntArray(2)
        val chipPos = IntArray(2)
        scene.getLocationOnScreen(origin)
        panel.getLocationOnScreen(panelPos)
        downloadChip.getLocationOnScreen(chipPos)
        val top = chipPos[1] + downloadChip.height - origin[1]
        val low = if (side > 0) scene.height - dp(30) else panelPos[1] - origin[1] - dp(10)
        return android.graphics.Rect(
            dp(18),
            top + dp(12),
            scene.width - dp(65),
            max(top + dp(64), low),
        )
    }

    private fun View.show(yes: Boolean) {
        visibility = if (yes) View.VISIBLE else View.GONE
    }

    fun update() {
        if (isDestroyed || !::actions.isInitialized) return
        val active = Live.running
        val fix = Live.fix
        val mode = Draft.mode
        val route = mode == Mode.ROUTE
        val stick = mode == Mode.STICK
        val hasOverlay = Live.service?.overlayVisible == true
        val titleText =
            when {
                active -> Live.trip?.name.orEmpty()
                route ->
                    if (Draft.path.isEmpty()) "点击地图添加起点"
                    else Draft.routeName.ifBlank { "自定义路线" } + " · ${Draft.path.size} 点"
                else -> Draft.title
            }
        if (title.text.toString() != titleText) title.text = titleText
        val coordText =
            when {
                fix != null -> fix.geo.label()
                route && Draft.path.size < 2 ->
                    if (Draft.path.isEmpty()) "也可以从收藏或 GPX 文件导入" else "继续选点，拖动节点调整位置"
                route && Draft.measuring -> "正在计算…"
                route ->
                    distance(Draft.total) +
                        "  ·  预计 " +
                        elapsed((Draft.total / Settings.speed * 1000).toLong())
                else -> Draft.point?.label().orEmpty()
            }
        if (coords.text.toString() != coordText) coords.text = coordText
        statusLabel.show(active)
        if (active) {
            val status =
                when {
                    fix == null -> "启动中"
                    fix.locked &&
                        !fix.paused &&
                        fix.strength > 0f &&
                        (resources.configuration.screenWidthDp < 385 ||
                            resources.configuration.fontScale > 1.1f) -> "已锁定"
                    else -> fix.status
                }
            if (statusLabel.text != status) statusLabel.text = status
        }
        star.show(!active)
        star.setImageResource(if (Draft.savedId > 0) Icon.FAVORITE.id else Icon.STAR.id)
        star.setColorFilter(if (Draft.savedId > 0) p.primary else p.muted)
        star.isEnabled = !route || Draft.path.size >= 2
        star.alpha = if (star.isEnabled) 1f else .4f
        tabs.show(!active && !collapsed)
        if (lastTab != mode.ordinal) moveTab(lastTab >= 0)
        routeControls.show(!active && !collapsed && route)
        quickBar.show(!collapsed && (route || stick) && fix?.completed != true)
        runInfo.show(
            !collapsed && active && mode != Mode.FIXED && fix != null && !(compact && stick)
        )
        stickSlot.show(!collapsed && stick && active && !hasOverlay && fix?.paused == false)
        if (stick) padView.render(fix)
        actions.show(!collapsed || active)
        tools.show(!compact || side > 0 || collapsed)
        val key =
            listOf(
                    active,
                    fix?.paused,
                    fix?.completed,
                    fix?.locked,
                    Draft.lockNextStick,
                    mode,
                    hasOverlay,
                    Draft.repeat,
                    Settings.speed,
                    Settings.preset,
                    Draft.selected,
                    Draft.path.size,
                    Draft.undo.size,
                    collapsed,
                )
                .joinToString()
        if (key != activeKey) {
            activeKey = key
            buildActions(fix)
        }
        if (route && !active) {
            val allow = Draft.total > 0.0 && !Draft.measuring
            actions.getChildAt(0)?.apply {
                isEnabled = allow
                alpha = if (allow) 1f else .5f
            }
        }
        if (fix != null) {
            if (stats.childCount == 3) {
                val labels =
                    listOf(distance(fix.distance), elapsed(fix.elapsed), speedLabel(fix.speed))
                labels.forEachIndexed { i, v ->
                    val label = (stats.getChildAt(i) as LinearLayout).getChildAt(1) as TextView
                    if (label.text.toString() != v) label.text = v
                }
            }
            progress.show(route && fix.total > 0)
            if (fix.total > 0) {
                val part = if (Draft.repeat) fix.distance % fix.total else fix.distance
                progress.setProgress(
                    (part / fix.total * 10000).roundToInt().coerceIn(0, 10000),
                    true,
                )
            }
        }
        scene.updateFix(fix)
    }

    private fun buildActions(fix: Fix?) {
        val active = Live.running
        val mode = Draft.mode
        actions.removeAllViews()
        quickBar.removeAllViews()
        routeControls.removeAllViews()
        if (stats.childCount == 0)
            listOf("里程", "时长", "速度").forEach { key ->
                stats.add(
                    stack().apply {
                        add(label(key, 12, p.muted))
                        add(label("—", 17, p.text, true).oneLine(), t = 4)
                    },
                    0,
                    WRAP,
                    1f,
                )
            }
        if (mode != Mode.FIXED) {
            val preset = Settings.modes[Settings.preset]
            val smallStick =
                mode == Mode.STICK &&
                    (side > 0 ||
                        resources.configuration.screenWidthDp < 385 ||
                        resources.configuration.fontScale > 1.1f)
            val speedButton =
                pill(
                    if (smallStick) speedLabel(Settings.speed)
                    else preset + "  " + speedLabel(Settings.speed),
                    p.primary,
                    p.soft,
                    if (smallStick) null else Icon.SPEED,
                    14,
                    13,
                ) {
                    speedDialog()
                }
            if (mode == Mode.STICK) {
                speedButton.pad(if (smallStick) 4 else 8, 0)
                speedButton.contentDescription = "$preset  " + speedLabel(Settings.speed)
                speedButton.setHorizontallyScrolling(false)
                speedButton.setAutoSizeTextTypeUniformWithConfiguration(
                    10,
                    13,
                    1,
                    android.util.TypedValue.COMPLEX_UNIT_SP,
                )
            }
            quickBar.add(speedButton, 0, FILL, 1f)
            if (mode == Mode.ROUTE && !active) {
                quickBar.add(
                    pill(
                        if (Draft.repeat) "循环中" else "循环",
                        if (Draft.repeat) p.primary else p.muted,
                        if (Draft.repeat) p.soft else p.faint,
                        Icon.LOOP,
                        14,
                        13,
                    ) {
                        Draft.repeat = !Draft.repeat
                        measurePath()
                        scene.drawDraft()
                        update()
                    },
                    WRAP,
                    FILL,
                    l = 8,
                )
            } else if (mode == Mode.STICK) {
                val overlay = Live.service?.overlayVisible == true
                val locked = fix?.locked ?: Live.trip?.locked ?: Draft.lockNextStick
                val lock =
                    lockButton(p, locked) { enabled ->
                        if (Live.running) Live.service?.lockStick(enabled)
                        else {
                            Draft.lockNextStick = enabled
                            update()
                        }
                    }
                lock.isEnabled = !active || fix != null
                quickBar.add(lock, WRAP, FILL, l = 8)
                val overlayLabel = if (overlay) "隐藏悬浮" else "悬浮摇杆"
                quickBar.add(
                    image(
                            Icon.OVERLAY,
                            if (overlay) p.primaryText else p.primary,
                            overlayLabel,
                            10,
                            if (overlay) p.primary else p.soft,
                            14,
                        ) {
                            if (!AndroidSettings.canDrawOverlays(this)) overlaySettings()
                            else if (!active) toast("开始模拟后自动显示悬浮摇杆")
                            else Live.service?.showStick(!overlay)
                        }
                        .apply { tooltipText = overlayLabel },
                    40,
                    40,
                    l = 8,
                )
            }
            quickBar.add(
                image(Icon.TUNE, p.muted, "运动参数", 10, p.faint, 14) { parameters() },
                40,
                40,
                l = 8,
            )
        }
        if (mode == Mode.ROUTE && !active) {
            fun tool(
                icon: Icon,
                description: String,
                enabled: Boolean = true,
                callback: () -> Unit,
            ) {
                routeControls.add(
                    image(icon, p.muted, description, 10, p.faint, 14, callback).apply {
                        isEnabled = enabled
                        alpha = if (enabled) 1f else .4f
                    },
                    42,
                    42,
                    r = 7,
                )
            }
            tool(Icon.UNDO, "撤销", Draft.undo.isNotEmpty()) {
                Draft.path.clear()
                Draft.path.addAll(Draft.undo.removeLast())
                Draft.selected = Draft.path.lastIndex
                Draft.detach()
                pathChanged()
            }
            tool(Icon.TRASH, "删除所选节点", Draft.selected in Draft.path.indices) {
                Draft.change { removeAt(Draft.selected) }
                pathChanged()
            }
            routeControls.add(
                pill("节点", p.text, p.faint, corner = 14, font = 14) { nodes() },
                0,
                FILL,
                1f,
            )
            routeControls.add(
                pill("GPX", p.primary, p.soft, corner = 14, font = 14) { gpxOptions() },
                0,
                FILL,
                1f,
                l = 7,
            )
        }
        if (!active) {
            val start =
                row().apply {
                    gravity = Gravity.CENTER
                    background = surface(p.primary, 18)
                    add(image(Icon.PLAY, p.primaryText, "", 1), 20, 20, r = 8)
                    add(
                        label(if (mode == Mode.ROUTE) "开始回放" else "开始模拟", 17, p.primaryText, true),
                        WRAP,
                        WRAP,
                    )
                    contentDescription = if (mode == Mode.ROUTE) "开始回放" else "开始模拟"
                    setOnClickListener { startSimulation() }
                    isFocusable = true
                }
            actions.add(start, 0, FILL, 1f)
            actions.add(
                image(Icon.BOOK, p.primary, "收藏与历史", 14, p.soft, 18) { library() },
                52,
                52,
                l = 10,
            )
        } else {
            if (mode != Mode.FIXED && fix != null && !fix.completed) {
                actions.add(
                    primary(if (fix.paused) "继续" else "暂停") {
                        Live.service?.control(if (fix.paused) "resume" else "pause")
                    },
                    0,
                    FILL,
                    1f,
                    r = 10,
                )
            }
            actions.add(
                pill("停止模拟", p.danger, p.danger.fade(.12f), corner = 17, font = 16) {
                    Live.service?.control("stop")
                },
                0,
                FILL,
                1f,
            )
        }
    }

    fun pathChanged() {
        measurePath()
        scene.drawDraft()
        update()
    }

    fun startSimulation() {
        if (Live.running || preventDouble) return
        cancelLocate()
        if (Draft.points.isEmpty()) {
            toast("请选择目标位置")
            return
        }
        if (Draft.mode == Mode.ROUTE && (Draft.measuring || Draft.total <= 0.0)) {
            toast("请添加不同的路线节点")
            return
        }
        if (
            !Live.hasLocation(this) ||
                !Live.allowed(this) ||
                !getSystemService(LocationManager::class.java).isLocationEnabled
        ) {
            permissions(true)
            return
        }
        preventDouble = true
        main.postDelayed({ preventDouble = false }, 600)
        val task = Draft.trip().copy(locked = Draft.mode == Mode.STICK && Draft.lockNextStick)
        Draft.lockNextStick = false
        Live.start(this, task)
    }

    override fun onStart() {
        super.onStart()
        val visit = updateVisit ?: UpdateVisit().also { updateVisit = it }
        visit.onReady = ::presentAppUpdate
        visit.check()
    }

    override fun onRetainNonConfigurationInstance(): Any? = updateVisit

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) presentAppUpdate()
    }

    fun checkAppUpdate() {
        val visit = updateVisit ?: return
        main.removeCallbacks(updateProgress)
        if (visit.pending == null) main.postDelayed(updateProgress, 600)
        visit.check(manual = true)
    }

    private fun presentAppUpdate() {
        val visit = updateVisit ?: return
        val result = visit.pending ?: return
        main.removeCallbacks(updateProgress)
        // Other sheets and system permission prompts take focus. Wait for them to close.
        if (!started || !hasWindowFocus() || isFinishing || isDestroyed || updateSheet != null)
            return
        if (result is UpdateResult.Available) {
            val sheet = releaseNotice(result.release)
            updateSheet = sheet
            sheet.onClosed = {
                visit.dismiss()
                updateSheet = null
            }
            sheet.show()
        } else {
            visit.dismiss()
            toast(
                if (result == UpdateResult.Current) "已是最新版本 · v${BuildConfig.VERSION_NAME}"
                else "暂时无法检查更新，请稍后重试"
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (isDark(this) != p.dark) {
            recreate()
            return
        }
        TestProviders.recoverIfIdle()
        started = true
        scene.active(true)
        scene.reload()
        background({ Packages.recover() }) { scene.reload() }
        Live.listener = { if (started) update() }
        scene.drawDraft()
        update()
        if (returnToPermission) {
            returnToPermission = false
            main.post { if (!isFinishing && !isDestroyed) permissions(resumeToStart) }
        }
        if (locateAfter && Live.hasLocation(this)) {
            locateAfter = false
            locate()
        }
        main.post { presentAppUpdate() }
    }

    override fun onPause() {
        Live.listener = null
        started = false
        cancelLocate()
        scene.active(false)
        scene.remember()
        padView.release()
        Draft.point?.let {
            prefs
                .edit()
                .putString("pointLat", it.lat.toString())
                .putString("pointLon", it.lon.toString())
                .putString("pointName", Draft.name)
                .apply()
        }
        super.onPause()
    }

    override fun onStop() {
        main.removeCallbacks(updateProgress)
        updateVisit?.onReady = null
        updateSheet?.onClosed = null
        updateSheet?.dismiss()
        updateSheet = null
        if (!isChangingConfigurations) updateVisit = null
        super.onStop()
    }

    override fun onDestroy() {
        currentCancel?.cancel()
        scene.dispose()
        super.onDestroy()
    }

    private fun cancelLocate() {
        val previous = currentCancel ?: return
        currentCancel = null
        previous.cancel()
        locationButton.alpha = 1f
    }

    private fun locate() {
        Live.fix?.let {
            scene.followNow(it.geo)
            return
        }
        if (!Live.hasLocation(this)) {
            locateAfter = true
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ),
                101,
            )
            return
        }
        val manager = getSystemService(LocationManager::class.java)
        if (!manager.isLocationEnabled) {
            startActivity(Intent(AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS))
            return
        }
        val fine =
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        val sources =
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
                (fine || it != LocationManager.GPS_PROVIDER) && manager.isProviderEnabled(it)
            }
        @Suppress("DEPRECATION")
        fun isReal(location: android.location.Location): Boolean =
            if (Build.VERSION.SDK_INT >= 31) !location.isMock else !location.isFromMockProvider
        val fallback =
            sources
                .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
                .filter(::isReal)
                .maxByOrNull { it.elapsedRealtimeNanos }
        fun found(location: android.location.Location?) {
            if (isDestroyed || Live.running) return
            if (location == null) {
                toast("尚未获得设备位置，可输入坐标或在地图上选点")
                return
            }
            val point = Geo(location.latitude, location.longitude)
            scene.go(point, if (scene.covers(point)) 16 else 9)
            choose(point, "当前位置")
        }
        cancelLocate()
        if (sources.isNotEmpty()) {
            val signal = CancellationSignal()
            currentCancel = signal
            locationButton.alpha = .55f
            fun finishRequest(location: android.location.Location?) {
                if (currentCancel !== signal) return
                cancelLocate()
                found(location?.takeIf(::isReal) ?: fallback)
            }
            main.postDelayed(
                {
                    if (currentCancel === signal) {
                        finishRequest(null)
                    }
                },
                7000,
            )
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    manager.getCurrentLocation(sources.first(), signal, mainExecutor) { loc ->
                        finishRequest(loc)
                    }
                } else {
                    val listener =
                        object : android.location.LocationListener {
                            override fun onLocationChanged(location: android.location.Location) =
                                finishRequest(location)

                            override fun onProviderDisabled(provider: String) = finishRequest(null)

                            override fun onProviderEnabled(provider: String) = Unit

                            @Deprecated("Legacy Android location callback")
                            override fun onStatusChanged(
                                provider: String?,
                                status: Int,
                                extras: Bundle?,
                            ) = Unit
                        }
                    signal.setOnCancelListener { runCatching { manager.removeUpdates(listener) } }
                    @Suppress("DEPRECATION")
                    manager.requestSingleUpdate(sources.first(), listener, mainLooper)
                }
            } catch (_: SecurityException) {
                finishRequest(null)
            } catch (_: IllegalArgumentException) {
                finishRequest(null)
            }
        } else found(fallback)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && !Live.hasLocation(this)) {
            locateAfter = false
            toast("可在系统设置中允许位置访问")
        } else if (requestCode == 101 && locateAfter && started) {
            locateAfter = false
            locate()
        }
    }

    @Deprecated("System file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK) data?.data?.let { fileReceived(requestCode, it) }
        else if (requestCode == GPX_WRITE) discardPending()
    }
}
