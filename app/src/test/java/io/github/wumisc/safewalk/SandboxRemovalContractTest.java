package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 【5.7.24-lx105】删除「步态沙盒」入口的源码契约。
 *
 * 沙盒是开发期离线验证判据的工具，普通用户点进去只会看到一堆波形和导出按钮。
 * 用户明确要求「删除多余选项，比如沙盒」，这里锁住四件事，避免以后又被加回来：
 * ① 清单里不再声明该 Activity；② 行走模式布局里不再有入口卡；
 * ③ 页面代码里不再启动它；④ 类文件已删除。
 */
public class SandboxRemovalContractTest {

    private static final String BASE = "src/main/java/io/github/wumisc/safewalk/";

    private static String read(String rel) throws Exception {
        File f = new File(rel);
        org.junit.Assert.assertTrue("读不到: " + f.getAbsolutePath(), f.exists());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void manifest_hasNoSandboxActivity() throws Exception {
        String manifest = read("src/main/AndroidManifest.xml");
        assertFalse("清单里仍有 GaitSandboxActivity", manifest.contains("GaitSandboxActivity"));
        assertFalse("清单里仍有「步态沙盒」label", manifest.contains("步态沙盒"));
    }

    @Test
    public void walkModeLayout_hasNoSandboxCard() throws Exception {
        String layout = read("src/main/res/layout/activity_walk_mode.xml");
        assertFalse("布局里仍有沙盒卡片 id", layout.contains("card_gait_sandbox"));
        assertFalse("布局里仍有沙盒按钮 id", layout.contains("btn_gait_sandbox"));
        assertFalse("布局里仍有「步态沙盒」文案", layout.contains("步态沙盒"));
    }

    @Test
    public void walkModeActivity_doesNotLaunchSandbox() throws Exception {
        String activity = read(BASE + "WalkModeActivity.java");
        assertFalse("行走模式页仍在启动沙盒", activity.contains("GaitSandboxActivity"));
        assertFalse("行走模式页仍引用沙盒卡片", activity.contains("card_gait_sandbox"));
    }

    @Test
    public void sandboxClass_isDeleted() {
        File f = new File(BASE + "GaitSandboxActivity.kt");
        assertFalse("沙盒类文件还在: " + f.getAbsolutePath(), f.exists());
    }
}
