package io.github.wumisc.safewalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 【5.8.6】首页动态文字的轮播契约 + 文案事实校验。
 *
 * <p>两条底线：
 * <ul>
 *   <li><b>能停</b>：stop() 之后不能再改文字（后台定时器是省电口径的硬要求）；</li>
 *   <li><b>第一句必须是「不依赖 root/框架」</b>：这是要告诉新用户的核心信息，
 *       排在分享那类文案后面等于没说。</li>
 * </ul>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h891dp-xxhdpi")
public class HomeTickerTest {

    private static final String[] LINES = {"第一条", "第二条", "第三条"};

    private TextView newView() {
        return new TextView(ApplicationProvider.getApplicationContext());
    }

    @Test
    public void startsFromFirstLine() {
        TextView v = newView();
        HomeTicker t = new HomeTicker(v, LINES, 5_000L, false);
        t.start();
        assertEquals("第一条", v.getText().toString());
        assertEquals(0, t.index());
        assertTrue(t.isRunning());
    }

    @Test
    public void nextAdvancesAndWraps() {
        TextView v = newView();
        HomeTicker t = new HomeTicker(v, LINES, 5_000L, false);
        t.start();
        t.next();
        assertEquals("第二条", v.getText().toString());
        t.next();
        assertEquals("第三条", v.getText().toString());
        t.next();
        assertEquals("回到第一条", "第一条", v.getText().toString());
    }

    @Test
    public void stopFreezesTextAndState() {
        TextView v = newView();
        HomeTicker t = new HomeTicker(v, LINES, 5_000L, false);
        t.start();
        t.next();
        String frozen = v.getText().toString();
        t.stop();
        assertFalse(t.isRunning());
        // stop 之后再点 next 也不能动文字
        t.next();
        assertEquals(frozen, v.getText().toString());
    }

    @Test
    public void emptyLinesAreHarmless() {
        TextView v = newView();
        HomeTicker t = new HomeTicker(v, new String[0], 5_000L, false);
        t.start();
        t.next();
        assertFalse(t.isRunning());
    }

    /** 无障碍摘要只说第一条 + 总数，不给读屏塞四条完整文案。 */
    @Test
    public void accessibilitySummaryMentionsCount() {
        CharSequence s = HomeTicker.accessibilitySummary(LINES);
        assertTrue(s.toString().startsWith("第一条"));
        assertTrue(s.toString().contains("共 3 条"));
    }
}
