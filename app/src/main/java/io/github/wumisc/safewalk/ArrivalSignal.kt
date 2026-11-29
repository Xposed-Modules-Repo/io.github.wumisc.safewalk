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
