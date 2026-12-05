package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/**
 * 【5.8.2】锁屏通知隐私 + 熄屏省电契约。
 *
 * <p>用户原话：「不要让通知在锁屏上显示，看着很头疼」。日常提醒（出行、行程结束、
 * 夜间照明、夜间手电、行走常驻）一律 {@code VISIBILITY_SECRET}：渠道级 + 单条级
 * 双层设置，因为个别 ROM 只认其中一层。
 *
 * <p>唯一例外是车祸预警：那是全屏急救卡，锁屏时必须能弹出来，刻意保持公开。
 *
 * <p>省电侧锁两条：① 熄屏后通知守护从 60 秒放宽到 5 分钟；② 步数落盘前先比对
 * 三元组，值没变不写盘。
 */
@RunWith(JUnit4.class)
public class LockScreenPrivacyContractTest {

    private static final String SECRET = "VISIBILITY_SECRET";

    @Test
    public void reminderChannelsAreSecretOnLockScreen() throws IOException {
        String src = read("app/src/main/java/io/github/wumisc/safewalk/SafeWalkNotificationManager.kt");
        assertTrue("出行提醒 / 行程结束 / 夜间照明三个渠道都必须 SECRET",
                count(src, SECRET) >= 4);   // 三个渠道 + baseBuilder 单条
        assertFalse("提醒渠道不得残留 VISIBILITY_PUBLIC",
                src.contains("VISIBILITY_PUBLIC"));
        assertTrue("单条通知也要锁一层（个别 ROM 只认通知对象）",
                src.contains(".setVisibility(NotificationCompat." + SECRET + ")"));
    }

    @Test
    public void walkForegroundNotificationIsSecretOnLockScreen() throws IOException {
        String src = read("app/src/main/java/io/github/wumisc/safewalk/WalkPreviewService.java");
        assertTrue("行走模式渠道必须 SECRET",
                src.contains("ch.setLockscreenVisibility(Notification." + SECRET + ")"));
        assertTrue("startForeground 那条通知必须 SECRET",
                src.contains(".setOngoing(true)"));
        assertTrue("刷新那条通知也要 SECRET",
                count(src, ".setVisibility(Notification." + SECRET + ")") >= 2);
    }

    @Test
    public void torchNotificationsAreSecretOnLockScreen() throws IOException {
        String channel = read("app/src/main/java/io/github/wumisc/safewalk/torch/TorchNotifyChannel.kt");
        String manager = read("app/src/main/java/io/github/wumisc/safewalk/torch/TorchNotificationManager.kt");
        assertTrue("手电渠道 SECRET", channel.contains(SECRET));
        assertFalse("手电渠道不得残留 PUBLIC", channel.contains("VISIBILITY_PUBLIC"));
        assertTrue("手电通知单条 SECRET", manager.contains(SECRET));
    }

    @Test
    public void crashAlertStaysVisibleOnLockScreen() throws IOException {
        // 急救卡是有意留在锁屏的：SECRET 会让车祸预警在全屏急救时也看不见。
        String src = read("app/src/main/java/io/github/wumisc/safewalk/CrashAlertReceiver.java");
        assertFalse("车祸预警不得被设成锁屏隐藏（渠道）",
                src.contains("lockscreenVisibility = android.app.Notification." + SECRET));
        assertFalse("车祸预警不得被设成锁屏隐藏（单条）",
                src.contains(".setVisibility(Notification." + SECRET + ")"));
        assertTrue("车祸预警必须仍是全屏 intent",
                src.contains(".setFullScreenIntent(pi, true)"));
    }

    @Test
    public void screenOffGuardIsRelaxedAndStepFlushIsDirtyChecked() throws IOException {
        String src = read("app/src/main/java/io/github/wumisc/safewalk/WalkPreviewService.java");
        assertTrue("熄屏守护间隔必须是 5 分钟",
                src.contains("NOTIF_GUARD_SCREEN_OFF_MS = 300_000L"));
        assertTrue("守护必须按屏幕状态选间隔",
                src.contains("screenInteractive ? NOTIF_GUARD_INTERVAL_MS : NOTIF_GUARD_SCREEN_OFF_MS"));
        assertTrue("步数落盘必须脏检查", src.contains("lastFlushedDayKey"));
        assertTrue("三元组没变必须早退", src.contains("lastFlushedBase == stepBaseTotal"));
    }

    private static int count(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    private static String read(String rel) throws IOException {
        List<Path> candidates = new ArrayList<Path>();
        candidates.add(Paths.get(rel));
        String userDir = System.getProperty("user.dir");
        if (userDir != null && !userDir.isEmpty()) {
            Path cwd = Paths.get(userDir);
            candidates.add(cwd.resolve(rel));
            candidates.add(cwd.resolve("..").resolve(rel));
        }
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            }
        }
        throw new IOException("找不到源文件: " + rel + "（尝试了 " + candidates + "）");
    }
}
