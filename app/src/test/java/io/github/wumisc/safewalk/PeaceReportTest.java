package io.github.wumisc.safewalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * 【5.7.19 报平安】收信人挑选、短信正文、入口契约。
 *
 * 锁三件事：
 * ① 收信人只会是急救卡里标记 primary 的那位，没标记就用第一个有号码的，号码为空不算；
 * ② 正文先结论再细节，位置缺失就整行不写（不留「位置：」空壳），不夹带病史；
 * ③ 功能页有「报平安」一行、确认页与磁贴都在清单里登记了。
 */
public class PeaceReportTest {

    private static String read(String rel) throws IOException {
        List<Path> c = new ArrayList<Path>();
        c.add(Paths.get(rel));
        c.add(Paths.get("app", rel));
        String ud = System.getProperty("user.dir");
        if (ud != null && !ud.isEmpty()) {
            Path cwd = Paths.get(ud);
            c.add(cwd.resolve(rel));
            c.add(cwd.resolve("app").resolve(rel));
            Path p = cwd.getParent();
            if (p != null) {
                c.add(p.resolve("app").resolve(rel));
                c.add(p.resolve(rel));
            }
        }
        for (Path p : c) {
            if (Files.isRegularFile(p) && Files.isReadable(p)) {
                return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            }
        }
        throw new IOException("找不到 " + rel);
    }

    private static EmergencyCard card(EmergencyContact... contacts) {
        return new EmergencyCard(
                "self", "张三", 0, Gender.UNKNOWN, BloodType.A, RhFactor.POSITIVE,
                "家里", "", false, "高血压", "", Arrays.asList(contacts),
                "", false, new PrivacyFlags(), 0L);
    }

    @Test
    public void primaryContactWins() {
        EmergencyCard c = card(
                new EmergencyContact("李四", "13800000004", "朋友", false),
                new EmergencyContact("王五", "13800000003", "母亲", true));
        PeaceReport.Target t = PeaceReport.pickTarget(c);
        assertNotNull(t);
        assertEquals("王五", t.getName());
        assertEquals("13800000003", t.getPhone());
    }

    @Test
    public void fallsBackToFirstWithPhoneAndSkipsBlank() {
        EmergencyCard c = card(
                new EmergencyContact("空号", "", "同事", true),
                new EmergencyContact("赵六", "13900000005", "父亲", false));
        PeaceReport.Target t = PeaceReport.pickTarget(c);
        assertNotNull("号码为空的不能当收信人", t);
        assertEquals("赵六", t.getName());
    }

    @Test
    public void noContactGivesNull() {
        assertNull(PeaceReport.pickTarget(card()));
        assertNull(PeaceReport.pickTarget(card(new EmergencyContact("空号", "  ", "", false))));
    }

    @Test
    public void messageReadsTopDownAndSkipsEmptyLocation() {
        String m = PeaceReport.message("张三", "沈阳市和平区南京街", "41.79000, 123.43000", 1_795_791_400_000L);
        assertTrue("第一句必须是结论", m.startsWith("【报平安】我到了"));
        assertTrue("必须有姓名行", m.contains("\n张三"));
        assertTrue("必须有时间行", m.contains("\n时间："));
        assertTrue("地址与坐标都要带上", m.contains("位置：沈阳市和平区南京街（41.79000, 123.43000）"));
        assertFalse("不许夹带病史 / 血型", m.contains("高血压") || m.contains("A型"));

        String onlyCoord = PeaceReport.message("", "", "41.79000, 123.43000", 1_795_791_400_000L);
        assertTrue("只有坐标时仍写位置", onlyCoord.contains("位置：41.79000, 123.43000"));

        String nothing = PeaceReport.message("", "", "", 1_795_791_400_000L);
        assertFalse("什么都没有就不写空壳位置行", nothing.contains("位置："));
    }

    @Test
    public void addressIsTidiedAndTruncated() {
        assertEquals("沈阳市和平区", PeaceReport.tidyAddress("  沈阳市,和平区 ， "));
        assertEquals("", PeaceReport.tidyAddress(null));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 60; i++) sb.append('街');
        String t = PeaceReport.tidyAddress(sb.toString());
        assertTrue("过长要截断", t.length() <= PeaceReport.MAX_ADDRESS_CHARS + 1);
        assertTrue("截断要有省略号", t.endsWith("…"));
    }

    @Test
    public void featuresPageHasPeaceRow() throws IOException {
        String s = read("src/main/res/layout/activity_main.xml");
        int features = s.indexOf("page_features");
        int about = s.indexOf("==================== 关于");
        assertTrue(features > 0 && about > features);
        String page = s.substring(features, about);
        assertTrue("功能页必须有「报平安」入口", page.contains("tile_peace"));
        assertTrue("入口必须有副标题", page.contains("tile_peace_status"));
        assertTrue("入口文案必须写清楚", page.contains("报平安"));
    }

    @Test
    public void activityAndTileAreRegistered() throws IOException {
        String m = read("src/main/AndroidManifest.xml");
        assertTrue("确认页必须登记", m.contains(".PeaceReportActivity"));
        assertTrue("确认页不对外开放", m.contains("android:name=\".PeaceReportActivity\"\n            android:exported=\"false\"")
                || m.contains(".PeaceReportActivity") && m.contains("android:exported=\"false\""));
        assertTrue("磁贴必须登记", m.contains(".PeaceTileService"));
        assertTrue("磁贴图标必须存在", m.contains("@drawable/ic_qs_peace"));
        assertTrue("磁贴必须有 BIND_QUICK_SETTINGS_TILE 权限",
                m.contains("BIND_QUICK_SETTINGS_TILE"));
    }

    @Test
    public void tileOpensConfirmPageInsteadOfSendingDirectly() throws IOException {
        String tile = read("src/main/java/io/github/wumisc/safewalk/PeaceTileService.kt");
        assertTrue("磁贴只能拉起确认页", tile.contains("PeaceReportActivity"));
        assertFalse("磁贴不许自己发短信", tile.contains("SmsManager"));
        assertTrue("锁屏要先解锁再拉起", tile.contains("unlockAndRun"));
        String checker = read("src/main/java/io/github/wumisc/safewalk/PeaceReport.kt");
        assertTrue("没短信权限要退到短信应用", checker.contains("ACTION_SENDTO"));
        assertTrue("授权后直接发", checker.contains("sendTextMessage"));
    }

    @Test
    public void headDownTiltAllowsHeldReading() throws IOException {
        String p = read("src/main/java/io/github/wumisc/safewalk/HeadDownPolicy.kt");
        assertTrue("低头判据放到 60°（45° 会把最常见的握持姿势挡在门外）",
                p.contains("DEFAULT_TILT_MAX_DEG = 60f"));
    }
}
