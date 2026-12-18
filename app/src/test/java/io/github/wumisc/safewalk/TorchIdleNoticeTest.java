package io.github.wumisc.safewalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPendingIntent;

/**
 * 【5.8.9】夜间手电筒通知回归。
 *
 * 这条通知近两个版本「看不着了」，原因叠了两层：
 *  ① 5.8.2 一刀切把全部日常通知设成锁屏 SECRET（渠道 + 单条双层），夜间手电
 *     也一起被藏——但它的使用场景恰恰是「夜里锁着屏/放兜里」；
 *  ② 它一直由 SystemUI 里的 Hook 用系统界面的 Context 发出，通知归属
 *     com.android.systemui，会被 ROM 当「系统界面自己发的」压制（5.6.16 只把
 *     久坐/电量/夜间照明迁回应用进程，漏了这一条）。
 *
 * 现在：Hook 只判「该提醒了」，通过带令牌的 ACTION_TORCH_IDLE_NOTIFY 委托
 * TorchActionReceiver 在应用进程发；渠道 SAFEWALK_TORCH_IDLE + 单条都是 PUBLIC。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TorchIdleNoticeTest {

    private Context ctx;
    private NotificationManager nm;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    @Test
    public void torchIdleReminder_isPostedVisibleOnLockScreenWithOffAction() {
        new SafeWalkNotificationManager(ctx).torchIdleReminder();

        Notification n = shadowOf(nm).getNotification(SafeWalkNotificationManager.ID_TORCH_IDLE);
        assertNotNull("夜间手电筒静置提醒没有发出", n);
        assertEquals("通知单条必须锁屏可见", Notification.VISIBILITY_PUBLIC, n.visibility);

        NotificationChannel ch = nm.getNotificationChannel(
                SafeWalkNotificationManager.CHANNEL_TORCH_IDLE);
        assertNotNull("夜间手电筒渠道没有创建", ch);
        assertEquals("渠道必须锁屏可见", Notification.VISIBILITY_PUBLIC, ch.getLockscreenVisibility());
        assertEquals("必须是高重要性渠道（才能弹出来）",
                NotificationManager.IMPORTANCE_HIGH, ch.getImportance());

        assertNotNull("提醒必须带「关闭手电」按钮", n.actions);
        assertTrue(n.actions.length > 0);
        ShadowPendingIntent spi = shadowOf(n.actions[0].actionIntent);
        assertTrue("按钮必须是 Activity 类型", spi.isActivityIntent());
        Intent saved = spi.getSavedIntent();
        assertEquals("按钮必须发 APP_TORCH_OFF",
                io.github.wumisc.safewalk.torch.TorchConstantsKt.ACTION_APP_TORCH_OFF, saved.getAction());
        assertEquals("io.github.wumisc.safewalk.TorchActionActivity",
                saved.getComponent().getClassName());
        assertNotNull("点通知主体必须能打开本应用", n.contentIntent);
    }

    @Test
    public void nightTorchNotice_isVisibleOnLockScreen() {
        new SafeWalkNotificationManager(ctx).nightTorchNotice(true);
        Notification n = shadowOf(nm).getNotification(SafeWalkNotificationManager.ID_TORCH);
        assertNotNull("夜间照明通知没有发出", n);
        assertEquals("夜间照明状态条必须锁屏可见（覆盖 baseBuilder 的 SECRET）",
                Notification.VISIBILITY_PUBLIC, n.visibility);
        NotificationChannel ch = nm.getNotificationChannel(
                SafeWalkNotificationManager.CHANNEL_NIGHT_TORCH);
        assertEquals("夜间照明渠道必须锁屏可见",
                Notification.VISIBILITY_PUBLIC, ch.getLockscreenVisibility());
    }

    @Test
    public void dailyReminders_staySecretOnLockScreen() {
        new SafeWalkNotificationManager(ctx).idReminder();
        Notification n = shadowOf(nm).getNotification(SafeWalkNotificationManager.ID_IDCARD);
        assertNotNull(n);
        assertEquals("日常提醒仍不上锁屏", Notification.VISIBILITY_SECRET, n.visibility);
        NotificationChannel ch = nm.getNotificationChannel(SafeWalkNotificationManager.CHANNEL_ID);
        assertEquals(Notification.VISIBILITY_SECRET, ch.getLockscreenVisibility());
    }

    @Test
    public void hookDelegation_trustedTokenPostsNotification() {
        Intent i = new Intent(TorchActionReceiver.ACTION_TORCH_IDLE_NOTIFY)
                .putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN, SafeWalkPrefKey.BROADCAST_TOKEN);
        new TorchActionReceiver().onReceive(ctx, i);
        assertNotNull("带正确令牌的委托必须发出夜间手电筒提醒",
                shadowOf(nm).getNotification(SafeWalkNotificationManager.ID_TORCH_IDLE));
    }

    @Test
    public void hookDelegation_wrongTokenIsDropped() {
        Intent bad = new Intent(TorchActionReceiver.ACTION_TORCH_IDLE_NOTIFY)
                .putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN, "wrong");
        new TorchActionReceiver().onReceive(ctx, bad);
        assertEquals("令牌不对不得发通知", null,
                shadowOf(nm).getNotification(SafeWalkNotificationManager.ID_TORCH_IDLE));
        new TorchActionReceiver().onReceive(ctx,
                new Intent(TorchActionReceiver.ACTION_TORCH_IDLE_NOTIFY));
        assertEquals("缺令牌不得发通知", null,
                shadowOf(nm).getNotification(SafeWalkNotificationManager.ID_TORCH_IDLE));
    }

    @Test
    public void hookDoesNotPostFromSystemUiContextAnymore() throws Exception {
        String hook = read("app/src/main/java/io/github/wumisc/safewalk/SafeWalkLSPHook.kt");
        String reminder = read("app/src/main/java/io/github/wumisc/safewalk/torch/TorchStaticReminder.kt");
        String manifest = read("app/src/main/AndroidManifest.xml");
        String receiver = read("app/src/main/java/io/github/wumisc/safewalk/TorchActionReceiver.kt");

        assertTrue("Hook 必须把静置提醒委托给应用进程",
                hook.contains("onReminder = { notifyTorchIdleReminder() }"));
        assertTrue("Hook 必须发带令牌的委托广播",
                hook.contains("io.github.wumisc.safewalk.torch.ACTION_TORCH_IDLE_NOTIFY")
                        && hook.contains("putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN"));
        assertTrue("静置提醒器必须优先走 onReminder",
                reminder.contains("if (fn != null) fn() else torchNotificationManager.refreshNotification()"));
        assertTrue("Manifest 必须声明委托 action（服务没跑时也要能拉起应用进程）",
                manifest.contains("io.github.wumisc.safewalk.TORCH_IDLE_NOTIFY"));
        assertTrue("接收器必须调用应用进程的 torchIdleReminder()",
                receiver.contains("torchIdleReminder()"));
    }

    private static String read(String rel) throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get(rel);
        if (!java.nio.file.Files.isRegularFile(p)) {
            p = java.nio.file.Paths.get("..").resolve(rel);
        }
        return new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
    }
}