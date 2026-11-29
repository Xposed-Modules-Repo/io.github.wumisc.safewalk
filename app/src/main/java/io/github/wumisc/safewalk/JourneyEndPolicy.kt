package io.github.wumisc.safewalk

/**
 * 【5.7.21 行程结束】纯状态机：把「持续在移动 → 停住不动」翻成一条「这趟走完了」事件。
 *
 * ## 为什么只靠速度与位移
 *
 * 高德导航结束、12306 到站这类 App 内事件，最准的是读它们的通知（见
 * [ArrivalSignalService]）。但那要用户手动授权通知使用权，而且不同版本文案会变。
 * 所以留一层完全不依赖任何 App 的兜底：只要「连续移动够久、够远，然后停稳」，
 * 就认为一趟行程结束。
 *
 * ## 误判的代价是可控的
 *
 * 这里只**提醒**，不替用户发消息；误报一次只是多一条「到了吗，报个平安」，
 * 用户划掉即可。所以宁可把判据放宽一点，也不能让真到站的人收不到。
 *
 * 纯逻辑、无 android 依赖（时间与速度都由调用方喂），可直接单测。
 */
class JourneyEndPolicy(
    private val cfg: Config = Config()
) {

    /** 场景：速度档位决定文案只是「落地 / 到站 / 到了」的语气，不改变发送内容 */
    enum class Kind { AIR, RAIL, CAR }

    data class Event(val kind: Kind, val distanceKm: Double, val maxSpeedKmh: Double)

    data class Config(
        /** 判定「在移动」的速度下限（km/h）。低于它算静止。 */
        val startKmh: Float = 20f,
        /** 判定「已停稳」的速度上限（km/h） */
        val stopKmh: Float = 5f,
        /** 停稳要保持多久才算到站（毫秒）：过减速带、堵车 30 秒都不该算结束 */
        val stopHoldMs: Long = 120_000L,
        /** 累计移动至少多久（毫秒）：散步、挪车不算一趟行程 */
        val minMovingMs: Long = 10L * 60_000L,
        /** 累计位移至少多远（公里）：家门口绕两圈不算 */
        val minDistanceKm: Double = 3.0,
        /** 单个采样的定位精度上限（米）：更大的点直接丢，避免基站漂移伪造出速度 */
        val maxAccuracyM: Float = 500f,
        /** 相邻采样最大计入时长（毫秒）：穿隧道/飞行模式下断档很久，不能算进移动时间 */
        val maxSampleGapMs: Long = 300_000L,
        /** 长途（火车/飞机）的速度门槛（km/h） */
        val railKmh: Float = 90f,
        val airKmh: Float = 400f,
        /**
         * 高速要保持多久才算「在铁路上」而不是「在高速上」。
         *
         * 高速开车 100~120 km/h 与普速列车速度重叠，只看瞬时速度会把开车回家
         * 说成「到站了」。真正的列车会连续二三十分钟维持这个速度不急停急起，
         * 高速上则会有匝道、限速、收费站。20 分钟是保守但有依据的界线。
         */
        val railHoldMs: Long = 20L * 60_000L,
        /** 空中要保持多久才算「飞过」：起飞后爬升阶段速度也会短暂破 400，不能一破就判 */
        val airHoldMs: Long = 5L * 60_000L
    )

    private var moving = false
    private var movingMs = 0L
    private var distanceKm = 0.0
    private var maxSpeedKmh = 0.0f
    private var fastMs = 0L
    private var airMs = 0L
    private var lastTs = 0L
    private var stopSinceTs = 0L
    private var pending: Event? = null

    /**
     * 【5.7.23】外部给的「这趟在坐火车」提示（12306 购票短信识别出的行程窗口）。
     *
     * 有了它，场景就不必再靠 90 km/h 的高铁门槛去猜：C/K/T 字头跑 60~80 km/h，
     * 只按速度会一律说成「到了」，而用户明明在车上。提示由调用方按时间窗喂进来，
     * 本类自己不读时钟、不碰偏好，仍是纯状态机。
     */
    private var railHint = false

    fun setRailHint(active: Boolean) {
        railHint = active
    }

    /** 当前是否处于「一段行程中」（供诊断/UI 显示） */
    val inJourney: Boolean get() = moving

    /** 喂一个采样。speedKmh < 0 表示这次没拿到速度（无定位/权限缺失），按断档处理。 */
    fun onSample(speedKmh: Float, accuracyM: Float, deltaKm: Double, ts: Long) {
        if (ts <= 0L) return
        if (speedKmh < 0f || accuracyM > cfg.maxAccuracyM) {
            // 不可信采样：只推进时间基线，不改变状态（否则会在隧道里被判成「停」）
            lastTs = ts
            return
        }
        val dt = if (lastTs > 0L) ts - lastTs else 0L
        lastTs = ts
        if (dt > cfg.maxSampleGapMs) {
            // 断档太久：这段既不算移动时间，也不把「停稳」往前推
            if (moving) stopSinceTs = ts
            return
        }
        if (speedKmh >= cfg.startKmh) {
            moving = true
            movingMs += dt
            stopSinceTs = 0L
            distanceKm += if (deltaKm > 0.0) deltaKm else 0.0
            if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh
            if (speedKmh >= cfg.railKmh) fastMs += dt
            if (speedKmh >= cfg.airKmh) airMs += dt
            return
        }
        if (!moving) return
        if (speedKmh > cfg.stopKmh) {
            // 慢但没停（堵车蠕行、进站减速中）：把停稳计时清零，继续算移动
            stopSinceTs = 0L
            return
        }
        if (stopSinceTs == 0L) {
            stopSinceTs = ts
            return
        }
        if (ts - stopSinceTs < cfg.stopHoldMs) return
        if (movingMs < cfg.minMovingMs || distanceKm < cfg.minDistanceKm) {
            // 走走停停但总量不够：清账，等下一段
            reset()
            return
        }
        pending = Event(kindOf(), distanceKm, maxSpeedKmh.toDouble())
        reset()
    }

    /** 取走一条待发事件（取完即清，避免重复提醒） */
    fun poll(): Event? {
        val e = pending ?: return null
        pending = null
        return e
    }

    private fun kindOf(): Kind = when {
        airMs >= cfg.airHoldMs -> Kind.AIR
        fastMs >= cfg.railHoldMs -> Kind.RAIL
        railHint -> Kind.RAIL
        else -> Kind.CAR
    }

    private fun reset() {
        moving = false
        movingMs = 0L
        distanceKm = 0.0
        maxSpeedKmh = 0.0f
        fastMs = 0L
        airMs = 0L
        stopSinceTs = 0L
    }
}
