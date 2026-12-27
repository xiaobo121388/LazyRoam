package app.letang.location

import android.graphics.*
import java.io.DataInputStream
import kotlin.math.*
import org.json.JSONArray
import org.mapsforge.core.graphics.Canvas as MapCanvas
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.Point as MapPoint
import org.mapsforge.core.model.Rotation
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.rendertheme.XmlRenderTheme
import org.mapsforge.map.rendertheme.XmlRenderThemeMenuCallback
import org.mapsforge.map.rendertheme.XmlThemeResourceProvider

internal fun xWorld(lon: Double) = (lon + 180.0) / 360.0

internal fun yWorld(lat: Double) =
    (1.0 - asinh(tan(Math.toRadians(lat.coerceIn(-85.051, 85.051)))) / PI) * .5

data class City(val name: String, val geo: Geo, val rank: Int, val english: String) {
    val x = xWorld(geo.lon)
    val y = yWorld(geo.lat)
}

internal data class Shape(
    val kind: Int,
    val xy: DoubleArray,
    val minX: Double,
    val minY: Double,
    val maxX: Double,
    val maxY: Double,
)

object Atlas {
    val cities: List<City> by lazy {
        val data = JSONArray(app.assets.open("cities.json").bufferedReader().use { it.readText() })
        List(data.length()) { i ->
            val row = data.getJSONArray(i)
            City(
                row.getString(0),
                Geo(row.getDouble(1), row.getDouble(2)),
                row.getInt(3),
                row.getString(4),
            )
        }
    }

    private fun DataInputStream.delta(): Int {
        var n = 0
        var shift = 0
        do {
            val v = readUnsignedByte()
            n = n or ((v and 127) shl shift)
            shift += 7
        } while (v and 128 != 0)
        return (n ushr 1) xor -(n and 1)
    }

    internal val shapes by lazy {
        val all = ArrayList<Shape>()
        DataInputStream(app.assets.open("overview.bin").buffered()).use { stream ->
            check(stream.readInt() == 0x4c543031)
            while (true) {
                val kind = stream.readUnsignedByte()
                if (kind == 255) break
                val n = stream.readInt()
                val xy = DoubleArray(n * 2)
                var x = 0
                var y = 0
                var left = 1.0
                var top = 1.0
                var right = 0.0
                var bottom = 0.0
                for (i in 0 until n) {
                    x += stream.delta()
                    y += stream.delta()
                    val px = xWorld(x / 1000.0)
                    val py = yWorld(y / 1000.0)
                    left = min(left, px)
                    top = min(top, py)
                    right = max(right, px)
                    bottom = max(bottom, py)
                    xy[i * 2] = px
                    xy[i * 2 + 1] = py
                }
                all.add(Shape(kind, xy, left, top, right, bottom))
            }
        }
        all
    }
}

class StreetStyle(p: Palette) : XmlRenderTheme {
    private val xml: ByteArray
    private var menu: XmlRenderThemeMenuCallback? = null
    private var resources: XmlThemeResourceProvider? = null

    override fun getMenuCallback() = menu

    override fun setMenuCallback(value: XmlRenderThemeMenuCallback?) {
        menu = value
    }

    override fun getRelativePathPrefix() = ""

    override fun getResourceProvider() = resources

    override fun setResourceProvider(value: XmlThemeResourceProvider?) {
        resources = value
    }

    init {
        val table =
            mapOf(
                "LAND" to ("#F2F4F7" to "#1A212C"),
                "WATER" to ("#A8D6FF" to "#0C3858"),
                "BLOCK" to ("#E8EDF3" to "#222C37"),
                "GREEN" to ("#C8E8D0" to "#173C36"),
                "CAMPUS" to ("#FFF2D8" to "#38342B"),
                "CAMPUS_EDGE" to ("#E9DAC2" to "#554F41"),
                "FIELD" to ("#B5E4CF" to "#25534A"),
                "GREEN_BORDER" to ("#86C6AD" to "#407F6F"),
                "BUILDING" to ("#D9E0E9" to "#343F4F"),
                "EDGE" to ("#C8D3DF" to "#43505F"),
                "TRAIL" to ("#86AB97" to "#5D887D"),
                "ROAD" to ("#FFFFFF" to "#526173"),
                "MAIN" to ("#FFE0A8" to "#826C46"),
                "MAIN_EDGE" to ("#EDC78C" to "#A58456"),
                "MINOR" to ("#657788" to "#A8B7CA"),
                "HALO" to ("#FFFFFF" to "#182231"),
                "TEXT" to ("#29425B" to "#DBE8F7"),
                "POI" to ("#3E7199" to "#89C7FF"),
            )
        val content = app.assets.open("streets.xml").bufferedReader().use { it.readText() }
        xml =
            Regex("[$][A-Z_]+")
                .replace(content) { token ->
                    val colors = table.getValue(token.value.drop(1))
                    if (p.dark) colors.second else colors.first
                }
                .toByteArray()
    }

    override fun getRenderThemeAsStream() = xml.inputStream()
}

class Overview(private val p: Palette) : Layer() {
    private val labelFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val darkText = p.color("#374D61", "#D2E4F7")
    private val used = ArrayList<RectF>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapePath = Path()
    private val density = app.resources.displayMetrics.density
    @Volatile var areas: List<BoundingBox> = emptyList()

    override fun draw(
        box: BoundingBox,
        z: Byte,
        c: MapCanvas,
        origin: MapPoint,
        rotation: Rotation,
    ) {
        val canvas = AndroidGraphicFactory.getCanvas(c)
        val size = (displayModel.tileSize.toLong() shl z.toInt()).toDouble()
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        val left = origin.x / size
        val right = (origin.x + w) / size
        val top = origin.y / size
        val bottom = (origin.y + h) / size
        val local = areas
        if (
            z >= 8 &&
                local.any {
                    it.contains(box.minLatitude, box.minLongitude) &&
                        it.contains(box.maxLatitude, box.maxLongitude)
                }
        ) {
            canvas.drawColor(p.land)
            return
        }
        canvas.drawColor(p.water)
        paint.reset()
        paint.isAntiAlias = true
        for (shape in Atlas.shapes) {
            if (shape.maxX < left || shape.minX > right || shape.maxY < top || shape.minY > bottom)
                continue
            if ((shape.maxX - shape.minX) * size < 1.0 && (shape.maxY - shape.minY) * size < 1.0)
                continue
            val line = shape.kind == 2
            if (line && z < 4) continue
            paint.color = if (shape.kind == 0) p.land else p.water
            paint.style = if (line) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = if (line) density * (.65f + (z - 4).coerceIn(0, 5) * .35f) else 0f
            shapePath.rewind()
            val xy = shape.xy
            var lastX = 0f
            var lastY = 0f
            for (i in xy.indices step 2) {
                val x = (xy[i] * size - origin.x).toFloat()
                val y = (xy[i + 1] * size - origin.y).toFloat()
                if (i == 0) shapePath.moveTo(x, y)
                else if (abs(lastX - x) + abs(lastY - y) < 1.1f) continue
                else shapePath.lineTo(x, y)
                lastX = x
                lastY = y
            }
            if (!line) shapePath.close()
            canvas.drawPath(shapePath, paint)
        }
        if (z >= 9) {
            paint.strokeWidth = density * .6f
            paint.color = p.muted.fade(.14f)
            val step = displayModel.tileSize / 2f
            var x = (-origin.x % step).toFloat()
            while (x < w) {
                canvas.drawLine(x, 0f, x, h, paint)
                x += step
            }
            var y = (-origin.y % step).toFloat()
            while (y < h) {
                canvas.drawLine(0f, y, w, y, paint)
                y += step
            }
        }
        used.clear()
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = labelFace
        for (city in Atlas.cities) {
            if (city.rank > z.toInt() + 1) break
            val ll = city.geo
            val x = (city.x * size - origin.x).toFloat()
            val y = (city.y * size - origin.y).toFloat()
            if (
                x < 0 ||
                    x > w ||
                    y < 0 ||
                    y > h ||
                    (z >= 8 && local.any { it.contains(ll.lat, ll.lon) })
            )
                continue
            val large = city.rank <= 2
            paint.textSize = density * if (large) 14f else 11.5f
            val half = paint.measureText(city.name) * .5f + 6 * density
            val rect = RectF(x - half, y - 25 * density, x + half, y + 6 * density)
            if (used.any { RectF.intersects(it, rect) }) continue
            used.add(rect)
            paint.style = Paint.Style.FILL
            paint.color = darkText
            canvas.drawCircle(x, y, density * if (large) 3.0f else 2.1f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 2.6f
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = p.paper.fade(.8f)
            canvas.drawText(city.name, x, y - 7 * density, paint)
            paint.color = if (large) darkText else darkText.fade(.83f)
            paint.style = Paint.Style.FILL
            canvas.drawText(city.name, x, y - 7 * density, paint)
        }
    }
}
