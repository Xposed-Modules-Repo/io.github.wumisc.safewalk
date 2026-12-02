package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 【5.7.24-lx104】功耗 / 稳定性改动源码契约。
 *
 * 这些行为在 JVM 里跑不到（真机定时器、SystemUI 进程、传感器硬件），只能锁住
 * 「代码结构」这一层，防止后续重构悄悄把省电与自愈改回去：
 *
 * ① gaitTick / tickRunnable 的自我排程必须在 finally 里 —— 一次异常不能断链；
 * ② 熄屏档必须真的被 Hook 用上（传 screenInteractiveCached()）；
 * ③ App 供数在线时不得再起 SystemUI 兜底加速度计；
 * ④ 日志 flush 必须走独立 IO 线程，不能占用传感器/主线程；
 * ⑤ 夜间手电时钟不得每拍无条件落盘。
 */
public class PowerStabilityContractTest {

    private static final String BASE = "src/main/java/io/github/wumisc/safewalk/";
    private static String service;
    private static String hook;
    private static String diagLog;
    private static String powerPolicy;
    private static String placeMonitor;

    @BeforeClass
    public static void load() throws Exception {
        service = read(BASE + "WalkPreviewService.java");
        hook = read(BASE + "SafeWalkLSPHook.kt");
        diagLog = read(BASE + "DiagLog.kt");
        powerPolicy = read(BASE + "PowerPolicy.kt");
        placeMonitor = read(BASE + "PlaceArrivalMonitor.kt");
    }

    private static String read(String rel) throws Exception {
        File f = new File(rel);
        assertTrue("契约测试读不到源码: " + f.getAbsolutePath(), f.exists());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** ① 预览服务的巡检链：排程必须在 finally，异常只丢一拍 */
    @Test
    public void gaitTick_reschedulesInFinally() {
        assertTrue("gaitTick 必须以 try 起头",
                service.contains("try {\n            long now = System.currentTimeMillis();"));
        assertTrue("gaitTick 的 postDelayed 必须在 finally 里",
                service.contains("} finally {\n            gaitHandler.postDelayed(this, nextGaitIntervalMs());"));
        assertTrue("gaitTick 异常必须被兜住并留痕",
                service.contains("gait.tick"));
    }

    /** ② Hook 主巡检：排程必须在 finally，且真正传入熄屏状态 */
    @Test
    public void hookTick_reschedulesInFinally_andUsesScreenState() {
        assertTrue("tickRunnable 的 postDelayed 必须在 finally 里",
                hook.contains("} finally {"));
        assertTrue("tick 节拍必须带屏幕状态",
                hook.contains("masterEnabled(), walking, previewActive, screenInteractiveCached()"));
        assertTrue("屏幕状态必须有缓存，不能每拍 IPC",
                hook.contains("SCREEN_STATE_TTL_MS"));
        assertTrue("熄屏档常量必须存在", powerPolicy.contains("SCREEN_OFF_MS"));
    }

    /** ③ 供数在线 → 停兜底；供数断掉 → 立刻可恢复 */
    @Test
    public void accFallback_onlyWhenAppFeedOffline() {
        assertTrue("自动恢复兜底必须带 !appFeedOnline 前置",
                hook.contains("!fallbackActive && !appFeedOnline"));
        assertTrue("供数在线时必须主动停兜底",
                hook.contains("appFeedOnline && fallbackActive"));
        assertTrue("停兜底后必须清冷却，供数断掉能立刻回来",
                hook.contains("lastFallbackTryTs = 0L"));
    }

    /** ④ 日志 flush 不得在调用者线程上同步写盘 */
    @Test
    public void diagFlush_runsOnIoThread() throws Exception {
        assertTrue("必须存在独立 IO 线程",
                diagLog.contains("SafeWalk-diag-io"));
        assertTrue("flush 必须投递到该线程",
                diagLog.contains("flushExec.execute"));
        assertTrue("同一时刻只允许一拍排队", diagLog.contains("flushQueued"));
    }

    /** ⑤ 夜间手电时钟：不得每拍无条件 apply() */
    @Test
    public void torchClocks_persistOnlyWhenChanged() {
        assertTrue("落盘必须按变化判定", service.contains("manualChanged"));
        assertTrue("行走时间戳必须按分钟级节流",
                service.contains("walkChanged && torchNow - lastTorchWalkPersistAt"));
        assertTrue("节流常量必须存在", service.contains("TORCH_CLOCK_PERSIST_MS"));
        assertTrue("写盘必须被变化判定包住",
                service.contains("if (manualChanged\n                || (walkChanged && torchNow - lastTorchWalkPersistAt >= TORCH_CLOCK_PERSIST_MS)) {"));
    }

    /** ⑥ 到场监控：按开关启停 + 反编码缓存 */
    @Test
    public void placeMonitor_gatedAndCached() {
        assertTrue("监控必须提供按开关启停的 sync",
                placeMonitor.contains("fun sync(ctx: Context)"));
        assertTrue("两个开关都关时必须能停掉定位",
                placeMonitor.contains("else if (running)"));
        assertTrue("服务必须走 sync 而不是无条件 start",
                service.contains("PlaceArrivalMonitor.sync(getApplicationContext())"));
        assertFalse("服务里不应再有无条件 start",
                service.contains("PlaceArrivalMonitor.start(getApplicationContext());"));
        assertTrue("反编码必须先过缓存判据",
                placeMonitor.contains("GeocodeCachePolicy.shouldQuery"));
        assertTrue("地址必须真的被缓存复用", placeMonitor.contains("lastGeoAddr"));
    }
}
