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
 * 【5.8.4】主界面三页的滚动契约。
 *
 * <p>用户反馈「关于页面很长，还不能上下滑动」。三页滚动容器显式打开：
 * {@code clipToPadding="false"}（最后一张卡能滚到悬浮导航栏之上）、
 * {@code scrollbars="vertical"}（有可滚动的视觉提示）、
 * {@code fillViewport="true"}（内容短时也铺满，不留半截背景）。
 */
@RunWith(JUnit4.class)
public class MainScrollContractTest {

    @Test
    public void allThreePagesAreScrollViews() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        // ScrollView 开标签 3 个 + 闭标签 3 个
        assertTrue("三页都必须是滚动容器", count(layout, "<ScrollView") == 3);
        assertTrue("闭标签数量要配平", count(layout, "</ScrollView>") == 3);
        assertTrue("首页", layout.contains("android:id=\"@+id/page_settings\""));
        assertTrue("功能页", layout.contains("android:id=\"@+id/page_features\""));
        assertTrue("关于页", layout.contains("android:id=\"@+id/page_about\""));
    }

    @Test
    public void aboutPageDeclaresScrollEssentials() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        int i = layout.indexOf("@+id/page_about");
        assertTrue("找不到关于页", i > 0);
        // 开始标签跨多行：从 id 起取足量上下文，检查到下一个空行前的属性块
        int end = layout.indexOf('>', i);
        String tag = layout.substring(Math.max(0, i - 120), Math.min(layout.length(), end + 1));
        assertTrue("clipToPadding=false：最后一张卡要能滚过底部留白",
                tag.contains("clipToPadding=\"false\""));
        assertTrue("要显示竖向滚动条", tag.contains("scrollbars=\"vertical\""));
        assertTrue("fillViewport=true", tag.contains("fillViewport=\"true\""));
        assertTrue("底部留白要够悬浮导航栏", tag.contains("paddingBottom=\"110dp\""));
    }

    @Test
    public void switchingToAboutResetsScrollAndLeavesEvidence() throws IOException {
        String src = read("app/src/main/java/io/github/wumisc/safewalk/MainActivity.java");
        assertTrue("切到关于页要回到顶部", src.contains("if (index == 2) pageAbout.scrollTo(0, 0)"));
        assertTrue("要落一条滚动能力诊断", src.contains("[ui] 关于页 视口="));
        assertTrue("诊断必须节流", src.contains("DiagLog.logThrottled(\"ui.about\""));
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
        throw new IOException("找不到源文件: " + rel);
    }
}
