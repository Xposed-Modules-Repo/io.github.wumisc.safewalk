package io.github.wumisc.safewalk;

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
 * 【5.8.3】超级岛开关契约。
 *
 * <p>用户原话：「没事儿就搁那嘎达显示个超级岛，看着就烦」。默认关：只要开关是关的，
 * 通知管理器一条 {@code miui.focus.param} 都不许写，系统就不会把胶囊挂到顶部。
 *
 * <p>锁四件事：① 键存在且默认 false；② baseBuilder 与 notifyWithActions 两条路径
 * 都受开关控制（漏掉后者，夜间照明那条常显通知照样常驻岛上）；③ 设置页有开关且
 * 接线到该键；④ 布局里真有这一行。
 */
@RunWith(JUnit4.class)
public class SuperIslandSwitchContractTest {

    @Test
    public void prefKeyExistsAndDefaultsOff() throws IOException {
        String keys = read("app/src/main/java/io/github/wumisc/safewalk/SafeWalkDataStore.kt");
        assertTrue("必须定义 enableSuperIsland",
                keys.contains("const val enableSuperIsland = \"enableSuperIsland\""));

        String activity = read("app/src/main/java/io/github/wumisc/safewalk/SmartReminderActivity.java");
        assertTrue("设置页必须按默认 false 载入",
                activity.contains("SafeWalkPrefKey.enableSuperIsland, false"));

        String manager = read("app/src/main/java/io/github/wumisc/safewalk/SafeWalkNotificationManager.kt");
        assertTrue("通知管理器读该键时必须给 false",
                manager.contains("SafeWalkPrefKey.enableSuperIsland, false"));
    }

    @Test
    public void bothFocusPathsAreGated() throws IOException {
        String manager = read("app/src/main/java/io/github/wumisc/safewalk/SafeWalkNotificationManager.kt");
        assertTrue("必须有 islandEnabled() 判定", manager.contains("private fun islandEnabled()"));
        assertTrue("baseBuilder 路径受开关控制",
                manager.contains("if (!islandEnabled()) return@also"));
        assertTrue("notifyWithActions 路径受开关控制",
                manager.contains("if (!islandEnabled()) {"));
        // 关了之后走普通 notify，通知栏按钮仍然在
        assertTrue("关岛后必须退回普通 notify", manager.contains("notify(id, b)"));
    }

    @Test
    public void settingsRowIsWired() throws IOException {
        String activity = read("app/src/main/java/io/github/wumisc/safewalk/SmartReminderActivity.java");
        assertTrue("开关必须绑定", activity.contains("findViewById(R.id.sw_super_island)"));
        assertTrue("整行可点", activity.contains("R.id.card_super_island"));
        assertTrue("改动要落盘", activity.contains("saveSwitch(SafeWalkPrefKey.enableSuperIsland, c)"));

        String layout = read("app/src/main/res/layout/activity_smart_reminder.xml");
        assertTrue("布局里要有这一行", layout.contains("@+id/card_super_island"));
        assertTrue("布局里要有开关控件", layout.contains("@+id/sw_super_island"));
        assertTrue("文案要说清默认关", layout.contains("超级岛提醒"));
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
        throw new IOException("找不到源文件: " + rel);
    }
}
