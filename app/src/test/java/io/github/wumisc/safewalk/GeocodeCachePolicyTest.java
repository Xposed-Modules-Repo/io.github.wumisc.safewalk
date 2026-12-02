package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 【5.7.24-lx106】反编码缓存判据测试。
 *
 * 背景：到场提示每 60 秒收一个定位点，旧实现每个点都调一次系统 Geocoder。
 * 静止一小时就是 60 次同步网络调用。这里锁住「同地不再查、移动或超时才查」。
 */
public class GeocodeCachePolicyTest {

    private static final long T0 = 1_700_000_000_000L;

    @Test
    public void firstQuery_alwaysHappens() {
        assertTrue(GeocodeCachePolicy.shouldQuery(T0, 0L, 0.0));
    }

    @Test
    public void sameSpot_withinWindow_reusesCache() {
        // 原地 60 秒后再来一个点：距离 0，距上次 60 秒 → 复用
        assertFalse(GeocodeCachePolicy.shouldQuery(T0 + 60_000L, T0, 0.0));
        assertFalse(GeocodeCachePolicy.shouldQuery(T0 + 5 * 60_000L, T0, 20.0));
    }

    @Test
    public void movedFarEnough_refreshes() {
        assertTrue(GeocodeCachePolicy.shouldQuery(T0 + 60_000L, T0, 350.0));
        assertTrue(GeocodeCachePolicy.shouldQuery(T0 + 60_000L, T0, GeocodeCachePolicy.MOVE_REFRESH_M));
    }

    @Test
    public void staleCache_refreshesEvenIfStationary() {
        assertTrue(GeocodeCachePolicy.shouldQuery(T0 + GeocodeCachePolicy.MAX_AGE_MS, T0, 0.0));
        assertFalse(GeocodeCachePolicy.shouldQuery(
                T0 + GeocodeCachePolicy.MAX_AGE_MS - 1, T0, 0.0));
    }

    @Test
    public void distance_isSaneForKnownOffsets() {
        // 纬度 1° 约 111.2 km
        double d = GeocodeCachePolicy.distanceMeters(30.0, 120.0, 31.0, 120.0);
        assertTrue("1 度纬度算出来是 " + d, d > 110_000 && d < 112_000);
        // 同一点为 0
        assertTrue(GeocodeCachePolicy.distanceMeters(30.0, 120.0, 30.0, 120.0) < 0.01);
        // 非法坐标 → 强制刷新
        assertTrue(GeocodeCachePolicy.distanceMeters(Double.NaN, 0, 0, 0) == Double.MAX_VALUE);
        assertTrue(GeocodeCachePolicy.distanceMeters(91.0, 0, 0, 0) == Double.MAX_VALUE);
    }
}
