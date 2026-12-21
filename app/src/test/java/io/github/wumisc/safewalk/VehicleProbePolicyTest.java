package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * [VehicleProbePolicy] 回归测试：激活前单点定位「上车核验」。
 */
public class VehicleProbePolicyTest {

    private static final double M_PER_DEG = 111_320.0;

    private static MotionContext.Fix fix(long ts, double northMeters, float speed, float acc) {
        return new MotionContext.Fix(ts, 47.2 + northMeters / M_PER_DEG, 123.6, speed, acc);
    }

    @Test
    public void liveSpeedAboveThresholdIsVehicle() {
        // 公交 20km/h ≈ 5.56m/s，GPS 精度 15m
        MotionContext.Fix cur = fix(100_000L, 0, 5.56f, 15f);
        assertTrue(VehicleProbePolicy.isVehicleFix(cur, null));
    }

    @Test
    public void walkingSpeedIsNotVehicle() {
        MotionContext.Fix cur = fix(100_000L, 0, 1.4f, 10f);
        assertFalse(VehicleProbePolicy.isVehicleFix(cur, null));
    }

    /** 网络定位 getSpeed 恒为 0：靠与上一已知点的位移均速判车（60s 走 333m ≈ 20km/h） */
    @Test
    public void displacementSpeedFlagsBusWhenSpeedIsZero() {
        MotionContext.Fix prev = fix(0L, 0, 0f, 40f);
        MotionContext.Fix cur = fix(60_000L, 333, 0f, 40f);
        assertTrue(VehicleProbePolicy.isVehicleFix(cur, prev));
    }

    /** 走路 60 秒走 84m：不判车 */
    @Test
    public void walkingDisplacementIsNotVehicle() {
        MotionContext.Fix prev = fix(0L, 0, 0f, 15f);
        MotionContext.Fix cur = fix(60_000L, 84, 0f, 15f);
        assertFalse(VehicleProbePolicy.isVehicleFix(cur, prev));
    }

    /** 快走 2.2m/s 60 秒 132m：位移超过 120m 但均速不足 3.5m/s，也不能误判 */
    @Test
    public void briskWalkDisplacementIsNotVehicle() {
        MotionContext.Fix prev = fix(0L, 0, 0f, 12f);
        MotionContext.Fix cur = fix(60_000L, 132, 0f, 12f);
        assertFalse(VehicleProbePolicy.isVehicleFix(cur, prev));
    }

    /** 精度 300m 的垃圾点不能作为否决依据 */
    @Test
    public void coarseFixCannotVeto() {
        MotionContext.Fix cur = fix(100_000L, 0, 15f, 300f);
        assertFalse(VehicleProbePolicy.isVehicleFix(cur, null));
    }

    /** 原地 GPS 漂移 130m / 60s：虽满足位移但均速 2.17m/s 不够，且增量时间过短也不判 */
    @Test
    public void gpsJitterIsNotVehicle() {
        MotionContext.Fix prev = fix(0L, 0, 0f, 30f);
        MotionContext.Fix cur = fix(60_000L, 130, 0f, 30f);
        assertFalse(VehicleProbePolicy.isVehicleFix(cur, prev));
        // 相邻 5 秒跳了 130m（漂移/换基站）：时间差不足 15s，不判
        MotionContext.Fix near = fix(5_000L, 130, 0f, 30f);
        assertFalse(VehicleProbePolicy.isVehicleFix(near, prev));
    }

    @Test
    public void trustedFreshWalkingMatrix() {
        assertTrue(VehicleProbePolicy.trustedFreshWalking(MotionContext.Verdict.WALKING, 5_000L));
        assertTrue(VehicleProbePolicy.trustedFreshWalking(MotionContext.Verdict.WALKING,
                VehicleProbePolicy.TRUST_FRESH_WALK_MS));
        assertFalse("定位点超过 25s 未刷新 → 需要实时核验",
                VehicleProbePolicy.trustedFreshWalking(MotionContext.Verdict.WALKING, 26_000L));
        assertFalse("STILL 不能免核验",
                VehicleProbePolicy.trustedFreshWalking(MotionContext.Verdict.STILL, 5_000L));
        assertFalse("UNKNOWN 不能免核验",
                VehicleProbePolicy.trustedFreshWalking(MotionContext.Verdict.UNKNOWN, 5_000L));
        assertFalse("VEHICLE 不能免核验",
                VehicleProbePolicy.trustedFreshWalking(MotionContext.Verdict.VEHICLE, 5_000L));
    }
}