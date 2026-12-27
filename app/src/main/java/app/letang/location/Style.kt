package app.letang.location

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()

fun Context.dp(n: Float) = resources.displayMetrics.density * n

fun View.pad(h: Int, v: Int = h) =
    setPadding(context.dp(h), context.dp(v), context.dp(h), context.dp(v))

fun View.space(l: Int, t: Int, r: Int, b: Int) =
    setPadding(context.dp(l), context.dp(t), context.dp(r), context.dp(b))

fun ViewGroup.dim(n: Int) = if (n < 0) n else context.dp(n)

fun LinearLayout.add(
    v: View,
    w: Int = FILL,
    h: Int = WRAP,
    weight: Float = 0f,
    l: Int = 0,
    t: Int = 0,
    r: Int = 0,
    b: Int = 0,
) {
    addView(
        v,
        LinearLayout.LayoutParams(dim(w), dim(h), weight).apply {
            setMargins(dim(l), dim(t), dim(r), dim(b))
        },
    )
}

fun FrameLayout.place(
    v: View,
    w: Int = FILL,
    h: Int = WRAP,
    g: Int = Gravity.TOP or Gravity.START,
    l: Int = 0,
    t: Int = 0,
    r: Int = 0,
    b: Int = 0,
) {
    addView(
        v,
        FrameLayout.LayoutParams(dim(w), dim(h), g).apply {
            setMargins(dim(l), dim(t), dim(r), dim(b))
        },
    )
}

fun Context.stack() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.row() =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

fun Context.box() = FrameLayout(this)

fun Context.solid(color: Int, radius: Int, outline: Int = 0): GradientDrawable =
    GradientDrawable().also {
        it.cornerRadius = dp(radius).toFloat()
        it.setColor(color)
        if (outline != 0) it.setStroke(1, outline)
    }

fun Context.surface(color: Int, radius: Int, outline: Int = 0) =
    RippleDrawable(
        ColorStateList.valueOf(0x260B8CFF),
        solid(color, radius, outline),
        solid(Color.WHITE, radius),
    )

fun Int.fade(alpha: Float) =
    (this and 0x00FFFFFF) or ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24)

class Palette(val dark: Boolean) {
    fun color(day: String, night: String) = Color.parseColor(if (dark) night else day)

    val bg = color("#F5F5F7", "#101114")
    val paper = color("#FFFFFF", "#1C1C1E")
    val text = color("#1D1D1F", "#F5F5F7")
    val muted = color("#626C7A", "#A6B0BD")
    val hint = color("#788397", "#9CA5B6")
    val faint = color("#F0F3F8", "#2B2D33")
    val soft = color("#E7F3FF", "#173854")
    val primary = color("#0078D4", "#60B5FF")
    val primaryText = color("#FFFFFF", "#08243A")
    val green = color("#168653", "#30D158")
    val danger = color("#D73943", "#FF777D")
    val rule = color("#E1E6EE", "#393C43")
    val water = color("#AFD6F8", "#152C43")
    val land = color("#EBF1EA", "#25343E")
}

fun Context.label(
    value: String,
    size: Int,
    color: Int,
    bold: Boolean = false,
    center: Boolean = false,
) =
    TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
        setTextColor(color)
        includeFontPadding = false
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = if (center) Gravity.CENTER else Gravity.CENTER_VERTICAL
        setLineSpacing(dp(2f), 1f)
    }

fun TextView.oneLine() = apply {
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    isSingleLine = true
}

fun Context.symbol(icon: Icon, color: Int, size: Int = 22) =
    getDrawable(icon.id)!!.mutate().also {
        it.setTint(color)
        it.setBounds(0, 0, dp(size), dp(size))
    }

fun Context.image(
    icon: Icon,
    color: Int,
    desc: String,
    inset: Int = 10,
    backgroundColor: Int = 0,
    rounded: Int = 32,
    click: (() -> Unit)? = null,
) =
    ImageView(this).apply {
        setImageResource(icon.id)
        setColorFilter(color)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        pad(inset)
        if (click != null) {
            background = surface(backgroundColor, rounded)
            setOnClickListener { click() }
            isFocusable = true
        } else if (backgroundColor != 0) background = solid(backgroundColor, rounded)
    }

fun Context.pill(
    text: String,
    fg: Int,
    bg: Int,
    icon: Icon? = null,
    corner: Int = 16,
    font: Int = 15,
    click: () -> Unit,
): TextView {
    return label(text, font, fg, true, true).oneLine().apply {
        pad(12, 0)
        if (icon != null) {
            val mark = symbol(icon, fg, 17)
            setCompoundDrawables(mark, null, null, null)
            compoundDrawablePadding = dp(6)
        }
        background = surface(bg, corner)
        setOnClickListener { click() }
        isFocusable = true
    }
}

fun Context.input(hintText: String, p: Palette, value: String = "", numeric: Boolean = false) =
    EditText(this).apply {
        setText(value)
        hint = hintText
        setTextColor(p.text)
        setHintTextColor(p.hint)
        textSize = 16f
        pad(15, 12)
        background = solid(p.faint, 14)
        setSingleLine(true)
        if (numeric)
            inputType =
                InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    InputType.TYPE_NUMBER_FLAG_SIGNED
        setSelectAllOnFocus(true)
    }

fun View.appear(fromY: Int = 10) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    alpha = 0f
    translationY = context.dp(fromY).toFloat()
    animate()
        .alpha(1f)
        .translationY(0f)
        .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
        .setDuration(230)
        .start()
}

fun MainActivity.item(
    icon: Icon,
    title: String,
    subtitle: String = "",
    accent: Int = p.primary,
    arrow: Boolean = true,
    click: () -> Unit,
): LinearLayout {
    val ctx = this
    return row().apply {
        background = surface(p.paper, 16)
        space(10, 10, 10, 10)
        minimumHeight = dp(62)
        add(image(icon, accent, title, 8, accent.fade(.12f), 12), 38, 38)
        val words =
            ctx.stack().apply {
                add(label(title, 16, p.text, true))
                if (subtitle.isNotBlank()) add(label(subtitle, 13, p.muted), t = 4)
            }
        add(words, 0, WRAP, 1f, l = 12, r = 6)
        if (arrow) add(image(Icon.NEXT, p.hint, "", 2), 21, 21)
        setOnClickListener { click() }
    }
}

fun MainActivity.primary(title: String, click: () -> Unit) =
    pill(title, p.primaryText, p.primary, corner = 16, font = 16, click = click)

fun MainActivity.segment(
    options: List<String>,
    chosen: Int,
    onChange: (Int) -> Unit,
): LinearLayout {
    val holder =
        row().apply {
            background = solid(p.faint, 15)
            pad(4)
        }
    val labels = options.map { label(it, 14, p.muted, true, true).oneLine() }
    fun update(index: Int) {
        labels.forEachIndexed { i, v ->
            v.background = surface(if (i == index) p.paper else Color.TRANSPARENT, 12)
            v.setTextColor(if (i == index) p.primary else p.muted)
            v.elevation = if (i == index) dp(1f) else 0f
            v.isSelected = i == index
        }
    }
    labels.forEachIndexed { i, v ->
        holder.add(v, 0, FILL, 1f)
        v.setOnClickListener {
            update(i)
            onChange(i)
        }
    }
    update(chosen)
    return holder
}

/** Scrollable bottom sheet with a fixed heading, including IME and system gesture insets. */
class Sheet(private val host: MainActivity, title: String, val large: Boolean = false) :
    Dialog(
        host,
        if (host.p.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar,
    ) {
    val body = host.stack()
    val header = host.row()
    private val card = host.stack()
    private val scroll = ScrollView(host)
    private val root = host.box()
    var onClosed: (() -> Unit)? = null

    init {
        val p = host.p
        window!!.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(.29f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setWindowAnimations(0)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 30) {
                setDecorFitsSystemWindows(false)
                decorView.post {
                    val mask =
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    decorView.windowInsetsController?.setSystemBarsAppearance(
                        if (p.dark) 0 else mask,
                        mask,
                    )
                }
            }
        }
        root.setOnClickListener { dismiss() }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars =
                    insets.getInsets(
                        WindowInsets.Type.systemBars() or
                            WindowInsets.Type.ime() or
                            WindowInsets.Type.displayCutout()
                    )
                v.setPadding(bars.left, bars.top + host.dp(16), bars.right, bars.bottom)
            } else v.setPadding(0, host.dp(16), 0, 0)
            insets
        }
        card.background = host.solid(p.paper, 26)
        card.isClickable = true
        card.pad(16, 10)
        card.add(host.box().apply { background = host.solid(p.rule, 4) }, 38, 4, b = 6)
        (card.getChildAt(0).layoutParams as LinearLayout.LayoutParams).gravity =
            Gravity.CENTER_HORIZONTAL
        header.add(host.label(title, 21, p.text, true).oneLine(), 0, WRAP, 1f, l = 4)
        header.add(host.image(Icon.CLOSE, p.muted, "关闭", 10, p.faint, 28) { dismiss() }, 40, 40)
        card.add(header, h = 54)
        body.space(2, 6, 2, 12)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(body, FrameLayout.LayoutParams(FILL, WRAP))
        card.add(scroll, h = if (large) 0 else WRAP, weight = 1f)
        val width = if (host.resources.configuration.screenWidthDp > 600) 550 else FILL
        root.place(
            card,
            width,
            if (large) FILL else WRAP,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            l = 6,
            r = 6,
            t = if (large) 24 else 0,
            b = 6,
        )
        setContentView(root)
        setOnDismissListener { onClosed?.invoke() }
    }

    override fun show() {
        super.show()
        window?.setLayout(FILL, FILL)
        card.appear(44)
    }

    fun caption(s: String) {
        body.add(host.label(s, 13, host.p.muted, true), t = 14, b = 6, l = 4)
    }

    fun note(s: String, lineLimit: Int? = null) {
        body.add(
            host.label(s, 14, host.p.muted).apply {
                setLineSpacing(host.dp(4f), 1f)
                if (lineLimit != null) {
                    maxLines = lineLimit
                    ellipsize = TextUtils.TruncateAt.END
                }
            },
            t = 6,
            b = 8,
            l = 4,
            r = 4,
        )
    }
}
