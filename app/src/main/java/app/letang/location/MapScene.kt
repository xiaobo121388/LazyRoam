package app.letang.location

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import kotlin.math.*
import org.mapsforge.core.graphics.Canvas as MapCanvas
import org.mapsforge.core.model.*
import org.mapsforge.core.model.Point as MapPoint
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.cache.InMemoryTileCache
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.reader.MapFile

@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class MapScene(private val host: MainActivity) : FrameLayout(host) {
    private val p = host.p
    // Mapsforge caches the density process-wide. Android can change it without killing the app.
    val map = run {
        org.mapsforge.map.model.DisplayModel.setDeviceScaleFactor(resources.displayMetrics.density)
        MapView(host)
    }
    private val overview = Overview(p)
    private val selection = Selection()
    private val marker = Marker()
    private var detail: TileRendererLayer? = null
    private var generation = -1
    private var disposed = false
    private var touchIndex = -1
    private var original: Geo? = null
    private var follow = false
    private var beforeDrag: List<Geo>? = null
    var onViewChanged: (() -> Unit)? = null
    val zoom
        get() = map.model.mapViewPosition.zoomLevel.toInt()

    val center
        get() = Geo(map.model.mapViewPosition.center)

    val detailed
        get() = zoom >= 8 && covers(center)

    fun covers(at: Geo) = overview.areas.any { it.contains(at.lat, at.lon) }

    private val invalidateCamera = Runnable {
        if (!disposed) {
            marker.position()
            onViewChanged?.invoke()
        }
    }

    init {
        map.setBuiltInZoomControls(false)
        map.setMapScaleBar(null)
        map.setZoomLevelMin(2)
        map.setZoomLevelMax(20)
        map.model.displayModel.backgroundColor = p.land
        // Keep the whole viewport covered when the center is raised above the controls.
        map.model.frameBufferModel.overdrawFactor =
            if (resources.configuration.screenHeightDp < 530) 1.06 else 1.23
        map.setMapViewCenterY(if (resources.configuration.screenHeightDp < 530) .49f else .395f)
        val point =
            Geo(
                prefs.getString("mapLat", null)?.toDoubleOrNull() ?: 31.2304,
                prefs.getString("mapLon", null)?.toDoubleOrNull() ?: 121.4737,
            )
        map.model.mapViewPosition.setMapPosition(
            MapPosition(point.ll(), prefs.getInt("zoom", 6).toByte()),
            false,
        )
        map.addLayer(overview)
        map.addLayer(selection)
        map.model.mapViewPosition.addObserver {
            main.removeCallbacks(invalidateCamera)
            main.post(invalidateCamera)
        }
        map.setOnTouchListener { _, e -> drag(e) }
        place(map, FILL, FILL)
        // Animate a small overlay rather than repainting a screen-sized map bitmap.
        place(marker, 88, 88)
        marker.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> marker.position() }
        reload()
    }

    fun reload() {
        if (disposed || generation == Packages.revision) return
        val version = Packages.revision
        generation = version
        mapWorker.execute {
            val files = mutableListOf<MapFile>()
            val areas = mutableListOf<BoundingBox>()
            for (f in Packages.paths("map")) {
                runCatching {
                    val source = MapFile(f, "zh")
                    source.restrictToZoomRange(8, 20)
                    files.add(source)
                    areas.add(source.boundingBox())
                }
                    .onFailure { toast("部分离线地图无法打开，请重新下载") }
            }
            val store =
                if (files.size == 1) files.single()
                else
                    MultiMapDataStore(MultiMapDataStore.DataPolicy.DEDUPLICATE).apply {
                        files.forEach { addMapDataStore(it, false, false) }
                    }
            val theme = if (areas.isNotEmpty()) StreetStyle(p) else null
            main.post {
                if (disposed || generation != version) {
                    store.close()
                    return@post
                }
                detail?.let { layer ->
                    map.layerManager.layers.remove(layer)
                    layer.onDestroy()
                    layer.tileCache.destroy()
                }
                detail = null
                overview.areas = areas
                if (theme != null) {
                    val metrics = resources.displayMetrics
                    val minTiles =
                        AndroidUtil.getMinimumCacheSize(
                            map.model.displayModel.tileSize,
                            map.model.frameBufferModel.overdrawFactor,
                            metrics.widthPixels,
                            metrics.heightPixels,
                        )
                    // Keep a spare strip of tiles while the frame buffer changes zoom or density.
                    val cache = InMemoryTileCache((minTiles + 4).coerceAtLeast(16))
                    detail =
                        AndroidUtil.createTileRendererLayer(
                            cache,
                            map.model.mapViewPosition,
                            store,
                            theme,
                            true,
                            true,
                            false,
                        )
                    map.layerManager.layers.add(1, detail!!)
                } else store.close()
                overview.requestRedraw()
                onViewChanged?.invoke()
            }
        }
    }

    fun go(point: Geo, newZoom: Int = zoom, animated: Boolean = true) {
        val target = newZoom.coerceIn(2, 20).toByte()
        val pos = map.model.mapViewPosition
        if (
            animated &&
                ValueAnimator.areAnimatorsEnabled() &&
                zoom == newZoom &&
                abs(center.lon - point.lon) < 10.0
        )
            pos.animateTo(point.ll())
        else pos.setMapPosition(MapPosition(point.ll(), target), false)
    }

    fun fit(items: List<Geo>) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            go(items[0], if (covers(items[0])) 16 else 7)
            return
        }
        val south = items.minOf { it.lat }
        val north = items.maxOf { it.lat }
        val west = items.minOf { it.lon }
        val east = items.maxOf { it.lon }
        val tile = map.model.displayModel.tileSize
        val w = (xWorld(east) - xWorld(west)).coerceAtLeast(1e-9)
        val h = (yWorld(south) - yWorld(north)).coerceAtLeast(1e-9)
        val safe = host.visibleMapArea()
        val z =
            floor(
                    log2(
                        min(
                            max(120, safe.width()) * .88 / (w * tile),
                            max(60, safe.height()) * .75 / (h * tile),
                        )
                    )
                )
                .toInt()
                .coerceIn(2, 18)
        val size = (tile.toLong() shl z).toDouble()
        val cy =
            (yWorld(south) + yWorld(north)) / 2 -
                (safe.exactCenterY() - height * map.mapViewCenterY) / size
        val lat = Math.toDegrees(atan(sinh((1.0 - 2.0 * cy) * PI)))
        val lon = (east + west) / 2 - (safe.exactCenterX() - width * .5) * 360 / size
        go(Geo(lat, lon.coerceIn(-180.0, 180.0)), z, false)
    }

    fun followNow(point: Geo) {
        follow = true
        go(point, if (covers(point)) max(zoom, 16) else max(zoom, 14))
    }

    fun updateFix(fix: Fix?) {
        val target =
            fix?.geo
                ?: if (Draft.mode == Mode.ROUTE) Draft.path.getOrNull(Draft.selected)
                else Draft.point
        val changed = target != marker.point
        marker.point = target
        if (fix != null && follow && !fix.paused && !fix.completed) {
            val xy = map.mapViewProjection.toPixels(fix.geo.ll(), true)
            if (
                xy != null &&
                    (xy.x !in width * .24..width * .76 || xy.y !in height * .24..height * .57)
            )
                go(fix.geo)
        }
        if (changed || fix?.paused == true || fix?.completed == true) {
            marker.position(
                moving = fix != null && !fix.paused && !fix.completed && fix.speed > 0.0
            )
        }
    }

    fun drawDraft() {
        selection.route = if (Draft.mode == Mode.ROUTE) Draft.path.toList() else emptyList()
        selection.selected = Draft.selected
        selection.closed = Draft.repeat
        selection.requestRedraw()
        updateFix(Live.fix)
    }

    private fun drag(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            touchIndex = -1
            follow = false
            if (Draft.mode != Mode.ROUTE || Live.running) return false
            val tolerance = host.dp(21f)
            val count = Draft.path.size
            val indices =
                if (count > 1000) listOf(0, Draft.selected, count - 1)
                else Draft.path.indices.reversed().asIterable()
            var closest = tolerance.toDouble()
            for (i in indices) {
                val point = Draft.path.getOrNull(i) ?: continue
                val pos = map.mapViewProjection.toPixels(point.ll(), true) ?: continue
                val d = hypot(pos.x - e.x, pos.y - e.y)
                if (d <= closest) {
                    touchIndex = i
                    closest = d
                }
            }
            if (touchIndex >= 0) {
                Draft.selected = touchIndex
                original = Draft.path[touchIndex]
                beforeDrag = Draft.path.toList()
                drawDraft()
                host.update()
                return true
            }
            return false
        }
        if (touchIndex !in Draft.path.indices) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val pos =
                    map.mapViewProjection.fromPixels(
                        (e.x - map.offsetX).toDouble(),
                        (e.y - map.offsetY).toDouble(),
                    )
                if (pos != null) {
                    Draft.path[touchIndex] = Geo(pos)
                    drawDraft()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (e.actionMasked == MotionEvent.ACTION_CANCEL)
                    original?.let { Draft.path[touchIndex] = it }
                if (Draft.path[touchIndex] != original) {
                    if (Draft.undo.size >= 20) Draft.undo.removeFirst()
                    beforeDrag?.let { Draft.undo.addLast(it) }
                    Draft.detach()
                    host.measurePath()
                }
                touchIndex = -1
                beforeDrag = null
                drawDraft()
                host.update()
            }
        }
        return true
    }

    fun active(visible: Boolean) {
        marker.animatePulse(visible)
    }

    fun remember() {
        prefs
            .edit()
            .putString("mapLat", center.lat.toString())
            .putString("mapLon", center.lon.toString())
            .putInt("zoom", zoom)
            .apply()
    }

    fun dispose() {
        disposed = true
        marker.animatePulse(false)
        main.removeCallbacks(invalidateCamera)
        map.destroyAll()
    }

    private inner class Selection : Layer() {
        @Volatile var route: List<Geo> = emptyList()
        @Volatile var selected = -1
        @Volatile var closed = false
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        private val trace = Path()

        override fun onTap(tap: LatLong, xy: MapPoint?, at: MapPoint): Boolean {
            if (!Live.running) host.choose(Geo(tap), "")
            return true
        }

        override fun onLongPress(tap: LatLong, xy: MapPoint?, at: MapPoint): Boolean {
            if (!Live.running) host.choose(Geo(tap), "")
            return true
        }

        override fun draw(
            box: BoundingBox,
            z: Byte,
            c: MapCanvas,
            origin: MapPoint,
            rotation: Rotation,
        ) {
            val points = route
            if (points.isEmpty()) return
            val canvas = AndroidGraphicFactory.getCanvas(c)
            val size = (displayModel.tileSize.toLong() shl z.toInt()).toDouble()
            fun x(o: Geo) = (xWorld(o.lon) * size - origin.x).toFloat()
            fun y(o: Geo) = (yWorld(o.lat) * size - origin.y).toFloat()
            trace.rewind()
            var lastX = x(points.first())
            var lastY = y(points.first())
            trace.moveTo(lastX, lastY)
            for (i in 1..points.lastIndex) {
                val o = points[i]
                val px = x(o)
                val py = y(o)
                if (abs(px - lastX) + abs(py - lastY) < 1 && i != points.lastIndex) continue
                if (abs(px - lastX) > size / 2) trace.moveTo(px, py) else trace.lineTo(px, py)
                lastX = px
                lastY = py
            }
            if (closed && abs(lastX - x(points[0])) < size / 2)
                trace.lineTo(x(points[0]), y(points[0]))
            brush.strokeJoin = Paint.Join.ROUND
            brush.strokeCap = Paint.Cap.ROUND
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = host.dp(7f)
            brush.color = p.paper
            canvas.drawPath(trace, brush)
            brush.strokeWidth = host.dp(4f)
            brush.color = p.primary
            canvas.drawPath(trace, brush)
            brush.style = Paint.Style.FILL
            val step = if (points.size <= 200) 1 else max(1, points.size / 40)
            for (i in points.indices) {
                if (i % step != 0 && i != points.lastIndex && i != selected) continue
                val o = points[i]
                val px = x(o)
                val py = y(o)
                if (px < 0 || px > canvas.width || py < 0 || py > canvas.height) continue
                val r = host.dp(if (i == selected) 8f else 5.5f)
                brush.color = Color.WHITE
                canvas.drawCircle(px, py, r + host.dp(2f), brush)
                brush.color =
                    when (i) {
                        0 -> p.green
                        points.lastIndex -> p.danger
                        else -> p.primary
                    }
                canvas.drawCircle(px, py, r, brush)
            }
        }
    }

    private inner class Marker : View(host) {
        var point: Geo? = null
            set(value) {
                if (
                    value != field &&
                        value != null &&
                        isShown &&
                        !Live.running &&
                        ValueAnimator.areAnimatorsEnabled()
                )
                    animator.start()
                field = value
            }

        private var pulse = 0f
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
        private val gloss =
            LinearGradient(
                0f,
                -36f,
                0f,
                0f,
                Color.rgb(29, 164, 255),
                Color.rgb(0, 94, 213),
                Shader.TileMode.CLAMP,
            )
        private val shape =
            Path().apply {
                moveTo(0f, 0f)
                cubicTo(-3f, -5f, -15f, -14f, -15f, -23f)
                cubicTo(-15f, -43f, 15f, -43f, 15f, -23f)
                cubicTo(15f, -14f, 3f, -5f, 0f, 0f)
            }
        private val animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2200
                repeatCount = 1
                interpolator = LinearInterpolator()
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    if (point != null) invalidate()
                }
            }

        fun animatePulse(visible: Boolean) {
            if (visible && ValueAnimator.areAnimatorsEnabled()) {
                if (!animator.isStarted) animator.start()
            } else {
                animate().cancel()
                animator.cancel()
                pulse = 0f
            }
        }

        fun position(moving: Boolean = false) {
            if (width == 0 || height == 0) return
            val xy = point?.let { map.mapViewProjection.toPixels(it.ll(), true) }
            if (
                xy == null ||
                    xy.x < -width ||
                    xy.x > map.width + width ||
                    xy.y < -height ||
                    xy.y > map.height + height
            ) {
                animate().cancel()
                visibility = INVISIBLE
                return
            }
            val x = xy.x.toFloat() - width * .5f
            val y = xy.y.toFloat() - height * .5f
            val animateStep =
                moving &&
                    isShown &&
                    ValueAnimator.areAnimatorsEnabled() &&
                    hypot(x - translationX, y - translationY) <= min(map.width, map.height) * .3f
            visibility = VISIBLE
            animate().cancel()
            if (animateStep) {
                animate()
                    .translationX(x)
                    .translationY(y)
                    .setInterpolator(LinearInterpolator())
                    .setDuration(Settings.interval.coerceAtMost(1200L))
                    .start()
            } else {
                translationX = x
                translationY = y
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (point == null) return
            canvas.save()
            canvas.translate(width * .5f, height * .5f)
            val s = resources.displayMetrics.density
            canvas.scale(s, s)
            val blue = Color.rgb(0, 122, 232)
            ring.color = blue.fade(.18f * (1f - pulse))
            canvas.drawCircle(0f, 0f, 12 + 24 * pulse, ring)
            ring.color = blue.fade(.18f)
            canvas.drawOval(-10f, -3f, 10f, 3f, ring)
            ring.color = Color.WHITE
            canvas.drawCircle(0f, 0f, 4.8f, ring)
            ring.color = blue
            canvas.drawCircle(0f, 0f, 3.1f, ring)
            canvas.translate(0f, -2f)
            ring.color = Color.WHITE
            ring.strokeWidth = 3.4f
            ring.strokeJoin = Paint.Join.ROUND
            ring.style = Paint.Style.FILL_AND_STROKE
            canvas.drawPath(shape, ring)
            ring.style = Paint.Style.FILL
            ring.shader = gloss
            canvas.drawPath(shape, ring)
            ring.shader = null
            ring.color = Color.WHITE
            canvas.drawCircle(0f, -23f, 6f, ring)
            canvas.restore()
        }
    }
}
