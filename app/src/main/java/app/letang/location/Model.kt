package app.letang.location

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.mapsforge.core.model.LatLong
import org.mapsforge.map.android.graphics.AndroidGraphicFactory

class LazyRoam : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        org.mapsforge.core.util.Parameters.SQUARE_FRAME_BUFFER = false
        org.mapsforge.core.util.Parameters.NUMBER_OF_THREADS =
            (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
        AndroidGraphicFactory.createInstance(this)
        io.execute { Packages.recover() }
    }
}

lateinit var app: LazyRoam
    private set
val prefs: SharedPreferences
    get() = app.getSharedPreferences("letang", Context.MODE_PRIVATE)
val main by lazy { Handler(Looper.getMainLooper()) }
val io = Executors.newSingleThreadExecutor()
val geoWorker = Executors.newSingleThreadExecutor()
val mapWorker = Executors.newSingleThreadExecutor()

fun toast(text: String) {
    main.post { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() }
}

fun isDark(context: Context) =
    when (prefs.getInt("theme", 0)) {
        1 -> false
        2 -> true
        else ->
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }

fun js(vararg args: Pair<String, Any?>): JSONObject =
    JSONObject().also { json ->
        args.forEach { (name, value) -> json.put(name, value) }
    }

inline fun <T> JSONArray.rows(block: (JSONObject) -> T): List<T> =
    List(length()) { block(getJSONObject(it)) }

data class Geo(val lat: Double, val lon: Double) {
    constructor(obj: JSONObject) : this(obj.getDouble("lat"), obj.getDouble("lon"))

    constructor(ll: LatLong) : this(ll.latitude, ll.longitude)

    fun json() = js("lat" to lat, "lon" to lon)

    fun ll() = LatLong(lat.coerceIn(-85.051, 85.051), lon)

    fun pretty() = "%.6f,  %.6f".format(Locale.US, lat, lon)

    fun label() =
        "%.5f° %s   %.5f° %s"
            .format(
                Locale.US,
                kotlin.math.abs(lat),
                if (lat < 0) "S" else "N",
                kotlin.math.abs(lon),
                if (lon < 0) "W" else "E",
            )
}

fun List<Geo>.pointsJson() = JSONArray().also { out -> forEach { out.put(it.json()) } }

object Native {
    init {
        System.loadLibrary("lazyroam")
    }

    private external fun call(command: String): String

    fun ask(op: String, body: JSONObject = JSONObject()): JSONObject {
        body.put("op", op)
        if (op in storageOps) {
            body.put("db", File(app.filesDir, "library.db").absolutePath)
            body.put("time", System.currentTimeMillis())
        } else body.put("now", SystemClock.elapsedRealtime())
        val answer = JSONObject(call(body.toString()))
        if (answer.has("error")) error(answer.getString("error"))
        return answer
    }

    private val storageOps =
        setOf("list", "save", "load", "record", "remove", "queries", "clearHistory", "import")
}

enum class Mode(val id: String, val title: String, val icon: Icon) {
    FIXED("fixed", "定点", Icon.PIN),
    ROUTE("route", "路线", Icon.ROUTE),
    STICK("stick", "摇杆", Icon.STICK),
}

data class Trip(
    val mode: Mode,
    val name: String,
    val points: List<Geo>,
    val repeat: Boolean = false,
    val speed: Double = Settings.speed,
    val locked: Boolean = false,
) {
    fun json() =
        js(
            "mode" to mode.id,
            "name" to name,
            "points" to points.pointsJson(),
            "speed" to speed,
            "repeat" to repeat,
            "locked" to locked,
        )
}

data class Fix(
    val geo: Geo,
    val speed: Double,
    val bearing: Float,
    val distance: Double,
    val total: Double,
    val elapsed: Long,
    val paused: Boolean,
    val completed: Boolean,
    val index: Int,
    val locked: Boolean,
    val strength: Float,
) {
    constructor(
        obj: JSONObject
    ) : this(
        Geo(obj),
        obj.getDouble("speed"),
        obj.getDouble("bearing").toFloat(),
        obj.getDouble("distance"),
        obj.getDouble("total"),
        obj.getLong("elapsed"),
        obj.getBoolean("paused"),
        obj.getBoolean("completed"),
        obj.getInt("index"),
        obj.getBoolean("locked"),
        obj.getDouble("strength").toFloat(),
    )

    val status: String
        get() =
            when {
                completed -> "已到达终点"
                paused -> "已暂停"
                locked && strength > 0f -> "移动已锁定"
                locked -> "等待推动"
                else -> "模拟中"
            }
}

object Settings {
    val modes = listOf("步行", "跑步", "骑行", "自定")
    private val speeds = floatArrayOf(1.4f, 3.0f, 5.5f, 2.0f)
    var preset: Int
        get() = prefs.getInt("preset", 1).coerceIn(modes.indices)
        set(value) {
            prefs.edit().putInt("preset", value).apply()
        }

    fun speedAt(i: Int): Double = prefs.getFloat("speed$i", speeds[i]).toDouble()

    val speed: Double
        get() = speedAt(preset)

    val altitude
        get() = prefs.getFloat("altitude", 10f).toDouble()

    val accuracy
        get() = prefs.getFloat("accuracy", 5f)

    val interval
        get() = prefs.getInt("interval", 1000).toLong()

    val stickSize
        get() = prefs.getInt("stickSize", 144)

    val opacity
        get() = prefs.getInt("opacity", 88) * 0.01f
}

fun distance(metres: Double) =
    if (metres >= 1000) "%.2f 公里".format(Locale.US, metres / 1000)
    else "%.0f 米".format(Locale.US, metres)

fun elapsed(ms: Long): String {
    val sec = ms / 1000
    return if (sec < 3600) "%02d:%02d".format(Locale.US, sec / 60, sec % 60)
    else "%d:%02d:%02d".format(Locale.US, sec / 3600, sec / 60 % 60, sec % 60)
}

fun pace(speed: Double): String =
    if (speed < 0.01) "—" else elapsed((1000000 / speed).toLong()) + " /公里"

fun speedLabel(speed: Double) = "%.1f m/s".format(Locale.US, speed)

object Draft {
    var lockNextStick = false
    var mode = Mode.FIXED
        set(value) {
            if (value != Mode.STICK) lockNextStick = false
            field = value
        }

    var point: Geo? = null
    var name = ""
    val path = mutableListOf<Geo>()
    var routeName = ""
    var repeat = false
    var selected = -1
    var savedId = 0L
    var folder = ""
    var pinned = false
    var total = 0.0
    var measuring = false
    var revision = 0
    val undo = ArrayDeque<List<Geo>>()
    val points: List<Geo>
        get() = if (mode == Mode.ROUTE) path.toList() else listOfNotNull(point)

    val title: String
        get() = if (mode == Mode.ROUTE) routeName.ifBlank { "自定义路线" } else name.ifBlank { "地图选点" }

    fun trip() = Trip(mode, title, points, repeat && mode == Mode.ROUTE)

    fun detach() {
        savedId = 0
        folder = ""
        pinned = false
    }

    fun change(action: MutableList<Geo>.() -> Unit) {
        if (undo.size >= 20) undo.removeFirst()
        undo.addLast(path.toList())
        path.action()
        selected = path.lastIndex
        detach()
    }

    fun load(row: JSONObject) {
        val loaded = row.getJSONArray("points").rows { Geo(it) }
        require(loaded.isNotEmpty()) { "该记录缺少坐标" }
        mode = if (loaded.size == 1) Mode.FIXED else Mode.ROUTE
        if (mode == Mode.FIXED) {
            point = loaded.first()
            name = row.getString("name")
        } else {
            path.clear()
            path.addAll(loaded)
            selected = path.lastIndex
            undo.clear()
            routeName = row.getString("name")
        }
        savedId = if (row.optBoolean("favorite")) row.optLong("id") else 0L
        pinned = row.optBoolean("pinned")
        folder = row.optString("folder", "")
    }
}
