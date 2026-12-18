package io.github.wumisc.safewalk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationCompat

/**
 * 通知管理器：全部走超级岛（PRIORITY_HIGH heads-up）。
 * 带快捷按钮：手电筒、打开SafeWalk。
 * 带通知冷却，防重复弹窗。
 */
class SafeWalkNotificationManager(private val ctx: Context) {

    companion object {
        const val CHANNEL_ID = "SAFEWALK_REMIND"
        /**
         * 【5.6.17】夜间照明「已点亮」专用渠道（名为「夜间照明」）。
         *
         * 这条不是提醒，而是状态展示：灯亮着 -> 给一个随时能关灯的入口。
         * 复用 [CHANNEL_ID] 会连带它的默认铃声 + 振动，夜里小窗每出现一次就震一次，
         * 属于纯骚扰。所以单开一个渠道：importance 仍是 HIGH（超级岛/焦点通知
         * 要求高重要性，低重要性不会上岛），但**静音、不振动**。
         */
        const val CHANNEL_NIGHT_TORCH = "SAFEWALK_NIGHT_TORCH"

        /**
         * 【5.8.9】夜间手电筒「静置省电提醒」渠道（原 `torch/TorchNotifyChannel.kt` 的
         * `safewalk_torch`，由 SystemUI 里的 Hook 用系统界面 Context 发出）。
         *
         * 为什么搬回应用进程：Hook 挂在 SystemUI 进程里，用它的 Context 发的通知归属
         * `com.android.systemui`，ROM 会当成「系统界面自己发的」直接压制，通知栏/锁屏
         * 都看不到——5.6.16 把久坐/电量/夜间照明改成委托应用进程发之后，只剩这一条
         * 还留在 SystemUI 侧，用户反馈「夜间手电筒通知最近看不着了」就是它。
         */
        const val CHANNEL_TORCH_IDLE = "SAFEWALK_TORCH_IDLE"

        /**
         * 【5.7.21】行程结束（到站 / 落地 / 到了）提醒渠道。
         *
         * 它不是状态展示而是**真正需要被看见**的一条提醒，所以保留默认铃声与振动；
         * 但独立成渠道，用户嫌吵可以只关这一条，不会连带把急救、久坐提醒一起静音。
         */
        const val CHANNEL_JOURNEY_END = "SAFEWALK_JOURNEY_END"
        const val ID_BATTERY = 1001
        const val ID_IDCARD = 1002
        const val ID_SIT = 1003
        const val ID_SOCIAL = 1004
        const val ID_TORCH = 1005
        /** 预览失败提示（不是提醒，是故障告知） */
        const val ID_PREVIEW = 1006
        /** 悬浮窗权限被系统回收（HyperOS 大版本升级 / 一键清理 / 省电策略后常见） */
        const val ID_OVERLAY = 1007
        /** 前台服务被降级（camera 被 ROM 拒绝，退到 specialUse） */
        const val ID_FGS = 1008
        /** 「行走模式」通知渠道被用户/ROM 关掉：服务仍在，但常驻通知不再显示 */
        const val ID_CHANNEL = 1009
        /** 系统回收进程后由保活机制自动恢复 */
        const val ID_REVIVED = 1010

        /** 行程结束（到站 / 落地 / 到了）报平安提醒 */
        const val ID_JOURNEY_END = 1014

        /** 低头提醒（行走时长时间看手机） */
        const val ID_HEAD_DOWN = 1011

        /** 久走提醒（累计步行 45 分钟） */
        const val ID_LONG_WALK = 1012

        /** 夜间独行提醒（夜间累计步行 10 分钟） */
        const val ID_NIGHT_SOLO = 1013

        /** 夜间手电筒 · 手电开着长时间静置的省电提醒（5.8.9 起由应用进程发） */
        const val ID_TORCH_IDLE = 1015

        /** 本模块包名，用于构造跨进程 PendingIntent */
        private const val APP_PKG = "io.github.wumisc.safewalk"
        /** SystemUI 包名：手电广播必须显式投递，否则隐式广播收不到 */
        private const val SYSTEMUI_PKG = "com.android.systemui"

        private const val NOTIFY_COOLDOWN_MS = 60_000L

        /** 「夜间照明已点亮」的兜底存活时间：进程没了这条通知也不会永远挂在岛上 */
        private const val NIGHT_TORCH_FAILSAFE_MS = 60L * 60_000L
    }

    // 通知冷却：按通道分别计时。
    // ① 原先是一个全局时间戳，一次出门同时满足证件/社交/夜间提醒时只有第一条能弹；
    // ② 必须放实例字段而不是 companion：静态表会在进程内永久累积，
    //    Hook 重新初始化后仍带着旧时间戳，导致提醒长时间不出现。
    // ③ 【5.6.17】必须是并发安全容器：委托通知走主线程、闪光灯状态回调走相机线程，
    //    普通 HashMap 在并发 put 下可能出现丢更新甚至死循环。
    private val lastNotifyTs = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    init { createChannel() }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "SafeWalk出行提醒", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "出行安全悬浮提醒，快捷按钮：手电筒、打开SafeWalk"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 200, 100, 200)
                setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION), null)
                // 【5.8.2 锁屏优化】出行提醒不再在锁屏上露出来：用户原话「看着很头疼」。
                // 锁屏只该有时间和真正的紧急事，这类日常提醒解完锁照样能看到。
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            }
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)

            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_JOURNEY_END, "行程结束提醒", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "到站 / 落地 / 到达后提示报平安，可一键分享到微信或发短信"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 150, 120, 150)
                    setSound(
                        android.media.RingtoneManager.getDefaultUri(
                            android.media.RingtoneManager.TYPE_NOTIFICATION
                        ), null
                    )
                    lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                }
            )

            // 【5.6.17】状态类渠道：同为 HIGH（保住超级岛资格），但静音不震动
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_NIGHT_TORCH, "夜间照明", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "小窗点亮闪光灯时的状态展示，可一键关灯"
                    setSound(null, null)
                    enableVibration(false)
                    // 【5.8.9】夜间用手电时人往往锁着屏／把手机放兜里：这条是开关手电的
                    // 唯一入口，5.8.2 把它设成 SECRET 后锁屏彻底「看不着了」，现恢复公开。
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                }
            )

            // 【5.8.9】夜间手电筒 · 静置省电提醒（原 Hook 侧 SystemUI 通知迁回应用进程）
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_TORCH_IDLE, "SafeWalk夜间手电", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "手电开着长时间静置时的省电提醒，可一键关闭手电"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 200, 100, 200)
                    setSound(
                        android.media.RingtoneManager.getDefaultUri(
                            android.media.RingtoneManager.TYPE_NOTIFICATION
                        ), null
                    )
                    // 夜间提醒只在锁屏/兜里被看到才有意义：锁屏必须可见
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                }
            )
        }
    }

    /** 检查冷却，按通知 id 独立判定 */
    private fun checkCooldown(id: Int): Boolean {
        val now = System.currentTimeMillis()
        val last = lastNotifyTs[id] ?: 0L
        if (now - last < NOTIFY_COOLDOWN_MS) return false
        lastNotifyTs[id] = now
        return true
    }

    /**
     * 「打开 SafeWalk」的 PendingIntent。
     *
     * 必须用 setClassName 显式指定包名+类名：
     * 这里 ctx 是 SystemUI 的 context，若写 Intent(ctx, MainActivity::class.java)，
     * 会拼成 ComponentName("com.android.systemui", "...MainActivity")，点击必然打不开。
     */
    private fun openAppPi(): PendingIntent {
        val i = Intent().apply {
            setClassName(APP_PKG, "$APP_PKG.MainActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            ctx, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun baseBuilder(
        title: String,
        msg: String,
        channelId: String = CHANNEL_ID
    ): NotificationCompat.Builder {
        return NotificationCompat.Builder(ctx, channelId)
            // 点通知主体直接进 App，此前所有通知都没设 contentIntent，点了没反应
            .setContentIntent(openAppPi())
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            // 【5.8.2】渠道之外再锁一层：个别 ROM 只认通知对象的 visibility。
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_HIGH)  // 超级岛
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            // 声音交给 channel 管。原来这里又加了一次 DEFAULT_SOUND，
            // 等于「channel 响一声 + 通知再响一声」，部分 ROM 上真的会连响两次。
            // 【5.6.12 BUG 修复】HyperOS 超级岛：miui.focus.param 必须是 JSON 字符串。
            // 旧实现塞的是 Bundle（miui.focus.template=notification），系统直接忽略，
            // 注释写着「全部走超级岛」实际一条都没上岛。改用 FocusNotifyParam 正确构造，
            // 单点修复后全部提醒/故障告知正确上岛；无焦点权限自动退化普通通知。
            //
            // 【5.6.16】焦点参数**始终下发**：官方路径要小米白名单，但「超级岛增强」
            // 模块默认就开了「破解焦点白名单和签名验证」，破解后这条参数是真生效的。
            // 因此不能因为检测到模块就把它去掉——那等于砍掉唯一可用的原生上岛路径。
            // 之前「一条都没上岛」的根因是通知归属包名错了（见 Hook 侧 notifyApp），
            // 不是参数问题。
            // 【5.8.3】焦点参数只在用户打开「超级岛提醒」时才写。默认关，
            // 岛上一片安静；提醒本身照旧（HIGH + heads-up），只是不占胶囊位。
            .also { b ->
                if (!islandEnabled()) return@also
                b.addExtras(
                    Bundle().apply {
                        putString("miui.focus.param", FocusNotifyParam.json(title, msg, islandTag(title)))
                    }
                )
                // 上岛路径诊断：区分「原生焦点参数生效」与「靠增强模块转发」，
                // 排查「为什么没上岛」时一眼能看出走的哪条路。节流避免刷屏。
                DiagLog.logThrottled(
                    "notif.island", "dump",
                    "[notif] 上岛路径=" + (if (HyperIslandCompat.installed(ctx))
                        "超级岛增强模块+原生焦点参数" else "原生焦点参数") + " | $title",
                    5_000L, 120_000L
                )
            }
    }

    /**
     * 是否允许上超级岛（5.8.3，默认关）。
     *
     * 关了之后本类**一条** `miui.focus.param` 都不写：没有焦点参数，系统就不会
     * 把胶囊挂到顶部（「超级岛增强」模块也只能转发有参数的）。提醒本身不受影响，
     * 仍是 HIGH 通知、仍会 heads-up 弹出。
     */
    private fun islandEnabled(): Boolean = try {
        SafePrefs.getBool(
            ctx.getSharedPreferences("safewalk_xsp", Context.MODE_PRIVATE),
            SafeWalkPrefKey.enableSuperIsland, false
        )
    } catch (t: Throwable) {
        false
    }

    /** 岛摘要态短标签（≤4 字）：按标题关键词归类，调用方无需逐个传参。 */
    private fun islandTag(title: String): String = when {
        title.contains("电量") -> "电量"
        title.contains("证件") -> "证件"
        title.contains("久坐") -> "久坐"
        title.contains("抬头") -> "抬头"
        title.contains("久走") -> "久走"
        title.contains("独行") -> "独行"
        title.contains("社交") || title.contains("到场") -> "到场"
        title.contains("夜间照明") -> "照明"
        title.contains("画面打不开") -> "故障"
        title.contains("后台相机") -> "相机"
        title.contains("悬浮窗权限") -> "权限"
        title.contains("常驻通知被关闭") -> "渠道"
        title.contains("自动恢复") -> "恢复"
        else -> "提醒"
    }

    private fun notify(id: Int, b: NotificationCompat.Builder) {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, b.build())
    }

    /** 带岛内按钮的通知：覆盖焦点 JSON（含 actions）并挂 miui.focus.actions Bundle。 */
    private fun notifyWithActions(
        id: Int,
        b: NotificationCompat.Builder,
        focusJson: String,
        focusActions: Bundle
    ) {
        // 【5.8.3】关掉超级岛时走普通 notify：焦点 JSON / 岛内按钮一概不挂，
        // 通知仍带 actions（通知栏按钮照常可用），只是不上胶囊。
        if (!islandEnabled()) {
            notify(id, b)
            return
        }
        val n = b.build()
        // 焦点参数与岛内按钮照常挂：超级岛增强模块的「破解焦点白名单」一开，
        // 系统就认这条参数了，去掉反而上不了岛。模块若选择拦截标准通知，
        // 按钮本来也在 notification.actions 里，两条路互不冲突。
        n.extras.putString("miui.focus.param", focusJson)
        n.extras.putBundle("miui.focus.actions", focusActions)
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
    }

    fun batteryWarning() {
        if (!checkCooldown(ID_BATTERY)) return
        notify(ID_BATTERY, baseBuilder("SafeWalk 电量预警", "快没电了，赶紧找个充电宝或就近充电。"))
    }

    /**
     * 证件提醒。
     *
     * @param scene 到达的场所类别（旅游 / 求职 …）。带场景时文案换成「到了这儿该
     *              注意什么」，比原来那句任何时刻都一样的通稿有用得多；null 时为
     *              通用文案（手动测试走这条）。
     */
    @JvmOverloads
    fun idReminder(scene: String? = null): Boolean {
        if (!checkCooldown(ID_IDCARD)) return false
        val msg = when (scene) {
            "旅游" -> "已到车站/机场/景区一带：身份证、护照贴身放好，过安检、办入住后记得取回。"
            "求职" -> "已到面试地点：进门登记要出示身份证，走时别落在前台。"
            else -> "身份证、护照等重要证件一定要贴身放好。"
        }
        val title = if (scene.isNullOrBlank()) "SafeWalk 证件提醒" else "SafeWalk 证件提醒 · $scene"
        notify(ID_IDCARD, baseBuilder(title, msg))
        return true
    }

    fun sitRemind() {
        if (!checkCooldown(ID_SIT)) return
        notify(ID_SIT, baseBuilder("SafeWalk 久坐提醒", "已坐了2小时了，该起来运动运动了。"))
    }

    /**
     * 低头提醒：走路时长时间看手机，提醒抬头看路。
     * 文案不指责、不说教，只给一个动作。
     */
    fun headDownRemind() {
        if (!checkCooldown(ID_HEAD_DOWN)) return
        notify(ID_HEAD_DOWN, baseBuilder("SafeWalk 抬头提醒", "已经低头走了一会儿了，抬头看看前面的路。"))
    }

    /**
     * 久走提醒：连续出行累计走满阈值，提醒歇一下。
     *
     * 文案只给一个动作（坐五分钟、喝口水），不说「注意健康」这种没法执行的话。
     * 阈值与冷却由 [LongWalkPolicy] 决定，这里只管发。
     */
    fun longWalkRemind(minutes: Int) {
        if (!checkCooldown(ID_LONG_WALK)) return
        notify(
            ID_LONG_WALK,
            baseBuilder(
                "SafeWalk 久走提醒",
                "已经连着走了 ${minutes} 分钟。找个地方坐五分钟，顺便喝口水——腿不酸，路才走得稳。"
            )
        )
    }

    /**
     * 夜间独行提醒：夜间时段走了一段时间还没到地方。
     *
     * 刻意不走「注意安全」这种空话，给两条能立刻做的事：留意身后与路口、
     * 把行程告诉家人。不放「一键报警」——它需要跳系统拨号，
     * 夜间误触的代价比收益大，急救卡那套已有更完整的求助链路。
     */
    fun nightSoloRemind(minutes: Int) {
        if (!checkCooldown(ID_NIGHT_SOLO)) return
        notify(
            ID_NIGHT_SOLO,
            baseBuilder(
                "SafeWalk 夜间独行",
                "夜间已经走了 ${minutes} 分钟。过路口多看一眼两侧，走有灯的一侧；" +
                    "把行程告诉家人，多一层照应。"
            )
        )
    }

    /**
     * 社交/到场提示。
     *
     * @param kind 场所类别，带上后标题会显示「· 求职」，用户一眼知道为什么现在弹。
     */
    @JvmOverloads
    fun socialTip(text: String, kind: String? = null): Boolean {
        if (!checkCooldown(ID_SOCIAL)) return false
        val title = if (kind.isNullOrBlank()) "SafeWalk 社交提示" else "SafeWalk 到场提示 · $kind"
        notify(ID_SOCIAL, baseBuilder(title, text))
        return true
    }

    /**
     * 后视画面出不来。
     *
     * 这个提示存在的意义：以前相机打不开只会写一行日志，用户看到的是
     * 「点预览没反应」或者一个半透明黑框，最后只能得出「这功能是假的」。
     * 现在至少能说清楚是权限问题还是相机没回画面。
     */
    fun previewFailed(reason: String) {
        if (!checkCooldown(ID_PREVIEW)) return
        notify(
            ID_PREVIEW,
            baseBuilder(
                "SafeWalk 后视画面打不开",
                "原因：$reason。\n\n相机在本应用内打开：请确认已授予「相机」权限，且没有其他应用（相机、扫码、视频通话）正占用后置摄像头。"
            )
        )
    }

    /**
     * 前台服务被降级提示（camera → specialUse）。
     *
     * 降级后服务与悬浮窗都还在，但**后台访问相机会被系统拒绝**（Android 11 起
     * CAMERA 属于 while-in-use 权限）。如果不提示，用户看到的是「小窗打开了但没有
     * 画面」，这是最难自查的一类现象：权限全给了、日志里也没有报错。
     */
    fun fgsDegraded() {
        if (!checkCooldown(ID_FGS)) return
        notify(
            ID_FGS,
            baseBuilder(
                "系统限制了后台相机",
                "这台机器不允许从后台拉起「相机」类型的前台服务，已自动降级保住进程。\n\n" +
                        "影响：屏幕黑着或应用在后台时，小窗可能没有画面；打开应用后正常。\n" +
                        "建议：把本应用加入电池优化白名单（省电策略选「无限制」），可显著降低该限制。"
            )
        )
    }

    /**
     * 悬浮窗权限丢失提示。
     *
     * 【为什么单独做一条】HyperOS 3/4 会在系统升级、一键清理、省电策略触发后把
     * `SYSTEM_ALERT_WINDOW` 这个 AppOps 悄悄收回去。此时窗口加不上，`addView` 抛的
     * BadTokenException 会被外层 catch 吞掉 —— 用户只看到「走起来没反应」，
     * 日志里也只是一行异常，根本不知道是权限被收走了。
     */
    fun overlayLost() {
        if (!checkCooldown(ID_OVERLAY)) return
        notify(
            ID_OVERLAY,
            baseBuilder(
                "SafeWalk 悬浮窗权限被回收",
                "系统把「显示在其他应用上层」权限收回去了，角落小窗无法显示。\n\n" +
                        "点此进入应用 → 权限与无障碍 → 重新打开「悬浮窗」。\n" +
                        "HyperOS 在系统升级、一键清理后容易回收该权限，属于系统行为。"
            )
        )
    }

    /**
     * 「行走模式」常驻通知的渠道被关掉。
     *
     * 【为什么单独做一条】前台服务通知走的是 `safewalk_walk` 渠道。用户（或 ROM
     * 的一键清理）把渠道 importance 设成 NONE 后，**服务还在跑，通知却一条都不显示**，
     * 于是「看通知判断死活」的用户会以为行走模式停了。此时再用同一个渠道发提示
     * 等于没发，必须换本类这个 IMPORTANCE_HIGH 的提醒渠道说明清楚，并直接把
     * 「应用通知设置」作为点击落点，省得用户自己去设置里翻。
     */
    fun walkChannelDisabled() {
        if (!checkCooldown(ID_CHANNEL)) return
        val pi = PendingIntent.getActivity(
            ctx, 7,
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        notify(
            ID_CHANNEL,
            baseBuilder(
                "行走模式的常驻通知被关闭",
                "服务其实还在运行，但系统不再显示「行走模式运行中」这条通知。\n\n" +
                        "如果你习惯靠它判断有没有在跑，点此重新打开通知渠道。"
            ).setContentIntent(pi)
                .setTimeoutAfter(600_000)
        )
    }

    /**
     * 系统回收进程后，看门狗 / 静态兜底已把预览服务重新拉起。
     *
     * 用户明确反馈过「这个通知消失，就证明行走模式停止运行了」，所以恢复之后
     * 得给一个确定的解释：通知重新出现不是错觉，中间确实断过一次。
     * 节流由调用方 [KeepAlivePolicy.shouldNotifyRevive] 与本类的冷却共同把关，
     * 避免 ROM 反复回收时变成骚扰。
     */
    fun serviceRevived() {
        if (!checkCooldown(ID_REVIVED)) return
        notify(
            ID_REVIVED,
            baseBuilder(
                "行走模式已自动恢复",
                "系统刚才回收了预览进程，已自动重新拉起；常驻通知重新出现即表示恢复成功。\n\n" +
                        "若频繁出现，请把本应用加入电池优化白名单与自启动允许列表。"
            ).setTimeoutAfter(300_000)
        )
    }

    /**
     * 【BUG 修复 · 锁屏误报】画面恢复后主动撤掉失败通知。
     *
     * 旧通知带 setAutoCancel + 60 秒超时，但 HyperOS 超级岛常把它留在锁屏上，
     * 用户看到的是「画面明明好了，通知还挂着说打不开」。收到首帧时调一次，
     * 同时清掉该 id 的冷却记录，保证下次真出故障时还能正常提示。
     */
    fun cancelPreviewFailed() {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(ID_PREVIEW)
        lastNotifyTs.remove(ID_PREVIEW)
    }

    /**
     * 夜间手电通知：超级岛带两个按钮
     * 1. 开手电筒 → 投给应用自己的 TorchActionReceiver（它负责让预览先让路再点灯）
     * 2. 打开SafeWalk → 打开配置页
     */
    fun flashlightSuggest() {
        if (!checkCooldown(ID_TORCH)) return

        // 按钮1：打开手电筒。夜间提醒的语义就是「太黑了，帮你把灯打开」，
        // 所以发明确的 ON 指令（不是 toggle）。toggle 有一个致命问题：
        // 它靠接收端自己记的翻转状态，和手电真实状态（TorchCallback 同步的）
        // 会脱节——用户先用手电再点按钮，就会出现「点开变关」。
        //
        // 落点是**透明 Activity**，不是广播。
        // 夜间应用进程常被 ROM 回收，跨进程广播能不能把它拉起来全看后台策略，
        // HyperOS 上大概率直接丢弃——这就是「点了没反应、日志里连一行都没有」。
        // 而点击通知是用户操作，PendingIntent.getActivity 一定能拉起进程，
        // 只有这样才能保证 setTorchMode 真的被执行。
        val torchIntent = Intent(io.github.wumisc.safewalk.torch.ACTION_APP_TORCH_ON).apply {
            setClassName(APP_PKG, "$APP_PKG.TorchActionActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN, SafeWalkPrefKey.BROADCAST_TOKEN)
        }
        val torchPi = PendingIntent.getActivity(ctx, 1, torchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        // 按钮2：打开SafeWalk
        val openPi = openAppPi()

        val b = baseBuilder("SafeWalk 夜间照明", "天黑了，点按钮开手电筒照亮前路")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(android.R.drawable.ic_media_play, "手电筒", torchPi)
            .addAction(android.R.drawable.ic_menu_view, "打开SafeWalk", openPi)
            .setTimeoutAfter(120_000)

        // 【5.6.12】岛内带「手电筒」按钮：focus actions 与 JSON actions 一一对应
        val torchAction = Notification.Action.Builder(
            Icon.createWithResource(ctx, android.R.drawable.ic_media_play), "手电筒", torchPi
        ).build()
        val focusActions = Bundle().apply {
            putParcelable("miui.focus.action_torch", torchAction)
        }
        val focusJson = FocusNotifyParam.json(
            "SafeWalk 夜间照明", "天黑了，点按钮开手电筒照亮前路", "照明",
            actions = listOf("miui.focus.action_torch"),
            hintAction = "miui.focus.action_torch"
        )
        notifyWithActions(ID_TORCH, b, focusJson, focusActions)
    }

    /**
     * 【5.7.20】夜间照明**常显**通知：灯亮灯灭都在，按钮跟着状态走。
     *
     * 旧版本只在「灯真亮了」的时候挂一条「已点亮 · 关灯」，灯一灭就撤掉 ——
     * 城市里半夜也有路灯，用户关灯后既看不到「现在是关着的」，也没法再点开，
     * 只能回智能提醒把整个功能关掉。
     *
     * 现在是一条随小窗会话存活的状态条：
     *  · 亮着 → 「已随小窗点亮」+ 按钮「关灯」（只关灯，**不动路况小窗**）；
     *  · 灭着 → 「本次行走已关闭」+ 按钮「开灯」。
     *
     * 常驻（ongoing）、静音渠道、60 分钟兜底超时：与 [ID_TORCH] 同一条，不会在岛上堆两条。
     */
    fun nightTorchNotice(lit: Boolean) {
        val action = if (lit) io.github.wumisc.safewalk.torch.ACTION_APP_TORCH_OFF
        else io.github.wumisc.safewalk.torch.ACTION_APP_TORCH_ON
        val btnText = if (lit) "关灯" else "开灯"
        val title = "SafeWalk 夜间照明"
        val body = if (lit) "已随路况小窗点亮，点「关灯」立即熄灭，小窗继续显示"
        else "本次行走已关闭照明 · 点「开灯」恢复（仍随小窗联动）"

        val actIntent = Intent(action).apply {
            setClassName(APP_PKG, "$APP_PKG.TorchActionActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN, SafeWalkPrefKey.BROADCAST_TOKEN)
        }
        val pi = PendingIntent.getActivity(ctx, 2, actIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val b = baseBuilder(title, body, CHANNEL_NIGHT_TORCH)
            .setSmallIcon(android.R.drawable.ic_media_play)
            // 【5.8.9】baseBuilder 默认给日常提醒套 SECRET，这条夜间手电要锁屏可见：
            // 走路时手机多半锁着，锁屏看不到就等于没有开关入口。后设覆盖生效。
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_play, btnText, pi)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(NIGHT_TORCH_FAILSAFE_MS)

        val focusAction = Notification.Action.Builder(
            Icon.createWithResource(ctx, android.R.drawable.ic_media_play), btnText, pi
        ).build()
        // 键名沿用旧的 torch_off 语义位：超级岛只认「有一个主操作」，
        // 具体是开还是关由用户看文案决定，两版系统渲染都正常。
        val focusKey = "miui.focus.action_torch_off"
        val focusActions = Bundle().apply { putParcelable(focusKey, focusAction) }
        val focusJson = FocusNotifyParam.json(title, body, "照明",
            actions = listOf(focusKey), hintAction = focusKey)
        notifyWithActions(ID_TORCH, b, focusJson, focusActions)
    }

    /**
     * 【5.8.9】夜间手电筒 · 静置省电提醒（应用进程发）。
     *
     * 语义：手电开着、人长时间没动（默认 20 分钟）→ 提醒省电，按钮「关闭手电」。
     * 与 [nightTorchNotice] 的区别：那条是「随小窗联动」的状态条；这条是用户
     * 自己从控制中心/其它入口点亮手电后忘了关的兜底提醒，两个渠道互不影响。
     *
     * 落点仍是 [TorchActionActivity]（透明页）：夜间应用进程可能已被回收，
     * 点击通知由系统强制拉起进程，保证 ACTION_APP_TORCH_OFF 一定被执行。
     *
     * 锁屏可见（渠道 + 单条双层 PUBLIC）：这条提醒的场景就是「手机放兜里/锁着屏
     * 忘了关手电」，锁屏看不见等于没提醒——5.8.2 一刀切 SECRET 后用户反馈
     * 「最近看不着了」。
     */
    fun torchIdleReminder() {
        val offIntent = Intent(io.github.wumisc.safewalk.torch.ACTION_APP_TORCH_OFF).apply {
            setClassName(APP_PKG, "$APP_PKG.TorchActionActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SafeWalkPrefKey.EXTRA_BROADCAST_TOKEN, SafeWalkPrefKey.BROADCAST_TOKEN)
        }
        val offPi = PendingIntent.getActivity(ctx, 3, offIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val b = baseBuilder(
            "手电筒已开启",
            "已长时间静置，记得及时关闭手电节约电量",
            CHANNEL_TORCH_IDLE
        )
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setTimeoutAfter(60_000L)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭手电", offPi)

        notify(ID_TORCH_IDLE, b)
        DiagLog.log("[notif] 夜间手电筒·静置提醒已发（渠道=$CHANNEL_TORCH_IDLE，锁屏可见，按钮=关闭手电）")
    }

    /**
     * 【5.7.21】行程结束提醒：到站/落地/到了，提示一键报平安。
     *
     * 文案按场景换，但内容只做一件事：把人引到「发一条『我到了』」。
     * 微信按钮走 [PeaceShareActivity]（分享进微信选人），短信按钮走
     * [PeaceReportActivity]（预览后发送），都不代发。
     */
    fun journeyEndNotice(kind: JourneyEndPolicy.Kind) {
        val (title, body) = when (kind) {
            JourneyEndPolicy.Kind.AIR ->
                "落地了？报个平安" to "已到机场。给家里发一句「我到了」，正文和位置都替你填好了。"
            JourneyEndPolicy.Kind.RAIL ->
                "到站了？报个平安" to "已到站。给家里发一句「我到了」，正文和位置都替你填好了。"
            JourneyEndPolicy.Kind.CAR ->
                "到了？报个平安" to "这趟走完了。给家里发一句「我到了」，正文和位置都替你填好了。"
        }

        val wxIntent = Intent().apply {
            setClassName(APP_PKG, "$APP_PKG.PeaceShareActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val smsIntent = Intent().apply {
            setClassName(APP_PKG, "$APP_PKG.PeaceReportActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val wxPi = PendingIntent.getActivity(ctx, 11, wxIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val smsPi = PendingIntent.getActivity(ctx, 12, smsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val b = baseBuilder(title, body, CHANNEL_JOURNEY_END)
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentIntent(smsPi)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_share, "微信报平安", wxPi)
            .addAction(android.R.drawable.ic_menu_send, "短信报平安", smsPi)

        // 超级岛：只给一个主操作（微信），入口越少越不容易误点
        val focusKey = "miui.focus.action_peace_wechat"
        val focusAction = Notification.Action.Builder(
            Icon.createWithResource(ctx, android.R.drawable.ic_menu_share), "微信报平安", wxPi
        ).build()
        val focusActions = Bundle().apply { putParcelable(focusKey, focusAction) }
        val focusJson = FocusNotifyParam.json(title, body, "报平安",
            actions = listOf(focusKey), hintAction = focusKey)
        notifyWithActions(ID_JOURNEY_END, b, focusJson, focusActions)
    }

    /** 灯灭/小窗收起：撤掉「已点亮」通知，避免岛上挂着一条过时状态 */
    fun cancelTorchNotice() {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(ID_TORCH)
        // 顺手清掉该 id 的冷却，保证「关灯后又想开灯」时建议通知不被 60 秒冷却挡住
        lastNotifyTs.remove(ID_TORCH)
    }
}
