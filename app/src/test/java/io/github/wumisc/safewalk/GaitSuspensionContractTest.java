package io.github.wumisc.safewalk;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/**
 * 【5.8.0】功耗/稳定性接线契约：纯策略有单测，这里锁住服务真的调用了它们。
 */
public class GaitSuspensionContractTest {

    private static String service() throws Exception {
        File f = new File("src/main/java/io/github/wumisc/safewalk/WalkPreviewService.java");
        assertTrue("读不到服务源码", f.exists());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void serviceSuspendsAndResumesGaitAcc() throws Exception {
        String s = service();
        assertTrue("巡检里没有暂停判定", s.contains("maybeSuspendGaitAcc()"));
        assertTrue("亮屏必须恢复采样", s.contains("resumeGaitAcc(\"亮屏/解锁\")"));
        assertTrue("检测到步子必须恢复采样",
                s.contains("main.post(() -> resumeGaitAcc(\"检测到步子\"))"));
        assertTrue("暂停期间巡检应放慢", s.contains("GAIT_TICK_SUSPENDED_MS"));
    }

    @Test
    public void serviceStartsWithTickWatchdog() throws Exception {
        String s = service();
        assertTrue(s.contains("startTickWatchdog()"));
        assertTrue(s.contains("TickWatchdogPolicy.shouldRearm"));
        assertTrue("销毁时必须停掉看门狗线程", s.contains("tickWatchdog.shutdownNow()"));
    }
}
