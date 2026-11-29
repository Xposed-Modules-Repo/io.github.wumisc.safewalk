package io.github.wumisc.safewalk

/**
 * 【5.7.21 行程结束】把「出行类 App 的通知文案」认成一次到达事件（纯逻辑）。
 *
 * ## 文案来自真机截图，不是想当然
 *
 * · **航旅纵横**（用户实测截图，2026-08）：标题「航班已到达」，正文
 *   「您关注的CZ3452次航班已于22:23安全抵达深圳宝安T3，比计划晚点18分钟。行李转盘…」。
 *   —— 它写的是「**安全抵达**」，不是「落地」；只按「落地」匹配会全部漏掉。
 * · **12306**：真正推的是「列车**发车**提醒……距离发车时间已不足3小时」；
 *   「C6942次列车已到达目的地」只出现在 App 行程页里，**不是通知**。
 *   所以火车到站不能指望 12306 推送，主力得靠测速状态机与其它车票类 App。
 * · **高德**：导航结束时写「已到达目的地附近，本次导航结束」。
 *
 * ## 认应用的两条路
 *
 * 先查已知包名（快），查不到再按**应用名**判断（`地图 / 导航 / 铁路 / 12306 / 航旅 /
 * 飞常准 / 打车 / 出行 / 火车票 / 机票 / 航班 / 高铁 / 航空 / 智行`）。后者是刻意的：
 * 包名会改、渠道包会换，但用户在桌面上看到的名字基本不变。
 *
 * 【5.7.23】再加一条**系统助理**通道：12306 的行程先推给厂商助理（小米智能助理、
 * 华为智慧助手·今天、OPPO 负一屏…），助理再上超级岛 / 负一屏。卡片本身读不到，
 * 但助理发出来的那条通知能读到，只是必须比普通出行 App 判得更严
 * （见 [classifyAssistant]）。
 */
object ArrivalSignal {

    /** 已知包名快路径（命中即免去一次 PackageManager 查询） */
    private val KNOWN_PACKAGES = setOf(
        "com.autonavi.minimap",              // 高德地图
        "com.baidu.BaiduMap",                // 百度地图
        "com.tencent.map",                   // 腾讯地图
        "com.MobileTicket",                  // 铁路 12306
        "com.umetrip.android.msky.app",      // 航旅纵横
        "com.flightmanager.view",            // 飞常准
        "com.sdu.didi.psnger",               // 滴滴出行
        "com.caocao.passenger"               // 曹操出行
    )

    /** 应用名关键词：认「出行类」应用，不认具体包名 */
    private val TRAVEL_LABEL_WORDS = listOf(
        "地图", "导航", "铁路", "12306", "航旅", "飞常准", "打车", "出行",
        "火车票", "机票", "航班", "高铁", "航空", "智行"
    )

    /**
     * 【5.7.23】厂商行程助手：12306 把行程推给系统助理，助理再上超级岛 / 负一屏。
     *
     * 用户原话：「它会直接到智能助理，然后超级岛展示，各大厂商皆是如此」。
     * 卡片本身是系统应用内部控件，`NotificationListenerService` 读不到；能读到的
     * 只有助理顺手发出来的那条通知。包名会随版本变（小米 5.21 → 25.30 换过壳），
     * 所以这里先给已知包名做快路径，认不到再靠应用名兜底。
     */
    private val ASSISTANT_PACKAGES = setOf(
        "com.miui.personalassistant",     // 小米「智能助理」/ 澎湃 OS 出行助手
        "com.huawei.intelligent",         // 华为「智慧助手·今天」（负一屏）
        "com.hihonor.assistant",          // 荣耀智慧助手
        "com.coloros.assistantscreen",    // OPPO 负一屏
        "com.vivo.assistant"              // vivo Jovi / 建议
    )

    private val ASSISTANT_LABEL_WORDS = listOf(
        "智能助理", "智慧助手", "出行助手", "负一屏",
        "YOYO", "小布", "Breeno", "Jovi"
    )

    /**
     * 助理通道的到达词。只认「事已经发生」的说法，不认「到达时间」这种字段名 ——
     * 卡片里 `到达时间 12:30` 表示还没到，按它提醒会提前一小时弹「到了」。
     */
    private val ASSISTANT_ARRIVE_WORDS = listOf(
        "已到达", "已到站", "已抵达", "已落地", "已降落", "到达了", "开始下客"
    )

    /** 卡片字段/待办词：出现即说明这条是「将要出行」而不是「已经到」 */
    private val CARD_FIELD_WORDS = listOf(
        "到达时间", "预计到达", "待出行", "未出行", "剩余", "检票口",
        "订票", "购票", "改签", "退票", "候补", "抢票"
    )

    private val TRAIN_NO_RE = Regex("([GDCZTKYS]\\s?\\d{1,4})\\s*次")
    private val FLIGHT_NO_RE = Regex("\\b[A-Z]{2}\\d{3,4}\\b")

    /**
     * 到达文案，三个场景分开写 —— 合在一起会让「机场」这种词反过来污染火车判定。
     *
     * 全部取自语料：航旅纵横「航班已到达 / 安全抵达 / 开始下客」、
     * 12306 行程页「列车已到达目的地」、高德「已到达目的地 / 本次导航结束」、
     * 车站屏「正点到达」。
     */
    private val AIR_WORDS = listOf(
        "航班已到达", "安全抵达", "已降落", "已落地", "落地了", "已抵达", "开始下客"
    )
    private val RAIL_WORDS = listOf(
        "列车已到达", "车次已到达", "已到站", "到站了", "站到了", "终点站到了", "正点到达"
    )
    private val CAR_WORDS = listOf(
        "已到达目的地", "到达目的地", "导航结束", "已结束导航", "已到达终点", "到达终点"
    )

    /** 预告文案：出现这些词时即使含「到站」也不算到达（高铁提前播报很常见） */
    private val PREVIEW_WORDS = listOf(
        "即将", "前方", "下一站", "预计", "还有", "准备"
    )

    /**
     * 接驾类文案：打车 App 的「司机已到达上车点」里同样有「已到达」，
     * 但那表示行程**刚开始**。这几条不排掉，每次打车都会被误判成「到了」。
     */
    private val PICKUP_WORDS = listOf(
        "上车点", "司机", "接驾", "等待", "已接单"
    )

    /**
     * 反例文案：出现这些词时，哪怕含「到达」也不是「你到了」。
     *
     * · 备降：落到别的机场，离目的地还远（真实语料：「备降马斯喀特国际机场后延误7小时」）
     * · 延误 / 取消 / 返航：行程还没结束
     * · 值机 / 登机 / 安检：出发端的提醒
     */
    private val NEGATIVE_WORDS = listOf(
        "备降", "返航", "取消", "延误", "值机", "登机", "安检", "改签", "退票"
    )

    fun isKnownPackage(pkg: String?): Boolean =
        pkg != null && KNOWN_PACKAGES.contains(pkg)

    fun isTravelLabel(label: String?): Boolean {
        val l = label ?: return false
        return TRAVEL_LABEL_WORDS.any { l.contains(it) }
    }

    fun isAssistantPackage(pkg: String?): Boolean =
        pkg != null && ASSISTANT_PACKAGES.contains(pkg)

    /** 系统助理（智能助理 / 智慧助手 / 出行助手 / 负一屏）*/
    fun isAssistantLabel(label: String?): Boolean {
        val l = label ?: return false
        return ASSISTANT_LABEL_WORDS.any { l.contains(it) }
    }

    /**
     * 【5.7.24 诊断】这条通知值不值得记一行。
     *
     * 助理每天还推天气、快递、日程，全记下来会把 50 条环形缓冲塞满，
     * 真正要看的「有通知但没认出来」反而被挤掉。所以只记带行程字样的。
     */
    @JvmStatic
    fun looksRelevant(title: String?, text: String?): Boolean {
        val body = ((title ?: "") + " " + (text ?: ""))
        return DIAG_WORDS.any { body.contains(it) }
    }

    private val DIAG_WORDS = listOf(
        "到达", "到站", "落地", "降落", "抵达", "车次", "航班",
        "检票", "列车", "登机", "下客", "机场", "晚点"
    )

    /**
     * 【5.7.23】厂商助理通道的到站判定 —— 比普通出行类 App 严一档。
     *
     * 系统助理每天还会推天气、快递、日程，宽松匹配会把它们全认成「到了」。
     * 所以这里要求：正文里必须出现**车次/航班号**，且必须有「已到达」这类
     * 已发生说法，且不能是「到达时间 / 待出行 / 检票口」这种卡片字段。
     *
     * 命中后按号码类型定场景：车次 → 铁路，航班号 → 航空，其余按车程词。
     */
    @JvmStatic
    fun classifyAssistant(title: String?, text: String?): JourneyEndPolicy.Kind? {
        val body = ((title ?: "") + " " + (text ?: "")).trim()
        if (body.isEmpty()) return null
        val train = TRAIN_NO_RE.containsMatchIn(body)
        val flight = FLIGHT_NO_RE.containsMatchIn(body)
        if (!train && !flight) return null
        if (CARD_FIELD_WORDS.any { body.contains(it) }) return null
        if (PREVIEW_WORDS.any { body.contains(it) }) return null
        if (NEGATIVE_WORDS.any { body.contains(it) }) return null
        if (!ASSISTANT_ARRIVE_WORDS.any { body.contains(it) }) return null
        return when {
            train -> JourneyEndPolicy.Kind.RAIL
            flight -> JourneyEndPolicy.Kind.AIR
            else -> null
        }
    }

    /**
     * 判定一条通知是否代表「到达」。
     *
     * @param isTravelApp 调用方已经确认这是出行类应用（包名或应用名命中）
     * @param title 通知标题
     * @param text  通知正文
     * @return 命中的场景；不命中返回 null
     */
    @JvmStatic
    fun classify(isTravelApp: Boolean, title: String?, text: String?): JourneyEndPolicy.Kind? {
        if (!isTravelApp) return null
        val body = ((title ?: "") + " " + (text ?: "")).trim()
        if (body.isEmpty()) return null
        if (PREVIEW_WORDS.any { body.contains(it) }) return null
        if (PICKUP_WORDS.any { body.contains(it) }) return null
        if (NEGATIVE_WORDS.any { body.contains(it) }) return null

        return when {
            AIR_WORDS.any { body.contains(it) } -> JourneyEndPolicy.Kind.AIR
            RAIL_WORDS.any { body.contains(it) } -> JourneyEndPolicy.Kind.RAIL
            CAR_WORDS.any { body.contains(it) } -> JourneyEndPolicy.Kind.CAR
            else -> null
        }
    }
}
