package io.github.wumisc.safewalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.Gravity;

import org.junit.Test;

/**
 * S1「横竖屏小窗位置逻辑」纯 JVM 回归用例（5.9.0）。
 *
 * <p>直接调用生产策略 [PreviewWindowPlacementPolicy]，覆盖：
 * <ul>
 *   <li>竖屏：状态栏/手势条安全区 + 四角停靠；</li>
 *   <li>横屏：挖孔/侧边导航栏安全区 + 横条尺寸；</li>
 *   <li>横竖屏切换后四角语义一致、边距不把窗口顶出安全区；</li>
 *   <li>超大窗口按原宽高比等比缩进安全区，不变形不出界。</li>
 * </ul>
 */
public class PreviewWindowPlacementPolicyTest {

    private static final String TL = RearCameraOverlay.CORNER_TL;
    private static final String TR = RearCameraOverlay.CORNER_TR;
    private static final String BL = RearCameraOverlay.CORNER_BL;
    private static final String BR = RearCameraOverlay.CORNER_BR;

    /** 把 gravity + x/y 换算成相对整屏的四个边界，便于断言“完整落在安全区内”。 */
    private static int[] bounds(PreviewWindowPlacementPolicy.Placement p,
                                int screenW, int screenH,
                                int insetLeft, int insetTop, int insetRight, int insetBottom) {
        int safeLeft = insetLeft;
        int safeTop = insetTop;
        int safeRight = screenW - insetRight;
        int safeBottom = screenH - insetBottom;
        boolean horizontalStart = (p.gravity & Gravity.START) == Gravity.START;
        boolean verticalTop = (p.gravity & Gravity.TOP) == Gravity.TOP;
        int left = horizontalStart ? safeLeft + p.x : safeRight - p.x - p.width;
        int top = verticalTop ? safeTop + p.y : safeBottom - p.y - p.height;
        return new int[]{left, top, left + p.width, top + p.height};
    }

    private static void assertInside(PreviewWindowPlacementPolicy.Placement p,
                                     int screenW, int screenH,
                                     int insetLeft, int insetTop, int insetRight, int insetBottom) {
        int[] b = bounds(p, screenW, screenH, insetLeft, insetTop, insetRight, insetBottom);
        assertTrue("左边界不得越过安全区左缘: " + b[0], b[0] >= insetLeft);
        assertTrue("上边界不得越过安全区上缘: " + b[1], b[1] >= insetTop);
        assertTrue("右边界不得越过安全区右缘: " + b[2], b[2] <= screenW - insetRight);
        assertTrue("下边界不得越过安全区下缘: " + b[3], b[3] <= screenH - insetBottom);
    }

    @Test
    public void portrait_safeInsetsAndFourCornersStayInside() {
        int sw = 1080, sh = 2400;
        int il = 0, it = 90, ir = 0, ib = 120;
        int margin = 36;
        int w = 450, h = 780;
        int[] expectGravity = {
                Gravity.TOP | Gravity.START,
                Gravity.TOP | Gravity.END,
                Gravity.BOTTOM | Gravity.START,
                Gravity.BOTTOM | Gravity.END
        };
        String[] corners = {TL, TR, BL, BR};
        for (int i = 0; i < corners.length; i++) {
            PreviewWindowPlacementPolicy.Placement p =
                    PreviewWindowPlacementPolicy.place(
                            sw, sh, il, it, ir, ib, margin, w, h, corners[i]);
            assertEquals("竖屏窗口尺寸不变", w, p.width);
            assertEquals("竖屏窗口尺寸不变", h, p.height);
            assertEquals("四角重力映射", expectGravity[i], p.gravity);
            assertEquals("边距按用户值", margin, p.x);
            assertEquals("边距按用户值", margin, p.y);
            assertFalse("空间充足不应触发缩放", p.fitted);
            assertInside(p, sw, sh, il, it, ir, ib);
        }
    }

    @Test
    public void landscape_cutoutAndSideNavAreRespected() {
        // 横屏：左侧挖孔 120px，右侧导航栏 90px；小窗是 780x450 的横条
        int sw = 2400, sh = 1080;
        int il = 120, it = 0, ir = 90, ib = 0;
        int margin = 30;

        PreviewWindowPlacementPolicy.Placement tl =
                PreviewWindowPlacementPolicy.place(sw, sh, il, it, ir, ib, margin, 780, 450, TL);
        assertEquals(Gravity.TOP | Gravity.START, tl.gravity);
        assertInside(tl, sw, sh, il, it, ir, ib);
        int[] btl = bounds(tl, sw, sh, il, it, ir, ib);
        assertEquals("左上角须避开左侧挖孔 + 边距", 120 + 30, btl[0]);
        assertEquals("左上角须避开上缘 + 边距", 30, btl[1]);

        PreviewWindowPlacementPolicy.Placement br =
                PreviewWindowPlacementPolicy.place(sw, sh, il, it, ir, ib, margin, 780, 450, BR);
        assertEquals(Gravity.BOTTOM | Gravity.END, br.gravity);
        assertInside(br, sw, sh, il, it, ir, ib);
        int[] bbr = bounds(br, sw, sh, il, it, ir, ib);
        assertEquals("右下角须避开右侧导航栏 + 边距", 2400 - 90 - 30, bbr[2]);
        assertEquals("右下角须避开下缘 + 边距", 1080 - 30, bbr[3]);
    }

    @Test
    public void rotation_keepsCornerMeaningAndRecomputesSafeRect() {
        int margin = 24;
        // 同一“右下”设置：竖屏竖条 → 横屏横条，都以各自安全区右下为锚点
        PreviewWindowPlacementPolicy.Placement portrait =
                PreviewWindowPlacementPolicy.place(1080, 2400, 0, 90, 0, 120,
                        margin, 450, 780, BR);
        PreviewWindowPlacementPolicy.Placement landscape =
                PreviewWindowPlacementPolicy.place(2400, 1080, 120, 0, 90, 0,
                        margin, 780, 450, BR);
        assertEquals(Gravity.BOTTOM | Gravity.END, portrait.gravity);
        assertEquals(Gravity.BOTTOM | Gravity.END, landscape.gravity);
        assertInside(portrait, 1080, 2400, 0, 90, 0, 120);
        assertInside(landscape, 2400, 1080, 120, 0, 90, 0);
    }

    @Test
    public void oversizedWindow_scalesProportionallyInsideSafeArea() {
        // 800x500 小屏，横条期望 1248x720（超出安全区），必须等比缩进
        PreviewWindowPlacementPolicy.Placement p =
                PreviewWindowPlacementPolicy.place(800, 500, 0, 40, 0, 20,
                        30, 1248, 720, BR);
        assertTrue("超出安全区须触发缩放", p.fitted);
        assertInside(p, 800, 500, 0, 40, 0, 20);
        double before = 1248.0 / 720.0;
        double after = p.width / (double) p.height;
        assertTrue("缩放后宽高比须保持，不得拉变形: " + after,
                Math.abs(after - before) < 0.01);
        assertTrue("宽度不得超过安全区", p.width <= 800);
        assertTrue("高度不得超过安全区", p.height <= 440);
    }

    @Test
    public void hugeMargin_shrinksMarginBeforePushingWindowOutside() {
        // 400x300 安全区里放 300x200 的窗口，边距 80 已超过左右余量（50/侧）
        PreviewWindowPlacementPolicy.Placement p =
                PreviewWindowPlacementPolicy.place(400, 300, 20, 10, 20, 10,
                        80, 300, 200, BR);
        assertEquals(Gravity.BOTTOM | Gravity.END, p.gravity);
        assertFalse("窗口本身没超安全区，不应缩窗口", p.fitted);
        assertEquals("窗口尺寸保持用户值", 300, p.width);
        assertEquals("窗口尺寸保持用户值", 200, p.height);
        assertTrue("横向边距必须夹到剩余空间内", p.x <= (400 - 40 - 300) / 2);
        assertTrue("纵向边距必须夹到剩余空间内", p.y <= (300 - 20 - 200) / 2);
        assertInside(p, 400, 300, 20, 10, 20, 10);
    }

    /** 源码契约：窗口参数必须设置系统栏/挖孔 fit，并采用 NEVER 挖孔模式。 */
    @Test
    public void overlaySource_usesSafeAreaFitAndCutoutAvoidance() throws Exception {
        String src = new String(
                java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                        "src/main/java/io/github/wumisc/safewalk/RearCameraOverlay.kt")),
                java.nio.charset.StandardCharsets.UTF_8);
        String code = src.replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)^\\s*//.*$", "");
        assertTrue("须调用 PreviewWindowPlacementPolicy.place",
                code.contains("PreviewWindowPlacementPolicy.place("));
        assertTrue("须 fit systemBars + displayCutout",
                code.contains("WindowInsets.Type.systemBars()") &&
                        code.contains("WindowInsets.Type.displayCutout()"));
        assertTrue("沉浸式时也须按完整安全区留位",
                code.contains("setFitInsetsIgnoringVisibility(true)"));
        assertTrue("小窗不得铺进挖孔区",
                code.contains("LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER"));
    }
}