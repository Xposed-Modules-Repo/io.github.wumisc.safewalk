package io.github.wumisc.safewalk;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * SafeWalk 配置界面（一级页面）。
 *
 * 磁贴只保留入口：总开关 / 智能提醒 / 行走模式 / 急救卡，外加两个预留空位。
 * 具体的 5 项提醒开关收进 {@link SmartReminderActivity}，
 * 行走模式等行走参数收进 {@link WalkModeActivity}。
 */
public final class MainActivity extends androidx.activity.ComponentActivity {

    // ========== 磁贴状态 ==========
    private TextView tileEnableStatus, tileSmartStatus, tileWalkStatus;
    /** 功能页总开关行尾部那颗开关：纯显示，不接收点击（点击范围是整行）。 */
    private android.widget.Switch swEnableTile;

    // ========== 【状态概览条】与「急救卡」合并成一行：左边状态两行字，右边尾部进二级菜单 ==========
    /** 置顶条的两份实例（首页、关于页各一条）。同一个布局被 include 两次，id 会重复，
     *  所以这里自己收集引用，刷新时逐份同步，而不是 findViewById 拿第一个就完事。 */
    private final java.util.List<View> pinBars = new java.util.ArrayList<>();
    private View tileSmartRow;

    /** 独立模式下追加在「智能提醒」摘要末尾的说明；刷新前先剥掉，避免重复叠加。 */
    private static final String SMART_STANDALONE_SUFFIX = " · 独立模式不可用";

    // ========== 开关状态（用于汇总显示） ==========
    private boolean swEnable, swBattery, swId, swSit, swSocial, swNightTorch, swRearCam;

    // ========== 页面导航 ==========
    private View pageSettings, pageFeatures, pageAbout;
    private androidx.compose.ui.platform.ComposeView composeNav;
    /** 当前页：0 首页 / 1 功能 / 2 关于。原来是 boolean（只有首页/关于两页），加「功能」页后改成序号。 */
    private int pageIndex = 0;
    private boolean viewsReady = false;

    // ========== 滑动手势 ==========
    private float downX, downY;
    /** 【手势导航联动模块】本次滑动是否已判定为「水平为主」（避免竖向滚动误触发导航栏跟手） */
    private boolean swipeTracking = false;
    /** 水平滑动判定的最小位移，避免点击/轻微抖动也让导航栏抽动 */
    private static final float SWIPE_SLOP = 24f;

    /** 升级后的「重启系统界面」提示是否正在显示，防止旋转屏等重建时叠两个框 */
    private boolean restartPromptShowing = false;

    // ========== 【5.5.0 隐私】桌面图标隐藏 / 最近任务隐藏 ==========
    private boolean hideLauncherIcon;
    private boolean hideFromRecentTasks;
    private TextView tvHideLauncherState, tvHideRecentState;

    // ========== 诊断日志上报 ==========

    // ========== 【系统 UI 适配 · 首页入口】 ==========
    // 4.3 起取代原来的「HyperOS 版本适配」三芯片。旧版让用户选 HyperOS 3 / 4，
    // 但三个策略函数（前台服务 / 手电 / 悬浮窗）都是运行时降级链，版本号根本没被读过；
    // 真正影响行为的是「哪一家 UI」——它决定自启动页跳哪儿、引导文案怎么写、
    // 用哪张相机包名表。档位从 3 个变成 7 个（自动 + 五家厂商 + 原生），但只占两行：
    // 一行注明，一行选择。
    private TextView tvRomCaption;
    private TextView[] romChips;

    /**
     * 芯片对应的配置值，下标与 {@link #romChips}、布局里的 chip_rom_* 一一对应。
     *
     * 抽成常量而不是在绑定与刷新两处各写一遍：两处漏改一处，就会变成
     * 「点了华为、高亮小米」这种不报错但明显不对的状态。
     *
     * 【5.2.0】加三星后共 9 个芯片，布局从「两行四列」改成「三行三列」。
     * 顺序按页面从上到下、从左到右排列，与 layout 里的摆放严格一致：
     *   自动 / 小米 / 三星
     *   荣耀 / OPPO / vivo
     *   华为 / 魅族 / 原生
     */
    private static final String[] ROM_CHIP_KEYS = {
            RomSettings.OVERRIDE_AUTO,
            RomId.HYPEROS.name(),
            RomId.ONEUI.name(),
            RomId.MAGICOS.name(),
            RomId.COLOROS.name(),
            RomId.ORIGINOS.name(),
            RomId.HARMONYOS.name(),
            RomId.FLYME.name(),
            RomId.AOSP.name()
    };
    /** 当前生效的生态（自动识别或用户手选的结果），用于刷新高亮与文案。 */
    private RomId romId = RomId.AOSP;

    // 状态文字配色（开=绿，关=灰）。取值必须在 onCreate 里从资源读，
    // 原来写死成常量，深色模式下这两个颜色对比度不足。
    private int COLOR_ON;
    private int COLOR_OFF;
    /** 【状态概览】「有问题」那一档的红色，用急救卡的告警红，保证同一套语义同一种颜色 */
    private int COLOR_RED;


    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        // 状态色取自资源：深浅色各有一套值
        COLOR_ON = getColor(R.color.accent_green);
        COLOR_OFF = getColor(R.color.text_hint);
        COLOR_RED = getColor(R.color.seal_red);
        // App 进程日志出口：与 SystemUI 进程的 Hook 日志写同一套规则，
        // 优先 /storage/emulated/0/Android/Travel safely/，写不进自动降级
        DiagLog.init(getApplicationContext());
        // 【5.7.24-lx103】上次上传失败时把整包排了队，进 App 顺手补传一次：
        // 后台线程、不弹提示、不阻塞首屏；没同意上传或没有待传包时是空操作。
        DiagUploader.flushPendingAsync(getApplicationContext());
        // 【配置防丢】数据被清 / 重装后，先从外部备份恢复行走模式等设置，
        // 必须放在 initUI() 读配置之前，否则首页会先按默认值渲染一遍。
        ConfigBackup.restoreIfNeeded(getApplicationContext());
        // 【诊断】进入首页打印一次环境快照（厂商/型号/SDK/prop/识别结论）。
        // 4.3 起首页不再有「HyperOS 版本适配」UI，这段只为现场排查留证据 —— 用户报
        // 「首页写的是 XX 但我这明明是 YY」时，不用连 logcat 就能对上号。
        HyperOsCompat.logEnvironment();
        // 【到达提醒】证件 / 到场提示按「到达某类场所」触发：进首页就按开关同步定位监控，
        // 这样即使行走模式没开（服务未起）也能正常提醒。两个开关都关时不注册，
        // 避免用户关掉功能后定位仍在后台跑（5.7.24-lx106）。sync 幂等。
        PlaceArrivalMonitor.sync(getApplicationContext());

        // 界面先建起来，权限再异步申请。
        // 之前缺权限直接 return，用户看到的是一整页空白磁贴，像是「App 坏了」。
        initUI();
        // 【5.5.0 隐私】校准桌面图标 alias：偏好与系统实际状态可能不一致（用户曾在系统设置里
        // 手动改过组件启用状态），这里以偏好为准恢复，避免「隐藏后图标还在 / 恢复后图标还是没了」。
        calibrateLauncherIcon();
        // 把 SystemUI 进程（Hook）里攒的日志要过来，和本进程的写进同一个 diag.log：
        // 步态判定、手电、车祸检测都跑在那个进程，只看 App 侧日志等于没看
        requestHookLog();

        // 【模块4 初始化批量权限申请】首次安装 → 集中引导页一次性申请全部权限
        // （运行时权限 + 悬浮窗 + 相机/闪光灯 + 后台/电池优化 + 自启动 + 无障碍 + ROOT 探测），
        // 并附每项用途说明。为避免与下面零散的权限框、日志目录框叠在一起，
        // 首次启动只走引导页，把旧的分散申请整个让位给它。
        final boolean firstRun = PermissionOnboardingActivity.shouldShow(this);
        if (firstRun) {
            DiagLog.init(getApplicationContext());
            DiagLog.log("[PERM] 首次启动，拉起批量权限引导页（旧分散权限申请本次跳过）");
            // 延后到首页渲染完成后再跳，避免和 initUI 抢窗口、出现白屏闪一下
            getWindow().getDecorView().postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                try {
                    PermissionOnboardingActivity.start(this);
                } catch (Throwable t) {
                    // 引导页万一拉不起来，不能让用户卡在「什么权限都没申请」的状态，
                    // 回退到旧的分散申请，保证至少关键运行时权限会被请求。
                    DiagLog.log("[PERM:SYSTEM] 引导页启动失败，回退分散申请: " + t.getMessage());
                    if (!hasAllPermissions()) requestNeededPermissions();
                }
            }, 900);
        } else {
            // 非首次：沿用原来的零散补漏逻辑（用户后来关了某个权限时兜底），
            // 延后弹是避免引导框和系统权限框同时出现会叠在一起，用户只会全点掉。
            getWindow().getDecorView().postDelayed(this::maybeGuideLogDir, 1500);
            if (!hasAllPermissions()) requestNeededPermissions();
        }
    }

    /**
     * 检测到「装的比跑的新」时，提示重启系统界面（5.3.2）。
     *
     * 为什么必须有这一步：模块代码是在 SystemUI 进程启动时注入的，覆盖安装只会
     * 换掉磁盘上的 APK，那个进程里仍然是旧类。表现就是「更新日志写了修 A，
     * 装上以后 A 一点没变」——真机上已经发生过两次（5.3.0 的方向代码、
     * 5.3.1 的姿态代码，日志里连一条新增诊断都没有）。
     *
     * 首次安装与每次覆盖升级都要提示：ackedVersionCode 为 0 即从未确认过（首次安装），
     * 此时 SystemUI 里还没有本模块的代码，不重启等于所有功能都不生效 ——
     * 这是用户明确要求「首次打开必须通知」的那一步，不能省。
     */
    private void maybePromptRestartForUpdate() {
        if (isFinishing() || isDestroyed()) return;
        final int installed = BuildConfig.VERSION_CODE;
        final long installStamp = InstallFingerprint.stamp(this);
        final long apkSize = InstallFingerprint.apkSize(this);
        final SharedPreferences sp;
        final int acked;
        final long handled;
        final long prompted;
        final long promptedSize;
        final boolean replacedPending;
        final int runningVersion;
        final long runningStamp;
        final long runningSize;
        try {
            sp = getSharedPreferences(RestartReminderPolicy.SP_ONEOFF, MODE_PRIVATE);
            acked = sp.getInt(RestartReminderPolicy.KEY_ACK_VERSION, 0);
            handled = sp.getLong(RestartReminderPolicy.KEY_INSTALL_STAMP, 0L);
            prompted = sp.getLong(RestartReminderPolicy.KEY_PROMPTED_STAMP, 0L);
            promptedSize = sp.getLong(RestartReminderPolicy.KEY_PROMPTED_SIZE, 0L);
            replacedPending = sp.getBoolean(RestartReminderPolicy.KEY_REPLACED_PENDING, false);
            runningVersion = sp.getInt(RestartReminderPolicy.KEY_RUNNING_VERSION, 0);
            runningStamp = sp.getLong(RestartReminderPolicy.KEY_RUNNING_STAMP, 0L);
            runningSize = sp.getLong(RestartReminderPolicy.KEY_RUNNING_SIZE, 0L);
        } catch (Throwable t) {
            return;
        }
        /*
         * 【独立模式不弹重启】重启系统界面只有在「SystemUI 里真会注入本模块」时才有意义。
         * 纯独立模式（没装 LSPosed / KernelSU 之类入口，也从没收到过钩子心跳）重启只是白等
         * 一次黑屏，还会让人以为「重启了还是没变化，是不是坏了」。这种情况首页那行状态条
         * 已经写着「独立模式（无框架）」，不需要再多一个弹窗。
         * 判据见 RuntimeStatusPolicy.allowsRestartPrompt：心跳来过或装了管理器就照常提示。
         */
        try {
            if (!RuntimeStatusPolicy.allowsRestartPrompt(
                    HookStatusStore.everSeen(this), FrameworkProbe.anyManagerInstalled(this))) {
                DiagLog.log("[PERM] 独立模式（无框架入口、无心跳），跳过重启提示");
                return;
            }
        } catch (Throwable ignored) {
        }
        // 【热重载对齐】Hook 已经初始化到当前版本，且 ready 标记属于这一次安装：
        // 模块确实在跑新代码，绝不能再弹「磁盘上新版、进程里旧版」的重启提示。
        // ready 标记由 KeepAliveReceiver 收到 MODULE_READY 后落盘；热重载失败时
        // 根本不会出现这个标记，下面的正常判断继续兜底。
        if (RestartReminderPolicy.moduleReadyForInstall(
                installed, runningVersion, installStamp, runningStamp, apkSize, runningSize)) {
            try {
                sp.edit()
                        .putInt(RestartReminderPolicy.KEY_ACK_VERSION, installed)
                        .putLong(RestartReminderPolicy.KEY_INSTALL_STAMP, installStamp)
                        .putLong(RestartReminderPolicy.KEY_INSTALL_SIZE, apkSize)
                        .putBoolean(RestartReminderPolicy.KEY_REPLACED_PENDING, false)
                        .apply();
            } catch (Throwable ignored) {
            }
            DiagLog.log("[PERM] Hook 已运行当前版本 v" + runningVersion
                    + "（readyStamp=" + runningStamp + "），跳过重启提示");
            return;
        }
        // acked == 0 表示首次安装（从未确认过）——必须同样提示：
        // 刚装完 SystemUI 里没有本模块代码，不重启就点开关「毫无反应」。
        // 以前这里为了「不重复打扰」直接 return，把首次安装这条路漏掉了。
        //
        // installStampChanged 补上「同版本覆盖安装」：versionCode 没变、只是重装了一遍
        // （换签名重刷 / adb install -r / 手动再装一次同一包），SystemUI 里仍是旧代码，
        // 只看 versionCode 会判定「已确认过」而一声不吭。
        // replacedPending 是第三条独立证据：由 MY_PACKAGE_REPLACED 广播写入
        // （见 KeepAliveReceiver），即便某些 ROM 的 lastUpdateTime 不刷新，覆盖安装也照样弹。
        //
        // apkChanged 是第四条、也是最硬的一条：只比 APK 字节数。同版本重装一个内容
        // 不同的包（本项目的常态：版本号不动、只改代码再打一次），时间戳可能被 ROM
        // 复用，但大小换了就一定判定为「新安装事件」。
        final boolean apkChanged = InstallFingerprint.changed(apkSize,
                sp.getLong(RestartReminderPolicy.KEY_INSTALL_SIZE, 0L));
        final boolean need = RestartReminderPolicy.shouldPrompt(installed, acked)
                || RestartReminderPolicy.installStampChanged(installStamp, handled)
                || apkChanged
                || replacedPending;
        if (!need) return;
        // 同一次安装事件只弹一次：点「稍后再说」后回前台不再反复骚扰。
        // 但覆盖安装标记优先：那次安装如果没提示过（stamp 被 ROM 复用了同一个），
        // 也必须补弹一次，否则标记会永远挂着、永远不提示。
        if (!replacedPending && RestartReminderPolicy.alreadyPrompted(installStamp, prompted)
                && !InstallFingerprint.changed(apkSize, promptedSize)) {
            return;
        }
        final boolean firstInstall = RestartReminderPolicy.isFirstInstall(acked);
        if (restartPromptShowing) return;
        restartPromptShowing = true;
        try {
            sp.edit().putLong(RestartReminderPolicy.KEY_PROMPTED_STAMP, installStamp)
                    .putLong(RestartReminderPolicy.KEY_PROMPTED_SIZE, apkSize)
                    .putBoolean(RestartReminderPolicy.KEY_REPLACED_PENDING, false)
                    .apply();
        } catch (Throwable ignored) {
        }
        DiagLog.log("[PERM] 首页检测到需重启：" + RestartReminderPolicy.describe(installed, acked)
                + " 安装时间戳=" + installStamp + " apk=" + apkSize + "B 换包=" + apkChanged);

        try {
            new AlertDialog.Builder(this)
                    .setTitle(RestartReminderPolicy.title(firstInstall))
                    .setMessage(RestartReminderPolicy.bodyNeutral(firstInstall))
                    .setPositiveButton(RestartReminderPolicy.actionText(),
                            (d, w) -> restartSystemUiFromMain())
                    .setNegativeButton(RestartReminderPolicy.laterText(), null)
                    .setOnDismissListener(d -> restartPromptShowing = false)
                    .show();
        } catch (Throwable t) {
            restartPromptShowing = false;
            DiagLog.log("[PERM:SYSTEM] 重启提示弹窗失败: " + t.getMessage());
        }
    }

    /**
     * 当前这次安装的时间戳（毫秒），作「新安装事件」的指纹。
     *
     * 同版本覆盖安装时 versionCode 不变，只有这个值会刷新；取不到时返回 0，
     * 判定退回 versionCode 那一条，不会误判成「永远需要提示」。
     * 具体取值见 [InstallFingerprint]：lastUpdateTime 与 APK 落盘时间取较大者，
     * 避开部分 ROM 覆盖安装不刷新 lastUpdateTime 的坑。
     */
    private long currentInstallStamp() {
        return InstallFingerprint.stamp(this);
    }

    /**
     * 首页里的「重启系统界面」。
     *
     * 成功后记下 versionCode 与本次安装时间戳 —— 下次再启动时
     * [maybePromptRestartForUpdate] 就不会再问，直到下一次安装（升级或重装）发生。
     */
    private void restartSystemUiFromMain() {
        DiagLog.log("[PERM] 首页：用户点击「重启系统界面」v" + BuildConfig.VERSION_CODE);
        final long installStamp = currentInstallStamp();
        final long apkSize = InstallFingerprint.apkSize(this);
        SystemUiRestarter.restart(this, (ok, viaRoot) -> {
            if (isFinishing() || isDestroyed()) return;
            if (ok) {
                try {
                    getSharedPreferences(RestartReminderPolicy.SP_ONEOFF, MODE_PRIVATE)
                            .edit()
                            .putInt(RestartReminderPolicy.KEY_ACK_VERSION, BuildConfig.VERSION_CODE)
                            .putLong(RestartReminderPolicy.KEY_INSTALL_STAMP, installStamp)
                            .putLong(RestartReminderPolicy.KEY_INSTALL_SIZE, apkSize)
                            .commit();
                } catch (Throwable ignored) {
                }
                Toast.makeText(this, RestartReminderPolicy.successText(viaRoot),
                        Toast.LENGTH_LONG).show();
            } else {
                DiagLog.log("[PERM] 首页重启失败：两条通道都没通");
                new AlertDialog.Builder(this)
                        .setTitle("重启失败")
                        .setMessage(RestartReminderPolicy.failureText())
                        .setPositiveButton("知道了", null)
                        .show();
            }
        });
    }

    /**
     * 向 SystemUI 里的 Hook 索要最近日志。
     *
     * 一次性动作：Hook 回传后会由 [LogBridgeReceiver] 追加到本应用的 diag.log。
     * Hook 没激活（LSPosed 没勾作用域）时不会有任何回包，这本身也是一条有效信息。
     */
    private void requestHookLog() {
        try {
            Intent i = new Intent(DiagLog.ACTION_REQUEST_LOG);
            i.setPackage("com.android.systemui");
            i.putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN, SafeWalkPrefKey.BROADCAST_TOKEN);
            sendBroadcast(i);
            DiagLog.log("[ui] 已请求系统界面日志；本应用日志目录=" + DiagLog.status());
        } catch (Throwable t) {
            DiagLog.log("[ui] 请求系统界面日志失败: " + t.getMessage());
        }
    }

    /**
     * 引导授予「所有文件访问」权限。
     *
     * Android 11 起，没有这个权限就写不进 /storage/emulated/0/Android/Travel safely/，
     * 日志只会落到应用专属目录 —— 用户按这个路径去找，永远是空的。
     * 只在第一次提示，拒绝之后可在关于页「权限与无障碍」引导页重新开启。
     */
    private void maybeGuideLogDir() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return;
        if (DiagLog.hasAllFilesAccess(this)) return;
        SharedPreferences g = getSharedPreferences("safewalk", MODE_PRIVATE);
        if (g.getBoolean("log_dir_guided", false)) return;
        g.edit().putBoolean("log_dir_guided", true).apply();

        new AlertDialog.Builder(this)
                .setTitle("让日志落到你能找到的地方")
                .setMessage("你要求的日志路径是：\n/storage/emulated/0/Android/Travel safely/\n\n"
                        + "Android 11 起，应用不能直接在 Android/ 下建目录，"
                        + "必须授予「所有文件访问」权限才能写进去。\n\n"
                        + "不授权也能用，只是日志会落到应用专属目录（文件管理器多半进不去），"
                        + "排查问题时只能靠 adb logcat -s SafeWalk。")
                .setPositiveButton("去授权", (d, w) -> openAllFilesAccessSettings())
                .setNegativeButton("以后再说", null)
                .show();
    }

    private void openAllFilesAccessSettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable t2) {
                Toast.makeText(this, "跳转失败，请到系统设置里手动开启「所有文件访问」", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ========== 权限 ==========

    /**
     * 按系统版本组装需要的运行时权限。
     * POST_NOTIFICATIONS 是 API 33 才引入的，在 Android 11/12 上申请它会一直返回 DENIED，
     * 导致首页永远进不去（低级但致命的死循环）。
     *
     * 注意这里**不含 CAMERA**：首页和智能提醒页都不需要相机，
     * 行走模式的相机权限改到 WalkModeActivity 打开开关时按需申请。
     * 所以「打开软件弹相机授权」这个行为已经没有了。
     */
    private String[] neededPermissions() {
        java.util.List<String> list = new java.util.ArrayList<>();
        list.add(android.Manifest.permission.ACTIVITY_RECOGNITION);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            list.add(android.Manifest.permission.POST_NOTIFICATIONS);
        }
        return list.toArray(new String[0]);
    }

    private boolean hasAllPermissions() {
        for (String p : neededPermissions()) {
            if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                return false;
        }
        return true;
    }

    private void requestNeededPermissions() {
        try {
            java.util.List<String> need = new java.util.ArrayList<>();
            for (String p : neededPermissions()) {
                if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    need.add(p);
            }
            if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 100);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] res) {
        super.onRequestPermissionsResult(req, p, res);
        if (req == 100) {
            if (hasAllPermissions()) {
                loadConfig();
            } else new AlertDialog.Builder(this)
                    .setTitle("权限未授予")
                    .setMessage("需要身体活动和通知权限才能工作。")
                    .setPositiveButton("去设置", (d, w) -> {
                        Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        i.setData(android.net.Uri.parse("package:" + getPackageName()));
                        startActivity(i); finish();
                    })
                    .setNegativeButton("退出", (d, w) -> finish())
                    .show();
        }
    }

    // ========== 初始化 ==========

    private void initUI() {
        bindViews();
        loadConfig();
        viewsReady = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从智能提醒/行走模式二级页返回时，重新同步磁贴状态
        if (viewsReady) {
            // 用户可能刚去系统设置授予了「所有文件访问」，这里重新探一次，
            // 能写用户目录就立刻切过去（否则日志还在那个找不到的降级目录里）
            DiagLog.init(getApplicationContext());
            loadConfig();
            // 引导弹窗放到权限都拿到之后，避免和系统权限框叠在一起
            if (hasAllPermissions()) checkFirstLaunch();
            refreshStatusOverview();
            refreshPeaceTile();
        }
        // 【首次安装也提示】重启系统界面这条必须每次进首页都判一次：
        // 首次装完 SystemUI 里没有本模块代码，不重启等于所有开关都点不动；
        // 覆盖升级同理会继续跑旧类。用户确认重启后写入 ackedVersionCode，
        // 之后 shouldPrompt 自然返回 false，不会反复打扰。
        // 【5.8.6】标题下的轮播文案：回到首页从头播，别接着上次那句。
        startHomeTicker();
        // 放在 onResume 而不是只在 onCreate：从首次引导页返回时也要能弹出来。
        // 【热重载对齐】给 Hook 留出 init 的时间：libxposed API 102 热重载后
        // 新一代要等 2 秒再初始化，成功后才会发 MODULE_READY。以前 1.5 秒就判，
        // 会在热重载刚完成时抢先弹「还要重启」，正好和真实状态相反。
        // 4 秒后再判断；若 ready 标记已到，会直接跳过。
        getWindow().getDecorView().postDelayed(this::maybePromptRestartForUpdate, 4000);
    }

    /**
     * 【5.8.6】首页标题下那行动态文字。
     *
     * 必须跟着 Activity 生命周期走：onResume 从第一条重新开始，onPause 立刻停掉定时器 ——
     * 首页是常开页面，留一个每 5 秒的 Handler 任务没有任何收益，只会白白唤醒 CPU。
     */
    private HomeTicker homeTicker;

    @Override
    protected void onPause() {
        super.onPause();
        // 页面看不见就停：这是首页，用户一天可能进出十几次，定时器必须随手关掉。
        if (homeTicker != null) homeTicker.stop();
    }

    /**
     * 启动标题下的轮播。文案在 {@code strings.xml#home_ticker_lines}，第一条就是
     * 「不需要 Root、不用装框架也能用」——这是要告诉所有新用户的事，必须第一句出现，
     * 不能排在分享那条后面。
     */
    private void startHomeTicker() {
        android.widget.TextView ticker = findViewById(R.id.tv_home_ticker);
        if (ticker == null) return;
        String[] lines = getResources().getStringArray(R.array.home_ticker_lines);
        if (homeTicker == null) {
            homeTicker = new HomeTicker(ticker, lines,
                    HomeTicker.DEFAULT_INTERVAL_MS,
                    HomeTicker.animationsAllowed(getContentResolver()));
        }
        ticker.setContentDescription(HomeTicker.accessibilitySummary(lines));
        homeTicker.start();
    }

    private SharedPreferences xsp() {
        return getSharedPreferences("safewalk_xsp", MODE_PRIVATE);
    }

    private void bindViews() {
        // 磁贴状态文本
        bindPinBar(R.id.pin_home);
        bindPinBar(R.id.pin_about);
        tileSmartRow = findViewById(R.id.tile_smart);

        tileEnableStatus = findViewById(R.id.tile_enable_status);
        swEnableTile = findViewById(R.id.sw_enable_tile);
        tileSmartStatus = findViewById(R.id.tile_smart_status);
        tileWalkStatus = findViewById(R.id.tile_walk_status);

        // 磁贴入口
        findViewById(R.id.tile_enable).setOnClickListener(v -> toggleEnable());
        findViewById(R.id.tile_smart).setOnClickListener(v ->
                startActivity(new Intent(this, SmartReminderActivity.class)));
        findViewById(R.id.tile_walk).setOnClickListener(v ->
                startActivity(new Intent(this, WalkModeActivity.class)));
        findViewById(R.id.tile_emergency).setOnClickListener(v ->
                startActivity(new Intent(this, EmergencyCardActivity.class)));

        // 【BUG 修复】手动「保存」按钮已删除：所有配置改动即时落盘（见 saveConfig()），
        // 首页 / 智能提醒页 / 行走模式页的每个开关都是改完立即 commit + exportConfig，
        // 不再需要用户额外点一次保存。

        // 【5.6.13】本机 UI 手动选择芯片卡已按需求移除（首页不再展示）。
        // 后台自动识别保留：loadConfig() 仍算 romId 供设置页跳转/引导文案使用，
        // 跨机型适配能力一字未减，只是不再让用户手选。tvRomCaption/romChips 为 null，
        // refreshRomUi() 开头判空直接返回。

        // 底部导航
        pageSettings = findViewById(R.id.page_settings);
        pageFeatures = findViewById(R.id.page_features);
        pageAbout = findViewById(R.id.page_about);
        // 液态玻璃导航栏（Compose）：首页=0，关于=1。点 tab 切页面。
        // 初始高亮必须落在首页（pageIndex=0）；原来写成 onPage ? 0 : 1，
        // 一进来高亮就落在「关于」上。
        composeNav = findViewById(R.id.compose_nav);
        MainNav.attach(composeNav, pageIndex, idx -> {
            switchTab(idx);
            return kotlin.Unit.INSTANCE;
        });

        // 关于页
        try {
            String ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            ((TextView) findViewById(R.id.tv_about_subtitle)).setText("安全出行 · LSPosed 模块 v" + ver);
        } catch (Throwable ignored) {}
        // 权限与无障碍入口已上移到「智能提醒」页顶部（用户要求放在最靠前），
        // 关于页不再重复。绑定逻辑见 SmartReminderActivity。
        // 【5.7.18 更新提示】一行「检查更新」+ 右侧结果；点一下强制查（忽略 24 小时冷却）。
        // 自动查在进桌面时静默跑（setupUpdateCheck 末尾），只在真有新版时弹提示。
        setupUpdateCheck();

        // 【5.7.19 报平安】功能页第四行：点进去是确认页（发给谁、发什么、再点发送）。
        android.view.View tilePeace = findViewById(R.id.tile_peace);
        if (tilePeace != null) {
            tilePeace.setOnClickListener(v ->
                    startActivity(new android.content.Intent(this, PeaceReportActivity.class)));
        }
        refreshPeaceTile();

        // GitHub 项目地址
        findViewById(R.id.btn_github).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/Xposed-Modules-Repo/io.github.wumisc.safewalk"));
            startActivity(intent);
        });
        // 功能建议：写一句想法，直接跳 GitHub 新建 issue（带机型与版本，省掉来回问）
        findViewById(R.id.btn_feedback).setOnClickListener(v ->
                startActivity(new Intent(this, FeedbackActivity.class)));
        // 致敬名单（开源项目）
        findViewById(R.id.btn_credits).setOnClickListener(v ->
                startActivity(new Intent(this, AcknowledgementsActivity.class)));
        // 感谢名单（参与测试 / 反馈的用户，头像 + 名字；页面底部合并支持作者收款码）
        findViewById(R.id.btn_thanks).setOnClickListener(v ->
                startActivity(new Intent(this, ThanksActivity.class)));

        // 【5.6.13】功能实验区已整体删除：二级界面、入口、长按跳转及
        // 配套的一次性测试指令通道一并移除，普通用户界面不再出现实验入口。

        // 诊断日志磁贴：点一下开/关切换
        android.view.View tileLog = findViewById(R.id.btn_toggle_log);
        android.widget.TextView tvLog = findViewById(R.id.tv_toggle_log);
        Runnable refreshLogTile = () -> {
            boolean on = SafePrefs.getBool(xsp(), SafeWalkPrefKey.enableDiagLog, true);
            tvLog.setText(on ? "🪵 诊断日志：开" : "🪵 诊断日志：关（省电）");
        };
        refreshLogTile.run();
        tileLog.setOnClickListener(v -> {
            boolean nowOn = !SafePrefs.getBool(xsp(), SafeWalkPrefKey.enableDiagLog, true);
            xsp().edit().putBoolean(SafeWalkPrefKey.enableDiagLog, nowOn).commit();
            SafeWalkConfig.exportConfig(this);
            DiagLog.enabled = nowOn;
            DiagLog.log("[diag] 诊断日志 → " + nowOn);
            refreshLogTile.run();
            android.widget.Toast.makeText(this, nowOn ? "诊断日志已开" : "诊断日志已关",
                    android.widget.Toast.LENGTH_SHORT).show();
        });

        // 诊断日志上报：入口只剩置顶条那颗「上传日志」（关于页那一行 137 删了）。
        // 首次点击先弹同意弹窗，未同意不发任何请求；长按撤回同意也挂在这颗按钮上，
        // 否则删了关于页那一行，撤回路径就没了。

        // 【5.5.0 隐私】两项本地隐私开关（5.6.13 起布局移入「关于」页，ID 不变，接线不变）
        tvHideLauncherState = findViewById(R.id.tv_hide_launcher_state);
        tvHideRecentState = findViewById(R.id.tv_hide_recent_state);
        findViewById(R.id.btn_hide_launcher).setOnClickListener(v -> onToggleHideLauncher());
        findViewById(R.id.btn_hide_recent).setOnClickListener(v -> onToggleHideRecent());

        // 【5.6.13 公益】寻找宝贝回家卡片：异步加载最新一条，点卡片打开官方登记页。
        setupMissingKidsCard();
    }

    /**
     * 【5.7.18 更新提示】关于页「检查更新」一行 + 启动时静默检查。
     *
     * 两条下载通道（123 云盘 / GitHub）由 [UpdateChecker.showPrompt] 提供；
     * 这里只管三件事：把结果写到右侧小字、手动检查时强制联网、自动检查只提示不打扰。
     */
    private void setupUpdateCheck() {
        int local = UpdateChecker.INSTANCE.localVersionCode(this);
        TextView state = findViewById(R.id.tv_update_state);
        if (state == null) return; // 老布局兜底，绝不因为一行入口崩掉整页
        // 启动时先显示上次查到的结论，避免「未检查」一直挂着像没这功能
        UpdateChecker.Release known = UpdateChecker.INSTANCE.lastKnown(this);
        state.setText(describe(local, known));

        findViewById(R.id.btn_check_update).setOnClickListener(v -> {
            state.setText("检查中…");
            UpdateChecker.INSTANCE.check(this, true, rel -> {
                onUpdateResult(state, local, rel, true);
                return kotlin.Unit.INSTANCE;
            });
        });

        // 自动检查：24 小时内只查一次（冷却在 UpdateChecker 里），没网/失败一律不吭声
        UpdateChecker.INSTANCE.check(this, false, rel -> {
            onUpdateResult(state, local, rel, false);
            return kotlin.Unit.INSTANCE;
        });
    }

    /**
     * 报平安那一行的副标题：写清楚「发给谁」，没设联系人就直接说要先去填。
     * 每次进页面都刷一遍 —— 用户可能刚在急救卡里改了联系人。
     */
    private void refreshPeaceTile() {
        android.widget.TextView tv = findViewById(R.id.tile_peace_status);
        if (tv == null) return;
        try {
            EmergencyVault.init(this);
            PeaceReport.Target t = PeaceReport.pickTarget(EmergencyVault.readCard());
            tv.setText(t == null ? "还没设紧急联系人，点进去先填一位" : "发给 " + t.getName());
        } catch (Throwable th) {
            tv.setText("把「我到了」和位置发给紧急联系人");
        }
    }

    /** 检查结果落 UI：新版弹提示，旧版只写一句话；手动检查才明说「检查失败」 */
    private void onUpdateResult(TextView state, int local, UpdateChecker.Release rel, boolean manual) {
        if (rel == null) {
            if (manual) state.setText("检查失败");
            return;
        }
        if (UpdateChecker.INSTANCE.isNewer(local, rel.getVersionCode())) {
            state.setText("有新版本 " + rel.getVersionName());
            UpdateChecker.INSTANCE.showPrompt(this, rel, local);
        } else {
            state.setText("已是最新");
        }
    }

    /** 右侧小字文案：未检查 / 有新版本 x / 已是最新 */
    private String describe(int local, UpdateChecker.Release rel) {
        if (rel == null) return "未检查";
        return UpdateChecker.INSTANCE.isNewer(local, rel.getVersionCode())
                ? "有新版本 " + rel.getVersionName()
                : "已是最新";
    }

    /** 公益卡片：加载/渲染/点击。任何失败都降级为占位文案，不影响首页。 */
    private void setupMissingKidsCard() {
        android.view.View card = findViewById(R.id.card_missing_kids);
        if (card == null) return;
        MissingKidsRepository.load(this, kids -> {
            if (isFinishing() || isDestroyed()) return kotlin.Unit.INSTANCE;
            renderKids(kids);
            return kotlin.Unit.INSTANCE;
        });
    }

    /**
     * 按数据渲染列表：有几条画几条。
     *
     * 布局里不再写死 4 行 —— 条数跟着数据走，每次整表重建（公益最多 4 条，
     * 重建比做 diff 便宜，也不会留上一次的旧行）。
     */
    private void renderKids(java.util.List<MissingKidsRepository.Kid> kids) {
        android.widget.LinearLayout list = findViewById(R.id.kid_list);
        if (list == null) return;
        list.removeAllViews();
        // 一条都拿不到（离线且连内置快照都读失败）：整块隐藏，别留两行说明孤零零挂在页面上
        View card = findViewById(R.id.card_missing_kids);
        if (card != null) card.setVisibility(kids.isEmpty() ? View.GONE : View.VISIBLE);
        if (kids.isEmpty()) return;
        int show = Math.min(kids.size(), MissingKidsRepository.SHOW_COUNT);
        for (int i = 0; i < show; i++) {
            View row = getLayoutInflater().inflate(R.layout.item_kid, list, false);
            bindKidRow(row, kids.get(i));
            list.addView(row);
        }
    }

    /** 绑定一条：栏目 / 姓名行 / 明细行 / 照片 / 点击跳官方登记页。 */
    private void bindKidRow(View row, MissingKidsRepository.Kid kid) {
        android.widget.TextView tvTag = row.findViewById(R.id.tv_kid_tag);
        android.widget.TextView tvName = row.findViewById(R.id.tv_kid_name);
        android.widget.TextView tvInfo = row.findViewById(R.id.tv_kid_info);
        android.widget.ImageView ivPhoto = row.findViewById(R.id.iv_kid_photo);

        String kind = MissingKidsRepository.kindLabel(kid.getCategory(), kid.getType());
        String headline = MissingKidsRepository.headline(kid);
        String detail = MissingKidsRepository.detailLine(kid);
        if (tvTag != null) tvTag.setText(kind);
        if (tvName != null) tvName.setText(headline);
        if (tvInfo != null) tvInfo.setText(detail);

        // 一条一块读：「家寻宝贝，牛乾坤，男，遗弃，1995-08-16 走失 · 河北…，点击查看详情」
        row.setContentDescription(kind + "，" + headline + "，" + detail + "，点击查看详情");
        row.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(kid.getUrl())));
            } catch (Throwable t) {
                DiagLog.log("[kids] 打开登记页失败: " + t.getMessage());
            }
        });
        if (kid.getPhoto() != null && !kid.getPhoto().isEmpty()) {
            MissingKidsRepository.loadPhoto(this, kid.getPhoto(), bmp -> {
                if (bmp != null && !isFinishing() && !isDestroyed()) ivPhoto.setImageBitmap(bmp);
                return kotlin.Unit.INSTANCE;
            });
        }
    }

    // ========== 配置读写 ==========

    private void loadConfig() {
        SharedPreferences sp = xsp();
        swEnable = SafePrefs.getBool(sp, SafeWalkPrefKey.masterEnable, true);
        swBattery = SafePrefs.getBool(sp, SafeWalkPrefKey.enableBatteryWarning, true);
        swId = SafePrefs.getBool(sp, SafeWalkPrefKey.enableIdReminder, true);
        swSit = SafePrefs.getBool(sp, SafeWalkPrefKey.enableSitHealthRemind, true);
        swSocial = SafePrefs.getBool(sp, SafeWalkPrefKey.enableSocialTipCard, true);
        swNightTorch = SafePrefs.getBool(sp, SafeWalkPrefKey.enableNightTorch, true);
        swRearCam = SafePrefs.getBool(sp, SafeWalkPrefKey.enableRearCamera, false);
        // 【5.5.0 隐私】两项都是纯 App 本地设置，不进白名单、不导出 JSON
        hideLauncherIcon = SafePrefs.getBool(sp, SafeWalkPrefKey.hideLauncherIcon, false);
        hideFromRecentTasks = SafePrefs.getBool(sp, SafeWalkPrefKey.hideFromRecentTasks, false);
        refreshPrivacyUi();
        applyRecentTasks();
        // 【系统 UI 适配】生效值 = 手动指定优先，否则自动识别。统一走 RomSettings，
        // 不再各处直接调 RomDetector.detectFromBuild()，否则手选之后这页和引导页
        // 会得出两个不同的结论。
        romId = RomSettings.effective(this);
        refreshTileStatus();
        refreshRomUi();
    }

    /**
     * 【BUG 修复 · 后端实时保存】配置落盘的唯一入口。
     *
     * 手动「保存」按钮已删除，本方法由**每一处配置变更**立即调用：
     * 用 commit()（同步写盘，避免刚改完就被杀进程丢配置）+ exportConfig()
     * 把配置导出给 SystemUI 进程的 Hook 读取。二级页（智能提醒 / 行走模式）
     * 同样是每个开关改完即 commit + exportConfig，全 App 不存在「待保存」状态。
     */
    private void saveConfig() {
        SharedPreferences.Editor e = xsp().edit();
        e.putBoolean(SafeWalkPrefKey.masterEnable, swEnable);
        e.putBoolean(SafeWalkPrefKey.enableBatteryWarning, swBattery);
        e.putBoolean(SafeWalkPrefKey.enableIdReminder, swId);
        e.putBoolean(SafeWalkPrefKey.enableSitHealthRemind, swSit);
        e.putBoolean(SafeWalkPrefKey.enableSocialTipCard, swSocial);
        e.putBoolean(SafeWalkPrefKey.enableNightTorch, swNightTorch);
        e.commit();
        // 导出 JSON 文件给 Hook 端读（同步完成，2s 轮询内生效）
        SafeWalkConfig.exportConfig(this);
        DiagLog.log("[ui] 配置实时落盘（commit + exportConfig），无需手动保存");
    }

    /**
     * 绑定一份置顶条：左边状态由 [refreshStatusOverview] 统一刷新，
     * 右边两个动作各自接线。独立模式下「重启界面」隐藏 —— 没钩子可重启，摆着只会让人白点。
     */
    private void bindPinBar(int includeId) {
        View bar = findViewById(includeId);
        if (bar == null) return;
        if (!pinBars.contains(bar)) pinBars.add(bar);
        View upload = bar.findViewById(R.id.pin_upload);
        if (upload != null) {
            upload.setOnClickListener(v -> onUploadLog());
            // 长按撤回同意：这是删掉关于页那一行之后，唯一的撤回入口
            upload.setOnLongClickListener(v -> {
                if (!DiagUploader.hasConsented(this)) return true;
                new AlertDialog.Builder(this)
                        .setTitle("撤回上传同意")
                        .setMessage("撤回后将不再上传诊断日志；此前已上传的数据仍按服务端保留期处理。")
                        .setPositiveButton("撤回", (d, w) -> {
                            DiagUploader.setConsented(this, false);
                            Toast.makeText(this, "已撤回上传同意", Toast.LENGTH_SHORT).show();
                            DiagLog.log("[upload] 已撤回诊断日志上报同意");
                        })
                        .setNegativeButton("取消", null)
                        .show();
                return true;
            });
        }
        View restart = bar.findViewById(R.id.pin_restart);
        if (restart != null) restart.setOnClickListener(v -> restartSystemUiFromMain());
    }

    /**
     * 【状态概览条】把「框架在不在 / 注入正不正常 / 日志开没开 / 步数能不能拿到」压成一行两句话，
     * 占的就是原来「急救卡」那一行的高度，尾部仍是「急救卡 ›」入口。
     *
     * 为什么只留一行：首页每多一行都会把下面的功能入口往下推，而用户真正要一眼看到的
     * 只有「我在哪种模式、现在正不正常」。日志与步数只要不异常就不必单独占位，异常时并进细节句。
     *
     * 判据全部现算（心跳时间戳、SP 开关、传感器+权限），不缓存：重启系统界面后钩子回来，
     * 下一次 onResume 就变回「注入正常」。
     */
    private void refreshStatusOverview() {
        if (pinBars.isEmpty()) return;
        long now = System.currentTimeMillis();
        long last = HookStatusStore.lastTs(this);
        boolean seen = HookStatusStore.everSeen(this);
        long age = last <= 0L ? 0L : Math.max(0L, now - last);

        boolean logOn = SafePrefs.getBool(xsp(), SafeWalkPrefKey.enableDiagLog, true);
        String stepIssue = StepSourceProbe.issue(this);

        RuntimeStatusPolicy.Headline h = RuntimeStatusPolicy.headline(
                seen, age, HookStatusStore.anchors(this), logOn, stepIssue);

        int color = h.getLevel() == RuntimeStatusPolicy.LEVEL_OK
                ? COLOR_ON
                : h.getLevel() == RuntimeStatusPolicy.LEVEL_WARN ? COLOR_OFF : COLOR_RED;
        for (View bar : pinBars) {
            TextView summary = bar.findViewById(R.id.pin_status);
            TextView detail = bar.findViewById(R.id.pin_detail);
            if (summary != null) {
                summary.setText(h.getTitle());
                summary.setTextColor(color);
            }
            if (detail != null) detail.setText(h.getDetail());
        }

        // 独立模式下「50 步智能提醒」这批钩子侧功能点了也做不成事：入口置灰 + 摘要尾部说明。
        // （步态检测、行走模式、路况小窗、SOS、急救卡、日志上云都在 App 自己进程里跑，实测正常，不禁用。）
        boolean standalone = RuntimeStatusPolicy.MODE_STANDALONE.equals(
                RuntimeStatusPolicy.mode(seen, age));
        if (tileSmartRow != null) {
            tileSmartRow.setAlpha(standalone ? 0.45f : 1f);
            tileSmartRow.setEnabled(!standalone);
        }
        // 独立模式没有可重启的钩子：把那颗按钮藏起来，别让人白点一次
        for (View bar : pinBars) {
            View restart = bar.findViewById(R.id.pin_restart);
            if (restart != null) restart.setVisibility(standalone ? View.GONE : View.VISIBLE);
        }
        /*
         * 注意：不能把摘要整句替换掉。那一行同时承担「已开 2/5」的真实状态（二级页开关
         * 改了就要跟着变），也是回归用例的断言对象。这里只追加一个后缀，并在下次刷新时
         * 先剥掉旧后缀再拼，避免反复 refresh 里越拼越长。
         */
        if (tileSmartStatus != null) {
            String cur = tileSmartStatus.getText().toString();
            String base = cur.endsWith(SMART_STANDALONE_SUFFIX)
                    ? cur.substring(0, cur.length() - SMART_STANDALONE_SUFFIX.length())
                    : cur;
            tileSmartStatus.setText(standalone ? base + SMART_STANDALONE_SUFFIX : base);
            if (standalone) tileSmartStatus.setTextColor(COLOR_OFF);
        }
    }

    private void refreshTileStatus() {
        // 光写「已开启/已关闭」不够：整张卡片可点，用户根本不知道这里能点，
        // 也不知道点下去会发生什么。把动作直接写在状态后面。
        tileEnableStatus.setText(swEnable ? "已开启 · 点击关闭" : "已关闭 · 点击开启");
        if (swEnableTile != null) swEnableTile.setChecked(swEnable);
        tileEnableStatus.setTextColor(swEnable ? COLOR_ON : COLOR_OFF);

        int on = 0;
        if (swBattery) on++;
        if (swId) on++;
        if (swSit) on++;
        if (swSocial) on++;
        if (swNightTorch) on++;

        /*
         * 这里必须显示「真实状态」，不能因为总开关关闭就把二级页的开关状态
         * 覆盖成「总开关已关闭」。
         *
         * 原来的写法是：总开关一关，智能提醒/行走模式两个磁贴统统写「总开关已关闭」，
         * 而点进去看，五项提醒明明全是打开的 —— 外面说全没开、里面说全开，
         * 用户只会得出「这软件坏了」。总开关关闭的含义是「不生效」，不是「开关被关掉了」。
         */
        String smart;
        if (on == 5) smart = "5 项全部开启";
        else if (on == 0) smart = "5 项全部关闭";
        else smart = "已开 " + on + "/5 项";
        if (!swEnable) smart = "总开关未开（已设 " + on + "/5）";
        tileSmartStatus.setText(smart);
        tileSmartStatus.setTextColor(swEnable && on > 0 ? COLOR_ON : COLOR_OFF);

        boolean walkAuto = SafePrefs.getBool(xsp(), SafeWalkPrefKey.rearCamAuto, false);
        String walk;
        if (!swRearCam) walk = "行走模式已关闭";
        else walk = walkAuto ? "已开启 · 走动时自动显示" : "已开启 · 路况常显";
        if (!swEnable) walk = "总开关未开（" + (swRearCam ? "已开启" : "未开启") + "）";
        tileWalkStatus.setText(walk);
        tileWalkStatus.setTextColor(swEnable && swRearCam ? COLOR_ON : COLOR_OFF);
    
        // 【状态概览】放在最后：独立模式下它要把「智能提醒」那行改成「不可用」，
        // 必须排在上面那套「已开 N/5」之后，否则刚写的结论又被算回去。
        refreshStatusOverview();
    }

    // ========== 【系统 UI 适配 · 首页入口】 ==========

    /**
     * 用户点了某个芯片：即时落盘（全 App 无「保存」按钮），再刷新高亮与注明行。
     *
     * 刻意**不**导出配置：这一项只影响本机 App 内部「把用户送到哪个设置页」，
     * SystemUI 侧的 Hook 不需要知道，导出只会多一个两边可能不一致的状态。
     */
    private void selectRom(String key) {
        RomSettings.save(this, key);
        romId = RomSettings.effective(this);
        DiagLog.log("[ROM] 首页切换系统 UI → " + RomSettings.normalize(key)
                + "｜" + RomSettings.explain(romId, key));
        try {
            DiagLog.log("[ROM] " + RomRegistry.describe(romId)
                    + "｜自启动去处：" + RomRegistry.routeHint(romId, TargetKind.AUTOSTART));
        } catch (Throwable t) {
            // 适配表坏了不能让「点一下芯片」变成崩溃（RomRegistry 是 object，
            // spec 写错会在首次访问抛 ExceptionInInitializerError，那是 Error）。
            DiagLog.log("[ROM] 适配表不可用，仅记录选择：" + t.getClass().getSimpleName());
        }
        refreshRomUi();
    }

    /** 刷新芯片高亮 + 那一行注明。 */
    private void refreshRomUi() {
        if (tvRomCaption == null || romChips == null) return;
        String raw = RomSettings.overrideOf(this);
        String normalized = RomSettings.normalize(raw);
        for (int i = 0; i < ROM_CHIP_KEYS.length && i < romChips.length; i++) {
            paintChip(romChips[i], ROM_CHIP_KEYS[i].equals(normalized));
        }
        if (romId == null) romId = RomSettings.effective(this);
        // 第三个参数只在「自动识别 + 落到 AOSP」时才起作用：三星/摩托这类未收录厂商
        // 会显示「未识别系统 UI · 按原生处理」，而不是错误地宣称「本机 UI：原生」。
        tvRomCaption.setText(RomSettings.caption(romId, normalized, RomDetector.isUnrecognizedOnBuild()));
    }

    private void paintChip(TextView chip, boolean on) {
        chip.setBackgroundResource(on ? R.drawable.bg_choice_chip_on : R.drawable.bg_choice_chip);
        chip.setTextColor(getColor(on ? R.color.card_bg : R.color.text_body));
    }

    // ========== 总开关 ==========

    private void toggleEnable() {
        swEnable = !swEnable;
        saveConfig();
        refreshTileStatus();
        // 整张卡片可点，之前没有任何反馈：点一下就把总开关关了，
        // 用户只看到三个磁贴齐刷刷变成「总开关已关闭」，根本不知道是自己点出来的
        Toast.makeText(this,
                swEnable ? "总开关已开启，提醒恢复生效" : "总开关已关闭，所有提醒暂停",
                Toast.LENGTH_SHORT).show();
        DiagLog.log("[ui] 总开关 → " + (swEnable ? "开" : "关"));
    }

    // ========== 【5.5.0 隐私】桌面图标隐藏 / 最近任务隐藏 ==========

    /**
     * 校准 alias：以 SharedPreferences 偏好为准，把「带 LAUNCHER / 无 LAUNCHER」两个别名
     * 设到应处的状态。只在状态确实不同时才调用系统 API（[LauncherIconPolicy.needsChange]），
     * 既满足「重复调用无副作用」，又避免每次进首页都触发桌面图标重建。
     *
     * 整个过程包 try/catch：部分 ROM 对 setComponentEnabledSetting 有限制，
     * 失败不能让首页打不开 —— 而首页打不开恰恰是最严重的「隐藏后再也打不开」。
     */
    private void calibrateLauncherIcon() {
        applyLauncherIcon(SafePrefs.getBool(xsp(), SafeWalkPrefKey.hideLauncherIcon, false));
    }

    private void applyLauncherIcon(boolean hide) {
        try {
            String pkg = getPackageName();
            ComponentName normal = new ComponentName(pkg, pkg + "." + LauncherIconPolicy.ALIAS_NORMAL);
            ComponentName hidden = new ComponentName(pkg, pkg + "." + LauncherIconPolicy.ALIAS_HIDDEN);
            PackageManager pm = getPackageManager();
            boolean normalShouldEnable = LauncherIconPolicy.normalAliasEnabled(hide);
            boolean hiddenShouldEnable = LauncherIconPolicy.hiddenAliasEnabled(hide);
            // 先启用目标、再禁用另一端，且 DONT_KILL_APP：
            // 任何一步抛错都不会让 App 进程被系统重启，桌面图标最多闪一下。
            if (LauncherIconPolicy.needsChange(
                    pm.getComponentEnabledSetting(hidden), hiddenShouldEnable)) {
                pm.setComponentEnabledSetting(hidden,
                        LauncherIconPolicy.componentState(hiddenShouldEnable),
                        PackageManager.DONT_KILL_APP);
            }
            if (LauncherIconPolicy.needsChange(
                    pm.getComponentEnabledSetting(normal), normalShouldEnable)) {
                pm.setComponentEnabledSetting(normal,
                        LauncherIconPolicy.componentState(normalShouldEnable),
                        PackageManager.DONT_KILL_APP);
            }
            DiagLog.log("[privacy] 桌面图标 alias 已对齐：hide=" + hide
                    + " | normal=" + normalShouldEnable + " hidden=" + hiddenShouldEnable);
        } catch (Throwable t) {
            DiagLog.log("[privacy] 桌面图标 alias 切换失败: " + t.getMessage());
        }
    }

    /** 上报入口点击：未配置提示；未同意先弹同意弹窗；已同意直接上传。 */
    private void onUploadLog() {
        if (!DiagUploader.isConfigured()) {
            Toast.makeText(this, "上报服务暂未配置", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!DiagUploader.hasConsented(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("上传诊断日志")
                    .setMessage(uploadConsentMessage())
                    .setPositiveButton("同意并上传", (d, w) -> {
                        DiagUploader.setConsented(this, true);
                        doUploadLog();
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        doUploadLog();
    }

    private void doUploadLog() {
        Toast.makeText(this, "正在上传诊断日志…", Toast.LENGTH_SHORT).show();
        DiagUploader.upload(this, null, (ok, message) ->
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
    }

    /** 同意弹窗正文：写清收集什么、不上传什么、可否撤回。 */
    private String uploadConsentMessage() {
        return "上传诊断日志用于帮作者定位问题。发送内容仅包含：\n" +
                "· 机型、系统版本、UI 与应用版本；\n" +
                "· 最近一段诊断日志（已抹除手机号、MAC、坐标、IMEI）。\n\n" +
                "不会上传行走轨迹、位置、急救卡与联系人信息。数据保留一段时间后删除，" +
                "你可以随时在本页长按撤回同意。\n\n是否同意并立即上传？";
    }

    /** 隐藏前必须弹确认框，把系统级 / 磁贴 / adb 三条恢复路径一次讲清（功能 1 的 ①）。 */
    private void onToggleHideLauncher() {
        if (!hideLauncherIcon) {
            new AlertDialog.Builder(this)
                    .setTitle("隐藏桌面图标")
                    .setMessage(LauncherIconPolicy.recoveryMessage(getPackageName()))
                    .setPositiveButton("确认隐藏", (d, w) -> setHideLauncher(true))
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            // 恢复是变安全的操作，无需二次确认
            setHideLauncher(false);
        }
    }

    private void setHideLauncher(boolean hide) {
        hideLauncherIcon = hide;
        xsp().edit().putBoolean(SafeWalkPrefKey.hideLauncherIcon, hide).commit();
        applyLauncherIcon(hide);
        refreshPrivacyUi();
        // 磁贴是隐藏态下的恢复入口，状态变了让它下一次展开就对齐
        WalkTileService.refresh(this);
        Toast.makeText(this, hide ? "桌面图标已隐藏" : "桌面图标已恢复",
                Toast.LENGTH_SHORT).show();
        DiagLog.log("[privacy] 桌面图标隐藏 → " + hide);
    }

    private void onToggleHideRecent() {
        hideFromRecentTasks = !hideFromRecentTasks;
        xsp().edit().putBoolean(SafeWalkPrefKey.hideFromRecentTasks, hideFromRecentTasks).commit();
        applyRecentTasks();
        refreshPrivacyUi();
        Toast.makeText(this,
                hideFromRecentTasks ? "已不在最近任务中显示" : "已恢复显示在最近任务",
                Toast.LENGTH_SHORT).show();
        DiagLog.log("[privacy] 最近任务隐藏 → " + hideFromRecentTasks);
    }

    /**
     * 运行时把本 App 的任务从「最近任务 / 概览」里抹掉。
     *
     * 用 API 21+ 的 public API ActivityManager.getAppTasks() → AppTask.setExcludeFromRecents()，
     * 不走反射；静态 android:excludeFromRecents 无法运行时切换，所以不能只靠 Manifest。
     * 另在 Activity 上写一条 TaskDescription，给用户一个可见的隐私提示。
     * 全部 try/catch：失败只是「隐私开关这一项没生效」，绝不能连累首页打开。
     */
    private void applyRecentTasks() {
        try {
            setTaskDescription(new ActivityManager.TaskDescription(
                    RecentTaskPolicy.taskDescriptionLabel("安全出行", hideFromRecentTasks)));
        } catch (Throwable ignored) {
        }
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am == null) return;
            for (ActivityManager.AppTask task : am.getAppTasks()) {
                task.setExcludeFromRecents(hideFromRecentTasks);
            }
            DiagLog.log("[privacy] 最近任务排除 → " + hideFromRecentTasks);
        } catch (Throwable t) {
            DiagLog.log("[privacy] 最近任务设置失败: " + t.getMessage());
        }
    }

    private void refreshPrivacyUi() {
        if (tvHideLauncherState == null || tvHideRecentState == null) return;
        tvHideLauncherState.setText(hideLauncherIcon ? "已隐藏" : "已显示");
        tvHideLauncherState.setTextColor(hideLauncherIcon ? COLOR_ON : COLOR_OFF);
        tvHideRecentState.setText(hideFromRecentTasks ? "已隐藏" : "已显示");
        tvHideRecentState.setTextColor(hideFromRecentTasks ? COLOR_ON : COLOR_OFF);
    }

    // ========== 首次启动引导 ==========

    private void checkFirstLaunch() {
        SharedPreferences sp = getSharedPreferences("safewalk", MODE_PRIVATE);
        if (sp.getBoolean("activated", false)) return;
        sp.edit().putBoolean("activated", true).apply();

        new AlertDialog.Builder(this)
                .setTitle("⚙️ 模块激活引导")
                .setMessage("本模块需要两步激活：\n\n"
                        + "① LSPosed 管理器 → 模块 → 勾选 SafeWalk → 作用域选 SystemUI\n"
                        + "② 重启手机或 SystemUI\n\n"
                        + "激活后功能自动运行。")
                .setPositiveButton("打开 LSPosed", (d, w) -> openLSPosed())
                .setNegativeButton("知道了", null)
                .show();
    }

    private void openLSPosed() {
        for (String pkg : new String[]{"org.lsposed.manager", "org.lsposed.lspatch"}) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) { startActivity(i); return; }
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, "未安装 LSPosed 管理器", Toast.LENGTH_SHORT).show();
    }

    // ========== 左右滑动切页 ==========

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        switch (ev.getAction()) {
            case android.view.MotionEvent.ACTION_DOWN:
                downX = ev.getX(); downY = ev.getY();
                swipeTracking = false;
                // 【BUG 修复】记录导航栏基准 tab；只有真正水平滑动才会扰动特效，
                // 单纯点按钮 / 竖向滚动不会让液态玻璃滑块乱跳。
                MainNav.beginDrag();
                break;
            case android.view.MotionEvent.ACTION_MOVE:
                // 【手势导航联动 · BUG 修复】把左右滑动进度实时推给
                // LiquidTabsController，直接驱动 dampedDragAnimation（滑块 / 高亮 /
                // 折射一起跟手），不再只是平移整个导航栏容器。
                // 只在水平位移明显大于竖直时才联动，避免和页面竖向滚动打架。
                float mx = ev.getX() - downX;
                float my = ev.getY() - downY;
                if (!swipeTracking && Math.abs(mx) > SWIPE_SLOP
                        && Math.abs(mx) > Math.abs(my) * 1.5f) {
                    swipeTracking = true;
                }
                if (swipeTracking) {
                    // 以屏宽为分母归一化到 [-1,1]：负=左滑趋向「关于」，正=右滑趋向「首页」
                    int w = getResources().getDisplayMetrics().widthPixels;
                    MainNav.updateDragProgress(w > 0 ? mx / w : 0f);
                }
                break;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                boolean switched = false;
                if (ev.getAction() == android.view.MotionEvent.ACTION_UP
                        && Math.abs(dx) > 120 && Math.abs(dx) > Math.abs(dy) * 2) {
                    // 三页横排：右滑回上一页，左滑去下一页；到头就不动，避免循环绕圈
                    int target = dx > 0 ? pageIndex - 1 : pageIndex + 1;
                    if (target >= 0 && target <= 2) {
                        String from = PAGE_NAMES[pageIndex];
                        switchTab(target);
                        logGesture(dx > 0 ? "右滑" : "左滑", from + "→" + PAGE_NAMES[target]);
                        switched = true;
                    }
                }
                if (!switched) {
                    // 未切页：释放按压态、滑块弹回基准 tab。
                    // 真切页时 switchTab → MainNav.select 已直接吸附到落点，
                    // 这里再调会「先弹回原位再滑到新页」，产生一次可见抖动。
                    MainNav.endDrag();
                }
                swipeTracking = false;
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** 【手势导航联动】分类调试日志：手势方向、切页结果、导航栏目标高亮 */
    private void logGesture(String dir, String fromTo) {
        DiagLog.log("[GESTURE] " + dir + " 切页 " + fromTo
                + " | 底部导航栏已联动高亮 index=" + pageIndex);
    }

    /** 三个页面的名字，只用于日志与无障碍播报，保证和导航栏上的文字一致。 */
    private static final String[] PAGE_NAMES = {"首页", "功能", "关于"};

    /**
     * 切页：0 首页（page_settings）/ 1 功能（page_features）/ 2 关于（page_about）。
     *
     * 高亮必须在这里同步：滑动切页（dispatchTouchEvent）不经过 Compose 的
     * onTabSelected，只写界面显隐的话导航栏会一直停在上一个 tab 上。
     */
    private void switchTab(int index) {
        if (index < 0 || index > 2) return;
        pageIndex = index;
        pageSettings.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        pageFeatures.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        pageAbout.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        // 【5.8.4】回到关于页永远从顶部开始，别停在上次看到的位置。
        if (index == 2) pageAbout.scrollTo(0, 0);
        // 【5.8.4 可观测性】用户反馈过「关于页很长、不能上下滑动」。这里量一次
        // 视口、内容高度与底部留白并落日志：可滚=0 就说明「内容 + 上下留白」没超过视口，
        // 那再怎么滑都不动（5.8.4 之前就是 padding 被 android:padding 覆盖导致的）。
        // 节流避免切页刷屏。
        if (index == 2) {
            pageAbout.post(() -> {
                try {
                    android.view.View child = (pageAbout instanceof android.view.ViewGroup)
                            ? ((android.view.ViewGroup) pageAbout).getChildAt(0) : null;
                    int viewport = pageAbout.getHeight();
                    int content = child == null ? 0 : child.getHeight();
                    int padTop = pageAbout.getPaddingTop();
                    int padBottom = pageAbout.getPaddingBottom();
                    int maxScroll = Math.max(0, content + padTop + padBottom - viewport);
                    DiagLog.logThrottled("ui.about", "measure",
                            "[ui] 关于页 视口=" + viewport + " 内容=" + content
                                    + " 上下留白=" + padTop + "/" + padBottom
                                    + " 可滚=" + (maxScroll > 0)
                                    + " 最大滚动=" + maxScroll
                                    + " 类型=" + pageAbout.getClass().getSimpleName(),
                            3_000L, 60_000L);
                } catch (Throwable ignored) {
                }
            });
        }
        MainNav.select(index);
        // 首页（总开关）与功能页（智能提醒 5 项已开等汇总）都要现算，别停在旧数字
        if (index == 0 || index == 1) refreshTileStatus();
        if (!viewsReady) return;
        refreshStatusOverview();
    }
}
