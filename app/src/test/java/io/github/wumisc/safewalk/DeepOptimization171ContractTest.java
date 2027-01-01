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

/**
 * 171 全量深度优化的契约测试。
 *
 * 锁的是这次审计发现的具体缺陷：
 * ① 外部配置备份不得带出急救卡/联系人/行程等隐私键；
 * ② 急救覆盖层取件回来时若 token 已退场，不得再把覆盖层弹回来；
 * ③ 行程结束提醒开关切换后，通知监听服务要实时启停定位；
 * ④ 待传诊断日志补传也要遵守 10 分钟冷却并记录成功时间；
 * ⑤ AED 页面销毁时摘掉未完成的一次性定位监听；
 * ⑥ 智能提醒页退后台要停定位、回来要恢复，禁用后旧定位回调不得再改模式；
 * ⑦ 行走模式页退后台要反注册预览诊断广播接收器；
 * ⑧ 网络请求结束要断开连接，避免非 200 响应占着 socket。
 */
public class DeepOptimization171ContractTest {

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

    private static String slice(String src, String from, String to) {
        int a = src.indexOf(from);
        assertTrue("缺少起点标记: " + from, a >= 0);
        int b = src.indexOf(to, a + from.length());
        assertTrue("缺少终点标记: " + to, b > a);
        return src.substring(a, b);
    }

    @Test
    public void configBackupNeverMirrorsPrivatePrefs() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/ConfigBackup.kt");
        assertTrue("备份文件必须走安全键白名单判定", src.contains("isBackupKeyAllowed"));
        assertTrue("写备份时必须过滤非白名单键",
                src.contains("if (!isBackupKeyAllowed(k)) return@forEach"));
        assertTrue("从旧备份恢复时也必须过滤隐私键",
                src.contains("if (isBackupKeyAllowed(k))"));
        assertTrue("已有旧备份里的隐私键要能被就地清理", src.contains("scrubUnsafeBackup"));

        // 行为层：医疗/联系人/位置/行程/运行态键一律不得落外部备份；
        // 普通用户设置仍可备份，不能因为加固把配置恢复一起阉割。
        assertFalse(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.emerName));
        assertFalse(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.emerBlood));
        assertFalse(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.emerContactPhone));
        assertFalse(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.logUploadConsented));
        assertFalse(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.railTicketTrain));
        assertFalse(ConfigBackup.isBackupKeyAllowed("arriveSeenPlaces"));
        assertFalse(ConfigBackup.isBackupKeyAllowed("journeyEndLastTs"));
        assertFalse(ConfigBackup.isBackupKeyAllowed("torchManualOffTs"));
        assertTrue(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.enableRearCamera));
        assertTrue(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.journeyEndReport));
        assertTrue(ConfigBackup.isBackupKeyAllowed(SafeWalkPrefKey.hideLauncherIcon));
    }

    @Test
    public void displayClientDropsStaleTokenAfterHide() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/DisplayClient.kt");
        assertTrue("必须有 currentToken 判定函数", src.contains("fun isCurrentToken("));
        assertTrue("取件回调上主线程后必须先确认 token 仍有效再渲染",
                src.contains("if (!isCurrentToken(token, currentToken)) return@post"));
    }

    @Test
    public void arrivalServiceFollowsJourneyToggle() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/ArrivalSignalService.kt");
        assertTrue("要监听行程结束开关变化",
                src.contains("registerOnSharedPreferenceChangeListener"));
        assertTrue("服务销毁要反注册偏好监听",
                src.contains("unregisterOnSharedPreferenceChangeListener"));
        assertTrue("监听必须只认 journeyEndReport 键", src.contains("journeyEndReport"));
    }

    @Test
    public void diagPendingFlushRespectsCooldown() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/DiagUploader.kt");
        String flush = slice(src, "fun flushPendingAsync", "private fun saveLastCode");
        assertTrue("补传前必须过 10 分钟冷却闸",
                flush.contains("UploadCooldown.shouldAllow"));
        assertTrue("补传成功也要记录成功时间，不能绕过冷却",
                flush.contains("putLong(KEY_LAST_OK_TS"));
    }

    @Test
    public void aedGuideRemovesPendingLocationOnDestroy() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/AedGuideActivity.kt");
        assertTrue("必须持有未完成定位监听以便取消", src.contains("cancelPendingFix()"));
        assertTrue("移除时用 removeUpdates 摘监听", src.contains("removeUpdates"));
        String destroy = slice(src, "override fun onDestroy()", "super.onDestroy()");
        assertTrue("页面销毁时必须取消挂起的一次性定位", destroy.contains("cancelPendingFix()"));
    }

    @Test
    public void smartReminderStopsLocationInBackgroundAndIgnoresStaleVotes() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/SmartReminderActivity.java");
        String stop = slice(src, "protected void onStop()", "protected void onDestroy()");
        assertTrue("退后台必须停止自动定位", stop.contains("stopAutoLocate()"));
        String start = slice(src, "protected void onStart()", "protected void onResume()");
        assertTrue("回到页面要恢复自动定位", start.contains("beginLocation()"));
        String vote = slice(src, "private void applyLocationVote(", "private void applyAutoMode(");
        assertTrue("关闭自动识别后旧定位回调不得再改出行模式",
                vote.contains("swAutoMode") && vote.contains("isChecked()"));
    }

    @Test
    public void walkModeUnregistersPreviewReceiverWhenStopped() throws IOException {
        String src = read("src/main/java/io/github/wumisc/safewalk/WalkModeActivity.java");
        int at = src.indexOf("protected void onStop()");
        assertTrue("必须覆写 onStop 释放广播接收器", at > 0);
        String stop = src.substring(at, src.indexOf("protected void onDestroy()", at));
        assertTrue("退后台就反注册，不能等到 onDestroy",
                stop.contains("unregisterReceiver(previewStageReceiver)"));
    }

    @Test
    public void httpClientsDisconnectAfterUse() throws IOException {
        String upd = read("src/main/java/io/github/wumisc/safewalk/UpdateChecker.kt");
        String kids = read("src/main/java/io/github/wumisc/safewalk/MissingKidsRepository.kt");
        assertTrue("更新检查的 HttpURLConnection 必须 disconnect",
                upd.contains("c?.disconnect()"));
        assertTrue("寻亲数据下载的 HttpURLConnection 必须 disconnect",
                kids.contains("c?.disconnect()"));
    }
}
