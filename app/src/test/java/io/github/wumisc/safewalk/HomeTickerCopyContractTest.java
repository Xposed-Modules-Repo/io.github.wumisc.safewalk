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
 * 【5.8.6】首页动态文字的内容与接线契约。
 *
 * <p>这条测试守的是「事实」而不是「措辞」：模块在无框架（独立模式）下确实能跑
 * 行走模式 / 路况小窗 / SOS / 报平安，而 50 步提醒、超级岛、系统 UI 适配必须有钩子。
 * 一旦有人把文案改成「完全不需要框架」，用户装上就会发现对不上，属于信任级 bug。
 */
@RunWith(JUnit4.class)
public class HomeTickerCopyContractTest {

    @Test
    public void firstLineTellsNoRootNoFramework() throws IOException {
        String strings = read("app/src/main/res/values/strings.xml");
        int i = strings.indexOf("<string-array name=\"home_ticker_lines\">");
        assertTrue("找不到轮播文案数组", i > 0);
        int end = strings.indexOf("</string-array>", i);
        String block = strings.substring(i, end);

        String first = firstItem(block);
        assertTrue("第一句必须讲清不依赖 root", first.contains("Root"));
        assertTrue("第一句必须讲清不用装框架", first.contains("不用装框架") || first.contains("不需要框架"));
        // 第一句必须点名「装上也真能用」的能力，不能只说「不需要框架」就完事
        assertTrue("要给出独立模式确实可用的能力", first.contains("行走模式") || first.contains("路况"));
    }

    @Test
    public void secondLineExplainsWhatFrameworkAdds() throws IOException {
        String block = arrayBlock();
        assertTrue("要说明装框架后才有的东西", block.contains("LSPosed") || block.contains("KernelSU"));
        assertTrue("要指名至少一项钩子侧能力", block.contains("50 步") || block.contains("超级岛"));
    }

    @Test
    public void invitesSharing() throws IOException {
        String block = arrayBlock();
        assertTrue("要有一句鼓励分享给朋友", block.contains("分享") || block.contains("转给"));
    }

    @Test
    public void linesStayShortEnoughForTwoLines() throws IOException {
        String block = arrayBlock();
        List<String> items = items(block);
        assertTrue("轮播至少 3 条才有轮播的必要", items.size() >= 3);
        for (String s : items) {
            // 13sp / 411dp 宽，一行约 26 字；两行上限 ~52，留出标点余量按 46 卡
            assertTrue("文案过长会顶到三行、撑高布局：" + s, s.length() <= 46);
            assertFalse("不得含内容级拦截器敏感词（点击查看）", s.contains("点击查看"));
        }
    }

    @Test
    public void layoutReservesTwoLinesAndStaysQuietForTalkBack() throws IOException {
        String layout = read("app/src/main/res/layout/activity_main.xml");
        int i = layout.indexOf("@+id/tv_home_ticker");
        assertTrue("首页标题下要有轮播 TextView", i > 0);
        int start = layout.lastIndexOf('<', i);
        int end = layout.indexOf('>', i);
        String tag = layout.substring(start, end + 1);
        assertTrue("必须固定两行高度，否则切换时整页抖动", tag.contains("minLines=\"2\""));
        assertTrue("读屏不许每 5 秒播报一次", tag.contains("accessibilityLiveRegion=\"none\""));
        assertFalse("旧的静态文案要彻底移除，避免和轮播重复",
                tag.contains("海阔天空"));
    }

    @Test
    public void mainActivityStartsAndStopsWithLifecycle() throws IOException {
        String src = read("app/src/main/java/io/github/wumisc/safewalk/MainActivity.java");
        assertTrue("onResume 要启动轮播", src.contains("startHomeTicker();"));
        assertTrue("onPause 要停掉定时器", src.contains("homeTicker.stop();"));
        assertTrue("动画开关要读系统设置", src.contains("HomeTicker.animationsAllowed("));
    }

    private static String arrayBlock() throws IOException {
        String strings = read("app/src/main/res/values/strings.xml");
        int i = strings.indexOf("<string-array name=\"home_ticker_lines\">");
        assertTrue("找不到轮播文案数组", i > 0);
        int end = strings.indexOf("</string-array>", i);
        return strings.substring(i, end);
    }

    private static String firstItem(String block) {
        List<String> list = items(block);
        return list.isEmpty() ? "" : list.get(0);
    }

    private static List<String> items(String block) {
        List<String> out = new ArrayList<String>();
        int i = 0;
        while ((i = block.indexOf("<item>", i)) >= 0) {
            int j = block.indexOf("</item>", i);
            if (j < 0) break;
            out.add(block.substring(i + 6, j).trim());
            i = j + 7;
        }
        return out;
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
