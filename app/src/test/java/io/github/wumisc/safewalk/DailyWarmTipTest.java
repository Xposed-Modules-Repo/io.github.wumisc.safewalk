package io.github.wumisc.safewalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

/** 【5.8.14】实况每日温馨提示：按天轮换、当天固定、周期内不重复。 */
public class DailyWarmTipTest {

    @Test
    public void sameDayIsStable() {
        assertEquals(DailyWarmTip.tipForEpochDay(20_000L), DailyWarmTip.tipForEpochDay(20_000L));
        assertEquals(DailyWarmTip.displayForEpochDay(20_000L),
                DailyWarmTip.PREFIX + DailyWarmTip.tipForEpochDay(20_000L));
    }

    @Test
    public void consecutiveDaysChange() {
        int n = DailyWarmTip.count();
        for (int i = 0; i < n; i++) {
            assertNotEquals("相邻两天的提示不能相同（第 " + i + " 天）",
                    DailyWarmTip.tipForEpochDay(20_000L + i),
                    DailyWarmTip.tipForEpochDay(20_001L + i));
        }
    }

    @Test
    public void fullCycleHasNoDuplicates() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < DailyWarmTip.count(); i++) {
            String tip = DailyWarmTip.tipForEpochDay(i);
            assertTrue("第 " + i + " 条为空", tip != null && !tip.trim().isEmpty());
            assertTrue("文案重复：" + tip, seen.add(tip));
        }
        assertEquals(DailyWarmTip.count(), seen.size());
    }

    @Test
    public void lengthFitsSmallWindow() {
        for (int i = 0; i < DailyWarmTip.count(); i++) {
            String tip = DailyWarmTip.tipForEpochDay(i);
            assertTrue("文案太长会挡住实况画面：" + tip, tip.length() <= 22);
        }
        String today = DailyWarmTip.todayDisplay();
        assertTrue(today.startsWith("温馨提示"));
        assertFalse(today.trim().length() <= DailyWarmTip.PREFIX.length());
    }

    @Test
    public void negativeAndLargeDaysAreSafe() {
        assertTrue(DailyWarmTip.tipForEpochDay(-1L).length() > 0);
        assertTrue(DailyWarmTip.tipForEpochDay(Long.MAX_VALUE).length() > 0);
    }
}
