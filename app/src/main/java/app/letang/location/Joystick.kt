package app.letang.location

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.Build
import android.os.SystemClock
import android.view.*
import android.widget.TextView
import kotlin.math.*

internal fun Context.lockButton(
    colors: Palette,
    locked: Boolean,
    onChange: (Boolean) -> Unit,
): TextView =
    pill(
            if (locked) "解除锁定" else "移动锁定",
            if (locked) colors.primaryText else colors.primary,
            if (locked) colors.primary else colors.soft,
            if (locked) Icon.LOCK else Icon.UNLOCK,
            14,
            13,
        ) {
            onChange(!locked)
            if (!locked) toast("松手后保持移动，点摇杆中心可停下")
        }
        .apply {
            pad(8, 0)
            isSelected = locked
            tooltipText = if (locked) "解锁并停止移动" else "锁定后松手继续移动"
        }

@SuppressLint("ViewConstructor")
class StickPad(context: Context, private val colors: Palette) : View(context) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dx = 0f
    private var dy = 0f
    private var last = 0L
    private var moving = false
    private var locked = false
    private var paused = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var centerTap = false

    init {
        contentDescription = FREE
        isClickable = true
    }

    // Restore the vector from the engine when switching between the in-app and floating pads.
    // While dragging, the live pointer is more current than the last published location.
    fun render(fix: Fix?) {
        val wasLocked = locked
        locked = fix?.locked == true
        paused = fix?.paused == true
        val description =
            when {
                paused -> "摇杆已暂停"
                locked -> "拖动摇杆，松手保持移动，点中心停止"
                else -> FREE
            }
        if (contentDescription != description) contentDescription = description
        if (moving && !paused && fix != null && !(wasLocked && !locked)) return
        if (moving) endGesture()
        val length =
            if (locked && fix != null && fix.strength > 0f)
                DEAD_ZONE + (1f - DEAD_ZONE) * fix.strength
            else 0f
        val angle = Math.toRadians(fix?.bearing?.toDouble() ?: 0.0)
        val nextX = sin(angle).toFloat() * length
        val nextY = -cos(angle).toFloat() * length
        if (dx != nextX || dy != nextY || wasLocked != locked) {
            dx = nextX
            dy = nextY
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = min(width, height) * .48f
        val span = min(width, height) * .31f
        val x = dx * span
        val y = dy * span
        canvas.translate(width / 2f, height / 2f)
        brush.style = Paint.Style.FILL
        brush.color = if (locked) colors.soft else colors.faint
        canvas.drawCircle(0f, 0f, r, brush)
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = context.dp(1f)
        brush.color = colors.primary.fade(.2f)
        canvas.drawCircle(0f, 0f, r * .7f, brush)
        brush.strokeCap = Paint.Cap.ROUND
        brush.strokeWidth = context.dp(2f)
        brush.color = if (locked) colors.primary else colors.hint
        repeat(4) {
            canvas.drawLine(-r * .08f, -r * .8f, 0f, -r * .89f, brush)
            canvas.drawLine(0f, -r * .89f, r * .08f, -r * .8f, brush)
            canvas.rotate(90f)
        }
        if (locked && hypot(dx, dy) > DEAD_ZONE) {
            brush.strokeWidth = context.dp(3f)
            brush.color = colors.primary.fade(.48f)
            canvas.drawLine(0f, 0f, x, y, brush)
            brush.style = Paint.Style.FILL
            brush.color = colors.primary
            canvas.drawCircle(0f, 0f, r * .075f, brush)
        }
        brush.style = Paint.Style.FILL
        brush.color = colors.primary.fade(.17f)
        canvas.drawCircle(x, y, r * .39f, brush)
        brush.color = colors.primary
        canvas.drawCircle(x, y, r * .33f, brush)
        brush.color = colors.primaryText
        canvas.drawCircle(x, y, r * .08f, brush)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (paused) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x
                downY = e.y
                centerTap =
                    locked &&
                        hypot(e.x - width / 2f, e.y - height / 2f) <= min(width, height) * .15f
                moving = true
                sendVector(e)
            }
            MotionEvent.ACTION_MOVE -> if (moving) sendVector(e)
            MotionEvent.ACTION_UP ->
                if (moving) {
                    sendVector(e)
                    endGesture()
                    performClick()
                }
            MotionEvent.ACTION_CANCEL,
            MotionEvent.ACTION_POINTER_DOWN -> release()
        }
        return true
    }

    private fun sendVector(e: MotionEvent) {
        val x = e.x - width / 2f
        val y = e.y - height / 2f
        val length = hypot(x, y)
        val radius = (min(width, height) * .31f).coerceAtLeast(1f)
        if (centerTap && hypot(e.x - downX, e.y - downY) > touchSlop) centerTap = false
        val strength =
            if (centerTap) 0f
            else ((length / radius - DEAD_ZONE) / (1f - DEAD_ZONE)).coerceIn(0f, 1f)
        val up = e.actionMasked == MotionEvent.ACTION_UP
        val neutral = strength == 0f || (up && !locked)
        dx = if (neutral) 0f else x / max(length, radius)
        dy = if (neutral) 0f else y / max(length, radius)
        val now = SystemClock.elapsedRealtime()
        if (e.actionMasked != MotionEvent.ACTION_MOVE || now - last >= 30) {
            Live.service?.steer(
                Math.toDegrees(atan2(x, -y).toDouble()),
                strength.toDouble(),
                release = up,
            )
            last = now
        }
        invalidate()
    }

    private fun endGesture() {
        moving = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    fun release() {
        // Only cancel an interrupted gesture. A normally released lock may keep moving in
        // background.
        if (!moving) return
        Live.service?.steer(0.0, 0.0, release = true)
        endGesture()
        dx = 0f
        dy = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val DEAD_ZONE = .09f
        const val FREE = "按住并拖动摇杆，松开停止移动"
    }
}

@SuppressLint("ClickableViewAccessibility")
class Joystick(private val service: SimulationService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private val palette = Palette(isDark(service))
    private val panel = service.stack()
    private val size = Settings.stickSize
    private val pad = StickPad(service, palette)
    private val lockSlot = service.box()
    private val grab = service.label("乐躺  ·  拖动", 12, palette.muted, true, true).oneLine()
    private var lastLock: Boolean? = null
    private val params =
        WindowManager.LayoutParams(
                service.dp(size + 16),
                service.dp(size + 96),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
                gravity = Gravity.TOP or Gravity.START
                alpha = Settings.opacity
            }

    fun show() {
        val bounds =
            if (Build.VERSION.SDK_INT >= 30) manager.currentWindowMetrics.bounds
            else
                Rect(
                    0,
                    0,
                    service.resources.displayMetrics.widthPixels,
                    service.resources.displayMetrics.heightPixels,
                )
        fun position(x: Int, y: Int) {
            params.x = x.coerceIn(0, (bounds.width() - params.width).coerceAtLeast(0))
            params.y =
                y.coerceIn(0, (bounds.height() - params.height - service.dp(44)).coerceAtLeast(0))
        }
        position(prefs.getInt("joyX", service.dp(16)), prefs.getInt("joyY", bounds.height() / 2))
        panel.background = service.solid(palette.paper, 22, palette.rule)
        panel.pad(8, 4)
        val header = service.row()
        grab.contentDescription = "拖动悬浮摇杆"
        var startX = 0
        var startY = 0
        grab.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x - event.rawX.toInt()
                    startY = params.y - event.rawY.toInt()
                }
                MotionEvent.ACTION_MOVE -> {
                    position(startX + event.rawX.toInt(), startY + event.rawY.toInt())
                    runCatching { manager.updateViewLayout(panel, params) }
                }
                MotionEvent.ACTION_UP ->
                    prefs.edit().putInt("joyX", params.x).putInt("joyY", params.y).apply()
            }
            true
        }
        header.add(grab, 0, 36, 1f)
        header.add(
            service.image(Icon.CLOSE, palette.text, "隐藏摇杆", 7, palette.faint, 20) {
                service.showStick(false)
            },
            32,
            32,
        )
        panel.add(header, h = 40)
        panel.add(pad, h = size)
        panel.add(lockSlot, h = 38, t = 4)
        render(Live.fix)
        manager.addView(panel, params)
    }

    fun render(fix: Fix?) {
        pad.render(fix)
        pad.alpha = if (fix?.paused == true) .45f else 1f
        val caption = if (fix?.paused == true) "已暂停" else "乐躺  ·  拖动"
        if (grab.text != caption) grab.text = caption
        val locked = fix?.locked == true
        if (lastLock != locked) {
            lastLock = locked
            lockSlot.removeAllViews()
            lockSlot.place(service.lockButton(palette, locked, service::lockStick), FILL, FILL)
        }
    }

    fun remove() {
        pad.release()
        runCatching { manager.removeViewImmediate(panel) }
    }
}
