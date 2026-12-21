package io.github.wumisc.safewalk

/**
 * 「上车核验」（激活前单次定位复核）的纯判定策略。
 *
 * ## 为什么还需要它
 *
 * 163/164 已经做了三件事：定位判车（[MotionContext]）、证据 90s 过期、自动模式保活定位流。
 * 但这些都依赖「后台定位流能持续供货」。真机上有两类情况会让它断供：
 *   · 没有授「后台定位」，或 ROM 省电把后台定位回调掐掉 → Tracker 里没有新鲜点；
 *   · 走到公交站后 GPS 丢星，接着就上了车 → 结论在 90s 有效期内外都可能滞后。
 *
 * 而预览显示必须「亮屏且解锁」（`isScreenUsable`），也就是激活那一刻 App 一定处于前台可见态，
 * 此时哪怕只有「仅使用期间」定位权限，单次 [android.location.LocationManager.getCurrentLocation]
 * 也能拿到一个实时点。所以真正要显示之前做一次**实时上车核验**，用这一刻的车速/位移说话：
 *   · 实时速度 ≥3.5m/s（12.6km/h）→ 公交/驾车，否决；
 *   · 与上一已知点的净位移均速 ≥3.5m/s 且位移 ≥120m → 否决（网络定位 getSpeed 常为 0）；
 *   · 精度差于 60m 的点不做否决依据（宁可不拦，也不拿垃圾点误杀正常走路）；
 *   · 核验超时 / 无权限 / 定位关闭 → 退回既有判据（不改变无定位机型的行为）。
 *
 * 纯逻辑、不依赖 android.*，可 JVM 单测。
 */
object VehicleProbePolicy {

    /** 单次实时定位核验的超时（毫秒）；超时即按既有判据放行，不卡死激活 */
    const val PROBE_TIMEOUT_MS = 2_500L

    /** 实时速度判车下限（m/s）：3.5m/s ≈ 12.6km/h，步行/快走达不到 */
    const val SPEED_MPS = 3.5

    /** 位移均速判车下限（m/s） */
    const val AVG_SPEED_MPS = 3.5

    /** 位移判车的最小净位移（米）：过滤定位漂移（走路 60s 最多 ~132m） */
    const val MIN_TRIP_M = 120.0

    /** 位移判车的有效时间差范围（毫秒） */
    const val MIN_DT_MS = 15_000L
    const val MAX_DT_MS = 300_000L

    /** 精度差于这个值的定位点不参与核验否决（与 [MotionContext.MAX_ACCURACY_M] 一致） */
    const val MAX_ACCURACY_M = 60.0f

    /** 已有 WALKING 证据的新鲜可信期：最新点 25s 内才免核验直接放行 */
    const val TRUST_FRESH_WALK_MS = 25_000L

    /** 核验命中车载后的压制期（毫秒）：期间不再反复请求定位，也不再尝试激活 */
    const val VETO_HOLD_MS = 20_000L

    /**
     * 这个实时定位点是否证明「在车上」。
     *
     * @param fix  当前实时点
     * @param prev 上一个已知定位点（可为 null）
     */
    @JvmStatic
    fun isVehicleFix(fix: MotionContext.Fix, prev: MotionContext.Fix?): Boolean {
        if (fix.ts <= 0L) return false
        if (fix.accuracyM > 0f && fix.accuracyM > MAX_ACCURACY_M) return false
        if (fix.speedMps > 0f && fix.speedMps >= SPEED_MPS) return true
        if (prev == null) return false
        val dt = fix.ts - prev.ts
        if (dt < MIN_DT_MS || dt > MAX_DT_MS) return false
        val d = MotionContext.distanceMeters(prev.lat, prev.lon, fix.lat, fix.lon)
        if (d < MIN_TRIP_M) return false
        val avg = d / (dt / 1000.0)
        return avg >= AVG_SPEED_MPS
    }

    /**
     * 既有定位结论是否已经足够可信到「免核验直接激活」。
     *
     * @param verdict          [MotionContext.verdictNow] 的结论
     * @param newestFixAgeMs   最新定位点距今毫秒；没有点时传 Long.MAX_VALUE
     */
    @JvmStatic
    fun trustedFreshWalking(verdict: MotionContext.Verdict, newestFixAgeMs: Long): Boolean {
        return verdict == MotionContext.Verdict.WALKING &&
                newestFixAgeMs in 0..TRUST_FRESH_WALK_MS
    }
}