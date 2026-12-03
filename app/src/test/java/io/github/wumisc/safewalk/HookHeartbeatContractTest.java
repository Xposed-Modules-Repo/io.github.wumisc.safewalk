package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 【5.7.24-lx107】「总是显示注入失败」回归契约。
 *
 * 根因：5.7.24-lx103 为了省电，把 60 秒模块就绪广播缩成「指纹变化才发」。
 * 但这条广播同时是 App 首页判断注入存活的心跳（HookStatusStore 的时间戳），
 * 心跳停发后超过新鲜度阈值就被判成「注入失联」——模块明明在正常工作。
 *
 * 锁住两件事：
 * ① Hook 每 60 秒必须无条件广播一次（不再用指纹门控整条广播）；
 * ② App 侧对同一运行版本只做一次重活（安装指纹 + 7 个 key），
 *    后续心跳只刷新时间戳 —— 省电改在这里做，不改心跳本身。
 */
public class HookHeartbeatContractTest {

    private static final String BASE = "src/main/java/io/github/wumisc/safewalk/";

    private static String read(String rel) throws Exception {
        File f = new File(rel);
        assertTrue("读不到: " + f.getAbsolutePath(), f.exists());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void hook_sendsHeartbeatEverySixtySeconds() throws Exception {
        String hook = read(BASE + "SafeWalkLSPHook.kt");
        assertTrue("缺少 60 秒心跳节奏",
                hook.contains("if (now - lastStatusPingTs >= 60_000L)"));
        assertTrue("心跳必须无条件通知 App",
                hook.contains("currentApplication()?.let { notifyModuleReady(it) }"));
        assertFalse("心跳不得再被指纹门控整条吞掉",
                hook.contains("if (pingKey != lastStatusPingKey)"));
    }

    @Test
    public void app_dedupesHeavyReadyWork() throws Exception {
        String receiver = read(BASE + "KeepAliveReceiver.kt");
        assertTrue("必须有本进程内的重活去重键",
                receiver.contains("lastHeavyReadyKey"));
        assertTrue("同一运行版本只做一次安装指纹",
                receiver.contains("if (lastHeavyReadyKey != readyKey)"));
        assertTrue("心跳时间戳必须每次都刷新",
                receiver.contains("HookStatusStore.record("));
    }
}
