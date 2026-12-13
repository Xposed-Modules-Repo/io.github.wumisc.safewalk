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
 * 【5.8.4】主界面三页的滚动契约。
 *
 * <p>用户反馈「关于页面很长，还不能上下滑动」。真因是 padding 属性互相覆盖：
 * {@code android:padding="20dp"} 会把同时声明的 {@code paddingTop="40dp"} /
 * {@code paddingBottom="110dp"} 顶掉，底部留白退化成 20dp，可滚动量恒为 0，
 * 最后几行正好卡在悬浮导航栏后面。
 *
 * <p>所以这里的契约是「不许再用 android:padding 一次性写四边」——左右必须分开写，
 * 上下留白必须真的生效；配合 {@code clipToPadding="false"} 让留白算进可滚动范围。
 */
@RunWith(JUnit4.class)
public class MainScrollContractTest {

    @Test
    public void allThreePagesUseSafeScrollView() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        String open = "<io.github.wumisc.safewalk.SafeScrollView";
        String close = "</io.github.wumisc.safewalk.SafeScrollView>";
        assertTrue("三页都要换成能接住竖向手势的 SafeScrollView", count(layout, open) == 3);
        assertTrue("闭标签数量要配平", count(layout, close) == 3);
        assertTrue("不得残留原生 ScrollView（它不接管手势，滑一下会变点击）",
                count(layout, "<ScrollView") == 0);
        assertTrue("首页", layout.contains("android:id=\"@+id/page_settings\""));
        assertTrue("功能页", layout.contains("android:id=\"@+id/page_features\""));
        assertTrue("关于页", layout.contains("android:id=\"@+id/page_about\""));
    }

    @Test
    public void aboutPageDeclaresScrollEssentials() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        String tag = openTag(layout, "@+id/page_about");
        assertTrue("找不到关于页", !tag.isEmpty());
        assertTrue("clipToPadding=false：最后一张卡要能滚过底部留白",
                tag.contains("clipToPadding=\"false\""));
        assertTrue("要显示竖向滚动条", tag.contains("scrollbars=\"vertical\""));
        assertFalse("fillViewport 会把内容强行拉满一屏，可滚动量被抹成 0",
                tag.contains("fillViewport"));
        assertTrue("底部留白要够悬浮导航栏 + 抬离遮挡区", tag.contains("paddingBottom=\"140dp\""));
    }

    /**
     * 【5.8.5 真因防回归】三个滚动容器都不许出现 {@code android:padding="..."}：
     * 它会把 paddingTop / paddingBottom 覆盖成同一个值，直接让可滚动量归零。
     */
    @Test
    public void scrollPagesMustNotUseShorthandPadding() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        for (String id : new String[]{"page_settings", "page_features", "page_about"}) {
            String tag = openTag(layout, "@+id/" + id);
            assertTrue(id + " 不许用 android:padding（会顶掉 paddingTop/Bottom）",
                    !tag.contains("android:padding=\""));
            assertTrue(id + " 左右内边距要显式写", tag.contains("android:paddingLeft=\"20dp\"")
                    && tag.contains("android:paddingRight=\"20dp\""));
            assertTrue(id + " 底部留白要够悬浮导航栏 + 抬离遮挡区",
                    tag.contains("android:paddingBottom=\"140dp\""));
            assertTrue(id + " 顶部留白要被尊重", tag.contains("android:paddingTop=\"40dp\""));
        }
    }

    /** 【5.8.7】三页都不许再用 fillViewport：它会把内容撑到正好一屏，直接抹掉可滚动量。 */
    @Test
    public void noPageUsesFillViewport() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        for (String id : new String[]{"page_settings", "page_features", "page_about"}) {
            String tag = openTag(layout, "@+id/" + id);
            assertFalse(id + " 不得使用 fillViewport", tag.contains("fillViewport"));
        }
    }

    @Test
    public void switchingToAboutResetsScrollAndLeavesEvidence() throws IOException {
        String src = read("app/src/main/java/io/github/wumisc/safewalk/MainActivity.java");
        assertTrue("切到关于页要回到顶部", src.contains("if (index == 2) pageAbout.scrollTo(0, 0)"));
        assertTrue("要落一条滚动能力诊断", src.contains("[ui] 关于页 视口="));
        assertTrue("诊断必须节流", src.contains("DiagLog.logThrottled(\"ui.about\""));
    }

    /** 取出某个 View 的开始标签（从 id 所在位置往前找到 `<`，往后找到该标签的 `>`）。 */
    private static String openTag(String layout, String idMark) {
        int i = layout.indexOf(idMark);
        if (i < 0) return "";
        int start = layout.lastIndexOf('<', i);
        int end = layout.indexOf('>', i);
        if (start < 0 || end < 0) return "";
        return layout.substring(start, end + 1);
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
