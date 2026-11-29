package io.github.wumisc.safewalk

/**
 * 【5.7.21 行程结束】把「出行类 App 的通知文案」认成一次到达事件（纯逻辑）。
 *
 * ## 为什么读通知而不是 hook App
 *
 * 高德「已到达目的地」、12306 到站提醒、航旅纵横落地提示，都是 App 自己写进通知的
 * **既成事实**。hook 这些 App 要跟着版本改方法签名，一次升级就哑；读通知只要文案不变
 * 就一直有效，而且同一个通道把地图、火车票、航班三类一起覆盖了。
 *
 * ## 认包名的两条路
 *
 * 先查已知包名（快），查不到再按**应用名**判断（`地图 / 导航 / 铁路 / 12306 / 航旅 /
 * 飞常准 / 打车 / 火车票 / 机票`）。后者是刻意的：包名会改、渠道包会换，
 * 但用户在桌面上看到的名字基本不变，按名字认更扛折腾。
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
        "地图", "导航", "铁路", "12306", "航旅", "飞常准", "打车", "出行", "火车票", "机票", "航班"
    )

    /** 到达文案。刻意只认**到达语义**，不认「即将到达 / 前方到站」这种预告。 */
    private val ARRIVE_WORDS = listOf(
        "已到达目的地", "到达目的地", "已到达终点", "导航结束", "已结束导航",
        "已到站", "到站了", "站到了", "终点站到了", "已抵达", "已降落", "落地了", "已到达"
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
        if (ARRIVE_WORDS.none { body.contains(it) }) return null
        return when {
            body.contains("机场") || body.contains("航站楼")
                    || body.contains("降落") || body.contains("落地")
                    || body.contains("航班") -> JourneyEndPolicy.Kind.AIR
            body.contains("站") || body.contains("铁路") || body.contains("列车")
                    || body.contains("高铁") -> JourneyEndPolicy.Kind.RAIL
            else -> JourneyEndPolicy.Kind.CAR
        }
    }
}
