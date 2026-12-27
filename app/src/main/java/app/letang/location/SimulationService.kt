package app.letang.location

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.*
import android.provider.Settings as AndroidSettings
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A forcibly killed process cannot unregister its test providers. Record them first, then on the
 * next foreground launch undo only the session this app started.
 */
internal object TestProviders {
    private const val KEY = "registeredProviders"
    private val known = setOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)

    private fun pending() = prefs.getStringSet(KEY, emptySet()).orEmpty().intersect(known)

    @Synchronized
    fun beforeAdd(name: String) {
        require(name in known)
        check(prefs.edit().putStringSet(KEY, pending() + name).commit()) { "无法记录模拟状态，请检查可用空间" }
    }

    @Synchronized
    fun clear(): Boolean {
        val remaining = pending().toMutableSet()
        if (remaining.isEmpty()) return true
        if (!Live.allowed(app)) return false
        val manager = app.getSystemService(LocationManager::class.java)
        for (name in remaining.toList()) {
            try {
                manager.removeTestProvider(name)
                remaining.remove(name)
            } catch (_: IllegalArgumentException) {
                // Already removed by the OS.
                remaining.remove(name)
            } catch (_: RuntimeException) {
                // Keep the marker until the next foreground recovery.
            }
        }
        return prefs.edit().putStringSet(KEY, remaining).commit() && remaining.isEmpty()
    }

    fun recoverIfIdle() {
        if (Live.running || pending().isEmpty()) return
        if (clear()) toast("已清理上次异常退出的模拟位置") else toast("上次模拟未正常结束，请在开发者选项中重新选择乐躺后返回")
    }
}

object Live {
    @Volatile
    var trip: Trip? = null
        private set

    @Volatile
    var fix: Fix? = null
        private set

    var service: SimulationService? = null
    var listener: (() -> Unit)? = null
    val running
        get() = trip != null

    fun start(activity: Activity, task: Trip) {
        if (running) return
        trip = task
        try {
            activity.startForegroundService(
                Intent(activity, SimulationService::class.java).setAction("start")
            )
        } catch (e: Exception) {
            trip = null
            toast("无法启动服务，请在应用前台检查定位权限")
        }
        listener?.invoke()
    }

    fun emit(sample: Fix?) {
        fix = sample
        if (sample == null) trip = null
        listener?.invoke()
    }

    fun allowed(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_MOCK_LOCATION,
            Process.myUid(),
            context.packageName,
        ) == AppOpsManager.MODE_ALLOWED
    }

    fun hasLocation(context: Context) =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
}

class SimulationService : Service() {
    private val manager by lazy { getSystemService(LocationManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val thread = HandlerThread("lazyroam-simulation")
    private lateinit var worker: Handler
    private val closing = AtomicBoolean(false)
    private val providers = mutableListOf<String>()
    private var initialized = false
    private var joystick: Joystick? = null
    private var lastStatus = ""
    private var lastNotification = 0L
    private val tick =
        object : Runnable {
            override fun run() {
                if (closing.get()) return
                guarded {
                    check(Live.allowed(this@SimulationService)) { "模拟位置授权已失效，请检查开发者选项" }
                    check(manager.isLocationEnabled) { "请打开设备的定位服务" }
                    val result = Fix(Native.ask("tick"))
                    publish(result)
                    if (!closing.get()) worker.postDelayed(this, Settings.interval)
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
        Live.service = this
        val channel = NotificationChannel(CHANNEL, "位置模拟", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        notifications.createNotificationChannel(channel)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val task = Live.trip
        if (task == null || closing.get()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            "start" -> {
                if (initialized) return START_NOT_STICKY
                try {
                    startForeground(
                        ID,
                        notification(null),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                    )
                } catch (e: Exception) {
                    finish("请检查系统定位服务与应用定位权限")
                    return START_NOT_STICKY
                }
                initialized = true
                worker.post {
                    guarded {
                        check(Live.allowed(this)) { "请先在开发者选项中选择乐躺" }
                        check(manager.isLocationEnabled) { "请开启系统定位服务" }
                        check(TestProviders.clear()) { "请先清理上次异常退出的模拟位置" }
                        register(LocationManager.GPS_PROVIDER)
                        if (manager.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
                            try {
                                register(LocationManager.NETWORK_PROVIDER)
                            } catch (_: IllegalArgumentException) {
                                /* Some devices expose GPS only. */
                            }
                        }
                        val initial = Fix(Native.ask("start", task.json()))
                        publish(initial)
                        io.execute {
                            runCatching { Native.ask("record", task.json()) }
                                .onFailure { toast("历史记录写入失败") }
                        }
                        if (task.mode == Mode.STICK)
                            main.post {
                                if (!closing.get() && AndroidSettings.canDrawOverlays(this))
                                    showStick(true)
                            }
                        if (!closing.get()) worker.postDelayed(tick, Settings.interval)
                    }
                }
            }
            "stop" -> finish()
            "unlock" -> if (task.mode == Mode.STICK && Live.fix?.locked == true) lockStick(false)
            "pause",
            "resume" -> control(intent.action!!)
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun register(provider: String) {
        val gps = provider == LocationManager.GPS_PROVIDER
        TestProviders.beforeAdd(provider)
        // Marked test providers require the user's system mock-location app selection.
        if (Build.VERSION.SDK_INT >= 31) {
            val properties =
                ProviderProperties.Builder()
                    .setHasNetworkRequirement(!gps)
                    .setHasSatelliteRequirement(gps)
                    .setHasAltitudeSupport(true)
                    .setHasSpeedSupport(true)
                    .setHasBearingSupport(true)
                    .setPowerUsage(
                        if (gps) ProviderProperties.POWER_USAGE_HIGH
                        else ProviderProperties.POWER_USAGE_LOW
                    )
                    .setAccuracy(
                        if (gps) ProviderProperties.ACCURACY_FINE
                        else ProviderProperties.ACCURACY_COARSE
                    )
                    .build()
            manager.addTestProvider(provider, properties)
        } else registerLegacy(provider, gps)
        providers.add(provider)
        manager.setTestProviderEnabled(provider, true)
    }

    // Android 10/11 expose the equivalent constants on Criteria, before ProviderProperties existed.
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("WrongConstant")
    private fun registerLegacy(provider: String, gps: Boolean) {
        manager.addTestProvider(
            provider,
            !gps,
            gps,
            false,
            false,
            true,
            true,
            true,
            if (gps) Criteria.POWER_HIGH else Criteria.POWER_LOW,
            if (gps) Criteria.ACCURACY_FINE else Criteria.ACCURACY_COARSE,
        )
    }

    private fun guarded(action: () -> Unit) {
        if (closing.get()) return
        try {
            action()
        } catch (_: SecurityException) {
            main.post { finish("模拟位置授权已失效，请重新检查权限") }
        } catch (e: Exception) {
            main.post {
                finish(if (e is IllegalStateException) e.message else "当前设备无法更新模拟位置，请检查开发者选项")
            }
        }
    }

    private fun publish(f: Fix) {
        if (closing.get()) return
        for (provider in providers) {
            val location =
                Location(provider).apply {
                    latitude = f.geo.lat
                    longitude = f.geo.lon
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    accuracy = Settings.accuracy
                    altitude = Settings.altitude
                    bearing = f.bearing
                    speed = f.speed.toFloat()
                }
            manager.setTestProviderLocation(provider, location)
        }
        main.post {
            if (closing.get() || Live.service !== this) return@post
            val lockChanged = Live.fix?.locked != f.locked
            Live.emit(f)
            joystick?.render(f)
            val now = SystemClock.elapsedRealtime()
            if (lockChanged || lastStatus != f.status || now - lastNotification >= 10000L) {
                lastStatus = f.status
                lastNotification = now
                runCatching { notifications.notify(ID, notification(f)) }
            }
        }
    }

    fun control(action: String, speed: Double = 0.0) {
        if (action == "stop") {
            finish()
            return
        }
        worker.post {
            guarded {
                val data = if (action == "speed") js("speed" to speed) else js()
                publish(Fix(Native.ask(action, data)))
            }
        }
    }

    fun lockStick(enabled: Boolean) {
        if (!initialized || closing.get() || Live.trip?.mode != Mode.STICK) return
        worker.post {
            guarded { publish(Fix(Native.ask("lockStick", js("locked" to enabled)))) }
        }
    }

    fun steer(angle: Double, amount: Double, release: Boolean = false) {
        if (!initialized || closing.get() || Live.trip?.mode != Mode.STICK) return
        worker.post {
            guarded {
                val command = if (release) "releaseStick" else "steer"
                val sample = Native.ask(command, js("bearing" to angle, "strength" to amount))
                // A finger lift must reach Android immediately, even at long update intervals.
                if (release) publish(Fix(sample))
            }
        }
    }

    fun showStick(show: Boolean) {
        joystick?.remove()
        joystick = null
        if (show && Live.trip?.mode == Mode.STICK && AndroidSettings.canDrawOverlays(this)) {
            try {
                joystick = Joystick(this).also { it.show() }
            } catch (_: Exception) {
                toast("悬浮窗不可用，请使用应用内摇杆")
            }
        }
        Live.listener?.invoke()
    }

    val overlayVisible
        get() = joystick != null

    private fun notification(f: Fix?): Notification {
        val task = Live.trip
        fun action(command: String, label: String): Notification.Action {
            val intent = Intent(this, SimulationService::class.java).setAction(command)
            val pending =
                PendingIntent.getService(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            return Notification.Action.Builder(
                    null as android.graphics.drawable.Icon?,
                    label,
                    pending,
                )
                .build()
        }
        val open =
            PendingIntent.getActivity(
                this,
                1,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val sub =
            if (f == null) "正在初始化模拟位置"
            else if (task?.mode == Mode.FIXED) f.geo.pretty()
            else
                distance(f.distance) +
                    "   ·   " +
                    speedLabel(f.speed) +
                    "   ·   " +
                    elapsed(f.elapsed)
        val builder =
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_pin)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setContentTitle("乐躺 · ${task?.mode?.title.orEmpty()}  ${f?.status.orEmpty()}")
                .setContentText(sub)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (Build.VERSION.SDK_INT >= 31)
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (f != null && !f.completed && task?.mode != Mode.FIXED)
            builder.addAction(if (f.paused) action("resume", "继续") else action("pause", "暂停"))
        if (f?.locked == true) builder.addAction(action("unlock", "解除锁定"))
        return builder.addAction(action("stop", "停止模拟")).build()
    }

    private fun finish(message: String? = null) {
        if (!closing.compareAndSet(false, true)) return
        if (!message.isNullOrEmpty()) toast(message)
        joystick?.remove()
        joystick = null
        worker.removeCallbacksAndMessages(null)
        worker.post {
            releaseResources()
            main.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (Live.service === this) {
                    Live.service = null
                    Live.emit(null)
                }
                stopSelf()
            }
        }
    }

    private fun releaseResources() {
        if (!TestProviders.clear()) toast("未能移除测试定位，请检查开发者选项后重新打开乐躺")
        providers.clear()
        runCatching { Native.ask("stop") }
    }

    override fun onDestroy() {
        if (closing.compareAndSet(false, true)) {
            joystick?.remove()
            worker.removeCallbacksAndMessages(null)
            worker.post {
                releaseResources()
                main.post {
                    if (Live.service === this) {
                        Live.service = null
                        Live.emit(null)
                    }
                }
            }
        }
        thread.quitSafely()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "simulation"
        private const val ID = 710
    }
}
