package io.github.wumisc.safewalk

import android.Manifest
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat

/**
 * 【5.7.21 行程结束报平安】通知使用权服务：既是「到站信号」的耳朵，也是速度状态机的宿主。
 *
 * ## 为什么用 NotificationListenerService 当宿主
 *
 * 它由系统绑定、常驻、无需前台服务通知 —— 恰好适合「用户授权后一直听着」的定位。
 * 再单开一个前台服务只为测速，会多出一条用户永远看到的常驻通知，不值当。
 *
 * ## 三条信号源，谁先到算谁
 *
 * · **App 通知**：高德「已到达目的地」、12306 到站、航旅纵横落地 —— 精确，但依赖授权与文案；
 * · **厂商助理通知**（5.7.23）：12306 把行程推给系统助理，助理再上超级岛；卡片读不到，
 *   助理发的那条通知能读，判定更严（必须带车次/航班号）；
 * · **速度状态机**（[JourneyEndPolicy]）：连续移动够久够远之后停稳 —— 不依赖任何 App，
 *   连「用户没装高德、只看仪表盘」也能工作。5.7.23 起，12306 购票短信里有「某车次 19:09 开」
 *   时，发车 10 分钟后把这段标成铁路，慢速列车也不必去凑 90 km/h 的高铁门槛。
 *
 * 两条都只在「提醒」层面生效：不代发任何消息，用户点通知才决定走微信还是短信。
 */
class ArrivalSignalService : NotificationListenerService() {

    companion object {
        private const val TAG = "journey"

        /** 同一条行程只提醒一次的最小间隔 */
        private const val COOLDOWN_MS = 30L * 60_000L

        /** 定位采样：30 秒 / 100 米。测速够用，耗电可控 */
        private const val LOC_INTERVAL_MS = 30_000L
        private const val LOC_MIN_DISTANCE_M = 100f

        @JvmStatic
        fun isEnabled(ctx: Context): Boolean =
            SafePrefs.getBool(prefs(ctx), SafeWalkPrefKey.journeyEndReport, true)

        /** 通知使用权是否已授予（本服务是否出现在已启用列表里） */
        @JvmStatic
        fun isGranted(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(
                ctx.contentResolver, "enabled_notification_listeners"
            ) ?: return false
            val me = ComponentName(ctx, ArrivalSignalService::class.java)
            return flat.split(':').any {
                ComponentName.unflattenFromString(it) == me
            }
        }

        /** 跳到系统的「通知使用权」设置页，用户自己开关 */
        @JvmStatic
        fun openGrantSettings(ctx: Context) {
            try {
                ctx.startActivity(
                    android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                try {
                    ctx.startActivity(
                        android.content.Intent(Settings.ACTION_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) {
                }
            }
        }

        private fun prefs(ctx: Context) =
            ctx.getSharedPreferences("safewalk_xsp", Context.MODE_PRIVATE)
    }

    private var policy = JourneyEndPolicy()
    private var lm: LocationManager? = null
    private var listener: LocationListener? = null
    private var lastLoc: Location? = null
    private var lastNotifyTs = 0L
    private var lastSignalKey: String? = null
    private val labelCache = HashMap<String, Boolean>()
    private val assistantCache = HashMap<String, Boolean>()

    /**
     * 用户可能在通知使用权已连接期间来回切换「行程结束报平安」。
     * 旧实现只在 onListenerConnected 调一次 startLocation：关掉后采样里 stopLocation，
     * 再打开时服务不会重连，定位测速这条兜底就永久失效到下次重启/重连。
     */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SafeWalkPrefKey.journeyEndReport) {
            try {
                if (isEnabled(this)) {
                    DiagLog.log("[$TAG] 行程结束提醒已开启 → 尝试恢复定位测速")
                    startLocation()
                } else {
                    DiagLog.log("[$TAG] 行程结束提醒已关闭 → 释放定位")
                    stopLocation()
                }
            } catch (t: Throwable) {
                DiagLog.log("[$TAG] 开关切换处理失败: ${t.javaClass.simpleName}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        DiagLog.init(applicationContext)
        try {
            prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Throwable) {
        }
    }

    override fun onListenerConnected() {
        DiagLog.log("[$TAG] 通知使用权已连接，开始监听到达信号")
        startLocation()
    }

    override fun onListenerDisconnected() {
        DiagLog.log("[$TAG] 通知使用权断开，停止定位")
        stopLocation()
    }

    override fun onDestroy() {
        try {
            prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Throwable) {
        }
        stopLocation()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            val pkg = sbn?.packageName ?: return
            if (!isEnabled(this)) return
            val n = sbn.notification ?: return
            val extras = n.extras ?: return
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            if (text.isNullOrBlank()) {
                text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            }
            // 两条通道：出行类 App 本身，或厂商助理转发上超级岛的那条
            val travel = isTravelApp(pkg)
            val assistant = !travel && isAssistantApp(pkg)
            if (!travel && !assistant) return
            val kind = if (travel) {
                ArrivalSignal.classify(true, title, text)
            } else {
                ArrivalSignal.classifyAssistant(title, text)
            }
            // 【5.7.24】命中与未命中都留一行：没有「有通知但没认出来」的记录，
            // 下一版只能继续猜文案。助理的天气/快递不带行程字样，不记，免得挤掉有用的。
            if (kind != null || ArrivalSignal.looksRelevant(title, text)) {
                JourneySignalLog.record(
                    this,
                    if (travel) JourneySignalLog.CH_APP else JourneySignalLog.CH_ASSISTANT,
                    pkg, title, text, kind
                )
            }
            if (kind == null) return
            // 同一条通知重复更新（进度刷新）时只算一次
            val key = "$pkg|$title|$text"
            if (key == lastSignalKey) return
            lastSignalKey = key
            DiagLog.log("[$TAG] $pkg 命中到达信号：${title ?: ""} / ${text ?: ""}")
            fire(kind, "app")
        } catch (t: Throwable) {
            DiagLog.log("[$TAG] 解析通知失败: ${t.javaClass.simpleName}")
        }
    }

    /** 出行类应用：先认包名，再认应用名（包名会改，桌面上的名字不怎么改） */
    private fun isTravelApp(pkg: String): Boolean {
        if (ArrivalSignal.isKnownPackage(pkg)) return true
        labelCache[pkg]?.let { return it }
        val hit = try {
            val pm = packageManager
            val label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            ArrivalSignal.isTravelLabel(label)
        } catch (_: Throwable) {
            false
        }
        labelCache[pkg] = hit
        return hit
    }

    /**
     * 系统助理（小米智能助理 / 华为智慧助手·今天 / OPPO 负一屏…）。
     *
     * 12306 的行程先到助理，助理再上超级岛；卡片读不到，但它发的那条通知能读。
     * 助理还推天气/快递，所以文案判定走更严的 [ArrivalSignal.classifyAssistant]。
     */
    private fun isAssistantApp(pkg: String): Boolean {
        if (ArrivalSignal.isAssistantPackage(pkg)) return true
        assistantCache[pkg]?.let { return it }
        val hit = try {
            val pm = packageManager
            val label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            ArrivalSignal.isAssistantLabel(label)
        } catch (_: Throwable) {
            false
        }
        assistantCache[pkg] = hit
        return hit
    }

    /**
     * 触发一条「行程结束」提醒。
     *
     * 冷却按「30 分钟内只提醒一次」算 —— 到站时高德会同时发通知 + 状态机也判停，
     * 两条信号撞在一起不能弹两遍。
     */
    private fun fire(kind: JourneyEndPolicy.Kind, from: String) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyTs < COOLDOWN_MS) {
            DiagLog.log("[$TAG] 冷却中，忽略 $from 信号")
            return
        }
        lastNotifyTs = now
        DiagLog.log("[$TAG] 触发提醒 | 场景=$kind 来源=$from")
        try {
            SafeWalkNotificationManager(this).journeyEndNotice(kind)
            // 记为「已提示」，让主页置顶条能显示这条状态
            prefs(this).edit()
                .putLong(SafeWalkPrefKey.journeyEndLastTs, now)
                .putString(SafeWalkPrefKey.journeyEndLastKind, kind.name)
                .apply()
            // 这趟火车已经提醒过，车票提示就该退场：留着会在车站里再判一次「到站」
            if (kind == JourneyEndPolicy.Kind.RAIL && RailTicketStore.load(this) != null) {
                RailTicketStore.clear(this)
                DiagLog.log("[$TAG] 车票行程已完成提醒，清除提示")
            }
        } catch (t: Throwable) {
            DiagLog.log("[$TAG] 发送提醒失败: ${t.message}")
        }
    }

    // ---------------------------------------------------------------- 定位

    private fun startLocation() {
        if (!isEnabled(this)) {
            DiagLog.log("[$TAG] 开关关闭，不启动定位")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            // 没有定位权限 → 只剩通知信号。不是错误，只是少一条兜底。
            DiagLog.log("[$TAG] 无定位权限，仅使用 App 通知信号")
            return
        }
        if (listener != null) return
        val mgr = getSystemService(LOCATION_SERVICE) as? LocationManager ?: return
        lm = mgr
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                onSample(location)
            }

            @Deprecated("API 29 起由 onLocationChanged 承担")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {}
        }
        try {
            mgr.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, LOC_INTERVAL_MS, LOC_MIN_DISTANCE_M,
                l, Looper.getMainLooper()
            )
            listener = l
            DiagLog.log("[$TAG] 速度状态机已启动（GPS 30s/100m）")
        } catch (t: Throwable) {
            DiagLog.log("[$TAG] 注册定位失败: ${t.javaClass.simpleName}")
        }
    }

    private fun stopLocation() {
        val l = listener ?: return
        try {
            lm?.removeUpdates(l)
        } catch (_: Throwable) {
        }
        listener = null
        lastLoc = null
        policy = JourneyEndPolicy()
    }

    private fun onSample(loc: Location) {
        if (!isEnabled(this)) {
            DiagLog.log("[$TAG] 开关已关，停止定位")
            stopLocation()
            return
        }
        val prev = lastLoc
        val deltaKm = if (prev == null) 0.0 else (prev.distanceTo(loc) / 1000.0)
        lastLoc = loc
        val kmh = if (loc.hasSpeed()) loc.speed * 3.6f else -1f
        // 12306 购票短信给出「某车次 19:09 开」：发车 10 分钟后把这段时间标成铁路，
        // 于是 C/K/T 字头 60~80 km/h 也不用去凑 90 km/h 的高铁门槛
        val railHint = RailTicketStore.isRailWindow(this, System.currentTimeMillis())
        policy.setRailHint(railHint)
        policy.onSample(kmh, loc.accuracy, deltaKm, loc.time.takeIf { it > 0 } ?: System.currentTimeMillis())
        val e = policy.poll() ?: return
        DiagLog.log("[$TAG] 速度状态机判停 | 场景=${e.kind} 距离=${"%.1f".format(e.distanceKm)}km "
                + "峰值=${"%.0f".format(e.maxSpeedKmh)}km/h 车票窗口=$railHint")
        JourneySignalLog.record(
            this, JourneySignalLog.CH_MOTION, "-",
            "${"%.1f".format(e.distanceKm)}km ${"%.0f".format(e.maxSpeedKmh)}km/h",
            "车票窗口=$railHint", e.kind
        )
        fire(e.kind, "motion")
    }
}
