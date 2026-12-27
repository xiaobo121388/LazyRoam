package app.letang.location

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject
import org.mapsforge.map.reader.MapFile

data class Region(val key: String, val title: String, val mapMB: Double, val poiMB: Double) {
    fun megabytes(ext: String) = if (ext == "map") mapMB else poiMB

    fun url(ext: String, mirror: Boolean): String {
        val host =
            if (mirror) "https://ftp-stud.hs-esslingen.de/pub/Mirrors/download.mapsforge.org/"
            else "https://download.mapsforge.org/"
        val area = if (key == "taiwan") "asia" else "asia/china"
        return "$host${ext}s/v5/$area/$key.$ext"
    }
}

val regions =
    """
北京 beijing 34 34
上海 shanghai 28 36
天津 tianjin 16 11
重庆 chongqing 36 11
安徽 anhui 52 18
福建 fujian 48 15
甘肃 gansu 104 17
广东 guangdong 169 110
广西 guangxi 66 21
贵州 guizhou 38 7.9
海南 hainan 19 4.9
河北 hebei 127 71
河南 henan 64 29
黑龙江 heilongjiang 82 15
湖北 hubei 64 21
湖南 hunan 58 15
吉林 jilin 46 13
江苏 jiangsu 94 42
江西 jiangxi 57 16
辽宁 liaoning 40 15
内蒙古 inner-mongolia 171 20
宁夏 ningxia 14 3.2
青海 qinghai 46 7
山东 shandong 86 54
山西 shanxi 42 16
陕西 shaanxi 118 19
四川 sichuan 127 27
西藏 tibet 100 11
新疆 xinjiang 134 16
云南 yunnan 99 24
浙江 zhejiang 96 56
香港 hong-kong 28 36
澳门 macau 2.3 3.4
台湾 taiwan 243 214
"""
        .trim()
        .lines()
        .map { line ->
            val t = line.split(" ")
            Region(t[1], t[0], t[2].toDouble(), t[3].toDouble())
        }

data class JobStatus(val id: Long, val fileName: String, val text: String)

data class Pack(val name: String, val title: String, val center: Geo, val size: Long)

/**
 * Leave room for queued files and filesystem metadata. Preserve any earlier version until verified.
 */
internal fun hasRoom(availableBytes: Long, requestedMiB: Double, queuedMiB: Double): Boolean =
    availableBytes > (requestedMiB + queuedMiB + 16) * 1048576

object Packages {
    private const val DIR = "offline"
    private val folder: File
        get() = (app.getExternalFilesDir(DIR) ?: File(app.filesDir, DIR)).also { it.mkdirs() }

    private val dm: DownloadManager
        get() = app.getSystemService(DownloadManager::class.java)

    private val state
        get() = app.getSharedPreferences("packages", Context.MODE_PRIVATE)

    private const val PREFIX = "download:"
    @Volatile
    var revision = 0
        private set

    private fun file(name: String): File {
        require(name.matches(Regex("[a-z0-9-]+[.](map|poi)([.]part)?"))) { "文件名无效" }
        return File(folder, name)
    }

    fun paths(ext: String) =
        folder
            .listFiles()
            ?.filter { it.extension == ext && it.isFile }
            ?.sortedBy { it.name }
            .orEmpty()

    fun searchFiles() = JSONArray(paths("poi").map { it.absolutePath })

    fun installed(): List<Pack> =
        (paths("map") + paths("poi")).map { f ->
            val info = JSONObject(state.getString("meta:" + f.name, "{}")!!)
            Pack(
                f.name,
                info.optString("title", f.nameWithoutExtension),
                Geo(info.optDouble("lat", 35.0), info.optDouble("lon", 105.0)),
                f.length(),
            )
        }

    // Exclude space that requires evicting another application's cache.
    @android.annotation.SuppressLint("UsableSpace") fun available() = folder.usableSpace

    private fun pending() =
        state.all
            .filterKeys { it.startsWith(PREFIX) }
            .mapNotNull { (key, value) ->
                key.removePrefix(PREFIX).toLongOrNull()?.let { it to value.toString() }
            }
            .toMap()

    fun enqueue(region: Region, ext: String, mirror: Boolean = true) {
        val name = region.key + "." + ext
        if (pending().containsValue(name)) return
        require(app.getExternalFilesDir(DIR) != null) { "设备存储暂不可用" }
        val reserved =
            pending().values.sumOf { f ->
                regions
                    .firstOrNull { it.key == f.substringBefore('.') }
                    ?.megabytes(f.substringAfter('.')) ?: 0.0
            }
        require(hasRoom(available(), region.megabytes(ext), reserved)) { "可用存储空间不足" }
        val part = file(name + ".part")
        if (part.exists()) check(part.delete()) { "无法重试下载" }
        val request =
            DownloadManager.Request(Uri.parse(region.url(ext, mirror)))
                .setTitle("乐躺 · " + region.title + if (ext == "map") "地图" else "地点搜索包")
                .setDescription("离线数据 · OpenStreetMap contributors")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(app, DIR, part.name)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
        val id = dm.enqueue(request)
        if (!state.edit().putString(PREFIX + id, name).commit()) {
            dm.remove(id)
            error("无法保存下载进度")
        }
    }

    fun cancel(id: Long) {
        val name = pending()[id] ?: return
        dm.remove(id)
        file(name + ".part").delete()
        state.edit().remove(PREFIX + id).apply()
    }

    fun remove(name: String) {
        check(!pending().containsValue(name)) { "请先取消该文件的下载" }
        check(file(name).delete()) { "文件无法删除" }
        state.edit().remove("meta:" + name).apply()
        revision++
    }

    fun recover() {
        runCatching { status() }
    }

    // Only accept completions for IDs we enqueued and re-read the status from DownloadManager.
    fun status(): List<JobStatus> {
        val result = mutableListOf<JobStatus>()
        for ((id, name) in pending()) {
            val data =
                dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                    if (!cursor.moveToFirst()) null
                    else
                        Triple(
                            cursor.getInt(
                                cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                            ),
                            cursor.getLong(
                                cursor.getColumnIndexOrThrow(
                                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR
                                )
                            ),
                            cursor.getLong(
                                cursor.getColumnIndexOrThrow(
                                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES
                                )
                            ),
                        )
                }
            when (data?.first) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val region = regions.first { it.key == name.substringBefore('.') }
                    val part = file(name + ".part")
                    try {
                        check(part.exists() && (data.third <= 0 || part.length() == data.third)) {
                            "文件不完整"
                        }
                        install(part, name, region.title)
                        toast(region.title + if (name.endsWith(".map")) "地图已就绪" else "搜索包已就绪")
                    } catch (e: Exception) {
                        toast("下载校验失败，已保留原数据")
                        part.delete()
                    } finally {
                        state.edit().remove(PREFIX + id).apply()
                        runCatching { dm.remove(id) }
                    }
                }
                null,
                DownloadManager.STATUS_FAILED -> {
                    cancel(id)
                    toast("下载失败，请在离线地图中重试或切换下载源")
                }
                else -> {
                    val progress =
                        when {
                            data.first == DownloadManager.STATUS_PAUSED -> "待恢复"
                            data.third > 0 -> "${data.second*100/data.third}%"
                            else -> "等待中"
                        }
                    result.add(JobStatus(id, name, progress))
                }
            }
        }
        return result
    }

    private fun install(temp: File, name: String, title: String): Geo {
        val center =
            if (name.endsWith(".map")) {
                val mf = MapFile(temp)
                try {
                    check(mf.mapFileInfo.fileSize == temp.length()) { "地图长度不匹配" }
                    Geo(mf.boundingBox().centerPoint)
                } finally {
                    mf.close()
                }
            } else {
                val result = Native.ask("checkPoi", js("file" to temp.absolutePath))
                val b = result.getString("bounds").split(',').map { it.trim().toDouble() }
                require(b.size == 4) { "搜索包范围无效" }
                Geo((b[0] + b[2]) / 2, (b[1] + b[3]) / 2)
            }
        require(center.lat in -90.0..90.0 && center.lon in -180.0..180.0) { "文件地理范围无效" }
        Files.move(
            temp.toPath(),
            file(name).toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
        val info = center.json().put("title", title)
        state.edit().putString("meta:" + name, info.toString()).apply()
        revision++
        return center
    }

    fun importFile(uri: Uri): Geo {
        val resolver = app.contentResolver
        val filename =
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: uri.lastPathSegment.orEmpty()
        val ext = filename.substringAfterLast('.').lowercase()
        require(ext == "poi" || ext == "map") { "请选择 .map 地图或 .poi 搜索包" }
        val name = "custom-" + UUID.randomUUID().toString() + "." + ext
        val part = file(name + ".part")
        try {
            val limit = available() - 16L * 1048576
            val input = resolver.openInputStream(uri) ?: error("无法读取文件")
            input.use { stream ->
                part.outputStream().use { out ->
                    val bytes = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val n = stream.read(bytes)
                        if (n < 0) break
                        total += n
                        check(total <= limit) { "可用空间不足" }
                        out.write(bytes, 0, n)
                    }
                }
            }
            return install(part, name, filename.substringBeforeLast('.').take(60))
        } finally {
            part.delete()
        }
    }

    fun checkUpdate(region: Region, ext: String, mirror: Boolean): Boolean {
        val local = file(region.key + "." + ext)
        val url = URL(region.url(ext, mirror)).openConnection() as HttpsURLConnection
        try {
            url.requestMethod = "HEAD"
            url.connectTimeout = 12000
            url.readTimeout = 12000
            check(url.responseCode in 200..299) { "下载源暂不可用" }
            return (url.contentLengthLong > 0 && url.contentLengthLong != local.length()) ||
                url.lastModified > local.lastModified()
        } finally {
            url.disconnect()
        }
    }
}

class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val token = goAsync()
        io.execute {
            try {
                Packages.recover()
            } finally {
                token.finish()
            }
        }
    }
}
