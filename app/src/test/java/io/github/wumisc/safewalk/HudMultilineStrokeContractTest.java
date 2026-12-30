package io.github.wumisc.safewalk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.Test;

/**
 * 5.8.18：温馨提示多行时，HudTextView 的黑色描边必须按 layout 逐行绘制，
 * 不能把整段文案当单行画在首行基线上（会被窗口裁成「黑色阴影」）。
 */
public class HudMultilineStrokeContractTest {

    @Test
    public void hudStrokeDrawsPerLayoutLine() throws Exception {
        Path path = Paths.get("src/main/java/io/github/wumisc/safewalk/RearCameraOverlay.kt");
        if (!Files.exists(path)) path = Paths.get("app").resolve(path);
        String src = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        int start = src.indexOf("override fun onDraw(canvas: Canvas)");
        assertTrue("找不到 HudTextView.onDraw", start >= 0);
        int end = src.indexOf("private fun buildHudView", start);
        assertTrue("找不到 onDraw 结束位置", end > start);
        String body = src.substring(start, end);
        assertFalse("不得再把整段 text 当单行描边",
                body.contains("canvas.drawText(text.toString()"));
        assertTrue("须读取 layout 实际排版",
                body.contains("val lay = layout"));
        assertTrue("须按 layout.lineCount 逐行画",
                body.contains("lay.lineCount"));
        assertTrue("须使用每行基线 getLineBaseline",
                body.contains("lay.getLineBaseline(i)"));
        assertTrue("须使用每行居中偏移 getLineLeft",
                body.contains("lay.getLineLeft(i)"));
    }
}
