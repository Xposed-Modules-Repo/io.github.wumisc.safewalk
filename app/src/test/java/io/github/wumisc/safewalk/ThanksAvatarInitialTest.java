package io.github.wumisc.safewalk;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.lang.reflect.Method;

/**
 * 感谢名单头像首字兜底。
 *
 * 名单里有打码名（"*骞"、"*宜"），若取第一个字符会把整列头像都变成 "*"，
 * 这里锁住「跳过非文字前缀，取第一个真正可见的字」。
 */
public class ThanksAvatarInitialTest {

    private static String initial(String name) throws Exception {
        Method m = ThanksActivity.class.getDeclaredMethod("initialOf", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, name);
    }

    @Test
    public void maskedNamesSkipLeadingStar() throws Exception {
        assertEquals("骞", initial("*骞"));
        assertEquals("宜", initial("*宜"));
    }

    @Test
    public void plainNamesKeepFirstChar() throws Exception {
        assertEquals("酷", initial("酷安"));
        assertEquals("不", initial("不羁"));
    }

    @Test
    public void trimsAndHandlesSeparators() throws Exception {
        assertEquals("骞", initial(" * · 骞"));
        assertEquals("A", initial("alice"));
    }

    @Test
    public void emptyOrSymbolOnlyFallsBack() throws Exception {
        assertEquals("?", initial(""));
        assertEquals("?", initial("   "));
        assertEquals("?", initial("*"));
        assertEquals("?", initial(null));
    }

    @Test
    public void surrogatesAreNotTruncated() throws Exception {
        // 代理对必须整段拷贝，不能只取高位字符
        String s = initial("𠮷野");
        assertEquals(1, s.codePointCount(0, s.length()));
        assertEquals("𠮷", s);
    }
}