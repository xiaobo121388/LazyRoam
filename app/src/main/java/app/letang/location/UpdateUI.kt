package app.letang.location

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import java.util.Locale

internal fun MainActivity.releaseNotice(release: NewRelease): Sheet {
    val host = this
    val sheet = Sheet(this, "发现新版本")
    val version = release.tag.removePrefix("v").removePrefix("V")
    val download = release.download
    val config = resources.configuration
    val compact = config.screenHeightDp < 500 && config.screenWidthDp >= 510
    fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            sheet.dismiss()
        } catch (_: Exception) {
            toast("无法打开链接，请检查系统浏览器")
        }
    }
    with(sheet) {
        val card =
            host.row().apply {
                background = host.solid(p.faint, 18)
                pad(12)
            }
        card.add(ImageView(host).apply { setImageResource(R.mipmap.ic_launcher) }, 52, 52)
        val info = host.stack()
        info.add(label("LazyRoam  v$version", 18, p.text, true))
        val fileSize =
            if (download == null) ""
            else "  ·  安装包 " + "%.2f MB".format(Locale.US, release.size / 1_000_000.0)
        info.add(label("当前 v${BuildConfig.VERSION_NAME}$fileSize", 13, p.muted), t = 4)
        card.add(info, 0, WRAP, 1f, l = 12)
        body.add(card, b = 4)
        if (release.notes.isNotBlank()) {
            if (!compact) caption("更新内容")
            note(release.notes, lineLimit = if (compact) 2 else 5)
        }
        val abi = if (BuildConfig.APK_ABI == "arm64-v8a") "ARM64" else "x86_64"
        if (download == null) {
            note("请前往 GitHub 发布页，选择适合本机的 $abi 安装包。")
        }
        val action =
            primary(if (download != null) "下载新版 · $abi" else "前往 GitHub 更新") {
                open(download ?: release.page)
            }
        val row = host.row().apply { gravity = Gravity.CENTER }
        row.add(pill("稍后再说", p.muted, p.faint) { dismiss() }, 0, 48, 1f)
        if (download != null) {
            row.add(pill("查看发布页", p.primary, p.soft) { open(release.page) }, 0, 48, 1f, l = 10)
        }
        if (compact) row.add(action, 0, 48, 1.65f, l = 10) else body.add(action, h = 52, t = 12)
        body.add(row, t = 10)
    }
    return sheet
}
