package io.github.wumisc.safewalk

/**
 * 【5.7.24-lx106】反编码缓存判据（纯逻辑，可单测）。
 *
 * ## 为什么需要
 *
 * 「到场提示」每 60 秒收一个定位点，旧实现**每个点都调一次系统 Geocoder**。
 * 用户把手机放在桌上、坐一小时地铁不动，地址根本没变，却已经发了 60 次
 * 反编码请求 —— Geocoder 是同步阻塞调用，国产 ROM 上无网时还会卡十几秒，
 * 既费电又占住判定线程。
 *
 * ## 判据
 *
 * 只有两种情况值得重新反编码：
 *   · 位置动了 ≥ [MOVE_REFRESH_M]（300 米）—— 地址可能变了；
 *   · 距上次反编码 ≥ [MAX_AGE_MS]（10 分钟）—— 兜一次，防止长时间停留后
 *     周边地名/商场信息变化。
 * 其余时候直接复用上次结果，包括「上次没取到地址」的情况：失败也按同样
 * 节流，不会每分钟重试一次把电量和线程都耗在必然失败的请求上。
 */
object GeocodeCachePolicy {

    /** 位移超过这个距离才重新反编码 */
    const val MOVE_REFRESH_M = 300.0

    /** 距上次反编码超过这个时间就兜一次 */
    const val MAX_AGE_MS = 10L * 60 * 1000

    /**
     * @param nowMs       当前时刻（`System.currentTimeMillis()`）
     * @param lastQueryMs 上次反编码（成功或失败）的时刻；0 表示从未
     * @param movedMeters 距上次反编码位置移动的距离；无法计算时传 [Double.MAX_VALUE]
     */
    @JvmStatic
    fun shouldQuery(nowMs: Long, lastQueryMs: Long, movedMeters: Double): Boolean {
        if (lastQueryMs <= 0L) return true
        if (nowMs - lastQueryMs >= MAX_AGE_MS) return true
        return movedMeters >= MOVE_REFRESH_M
    }

    /** 两点球面距离（米），haversine 公式。坐标非法时返回 [Double.MAX_VALUE] 强制刷新 */
    @JvmStatic
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1.isNaN() || lon1.isNaN() || lat2.isNaN() || lon2.isNaN()) return Double.MAX_VALUE
        if (lat1 < -90.0 || lat1 > 90.0 || lat2 < -90.0 || lat2 > 90.0) return Double.MAX_VALUE
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLon / 2).let { it * it }
        val c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a))
        return r * c
    }
}
