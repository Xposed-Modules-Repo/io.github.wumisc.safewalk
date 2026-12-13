package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 【5.8.7】SafeScrollView 的手势仲裁契约。
 *
 * <p>要守的就一件事：**竖向拖动必须被接管**，哪怕这页内容不足一屏、根本滚不动。
 * 因为接管之后子 View（诊断日志开关那一行）会收到 ACTION_CANCEL，按压态被清掉，
 * 抬手时不会再 performClick —— 这才是"滑一下不变成点一下"的机制。
 *
 * <p>同时也守反向：横向拖动不许抢，否则主界面的左右滑动切页会被 ScrollView 吃掉。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h891dp-xxhdpi")
public class SafeScrollViewTest {

    private SafeScrollView newView() {
        return new SafeScrollView(ApplicationProvider.getApplicationContext());
    }

    /** 一个完整的手指动作用例：DOWN → 若干 MOVE → UP，返回每次 MOVE 的拦截结果。 */
    private boolean[] moves(SafeScrollView sv, float dxEach, float dyEach, int steps) {
        long t = 0;
        sv.onInterceptTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 100, 800, 0));
        boolean[] out = new boolean[steps];
        for (int i = 0; i < steps; i++) {
            t += 16;
            out[i] = sv.onInterceptTouchEvent(MotionEvent.obtain(
                    t, t, MotionEvent.ACTION_MOVE, 100 + dxEach * (i + 1), 800 + dyEach * (i + 1), 0));
        }
        t += 16;
        sv.onInterceptTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_UP, 100, 700, 0));
        return out;
    }

    @Test
    public void verticalDragIsTakenOverImmediatelyAfterSlop() {
        SafeScrollView sv = newView();
        int slop = ViewConfiguration.get(ApplicationProvider.getApplicationContext())
                .getScaledTouchSlop();
        // 每次上移 20px，超过 slop（通常 24px 以内）之前不应拦，之后必须一直拦
        boolean[] r = moves(sv, 0, -20, 10);
        assertTrue("竖向拖动超过 slop 后必须接管事件流", r[9]);
        int firstTrue = -1;
        for (int i = 0; i < r.length; i++) {
            if (r[i]) { firstTrue = i; break; }
        }
        assertTrue("必须在该次手势内就接管，不能等抬手", firstTrue >= 0 && firstTrue <= 4);
        // 接管之后每一步都不许松手
        for (int i = firstTrue; i < r.length; i++) {
            assertTrue("接管后第 " + i + " 步又放行了", r[i]);
        }
        // UP 后复位，下一个手势重新判定
        assertFalse("UP 后要复位，下一个手势重新判定", sv.isVerticalDragForTest());
        assertTrue("slop 值合理性", slop > 0);
    }

    @Test
    public void horizontalDragIsNotIntercepted() {
        SafeScrollView sv = newView();
        boolean[] r = moves(sv, 30, -3, 10);
        for (int i = 0; i < r.length; i++) {
            assertFalse("横向手势必须放行，交给左右滑切页，第 " + i + " 步被抢了", r[i]);
        }
    }

    @Test
    public void tinyJitterIsStillATap() {
        SafeScrollView sv = newView();
        // 手指轻微抖动 2px：仍是点击，不能被当成拖动
        boolean[] r = moves(sv, 1, -2, 6);
        for (boolean v : r) assertFalse("轻微抖动不该被当成滑动", v);
    }

    @Test
    public void touchEventIsConsumedWhileDragging() {
        SafeScrollView sv = newView();
        long t = 0;
        sv.onInterceptTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 100, 800, 0));
        t += 16;
        sv.onInterceptTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_MOVE, 100, 780, 0));
        // 接管后由 onTouchEvent 继续消费，即使内容不足一屏（父类返回 false）
        assertTrue("拖动期间必须继续消费，避免抬手时事件被上抛",
                sv.onTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_MOVE, 100, 780, 0)));
    }
}
