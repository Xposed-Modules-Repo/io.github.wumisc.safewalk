package io.github.wumisc.safewalk

import android.view.Gravity

/**
 * 角落小窗的横/竖屏安全区定位策略（纯函数，不依赖 WindowManager，便于 JVM 单测）。
 *
 * 历史实现直接拿整屏尺寸算窗口大小，再用 `gravity = 四角 + x/y = 边距` 交给系统。
 * 这有两个横竖屏都会暴露的问题：
 *  1. 横屏的刘海/挖孔、侧边导航栏，以及竖屏的状态栏/手势条属于系统安全区；
 *     窗口尺寸不看安全区，调大短边或边距后可能顶进这些区域甚至出界。
 *  2. 边距乘以固定值直接作为 x/y，超大边距会把窗口推出可用区域。
 *
 * 这里统一把「整屏边界 + 四边安全区 + 边距」折算成真正可用的安全矩形：
 *  · 窗口按原宽高比等比缩小到能完整放进安全矩形（绝不裁成正方形，也不拉变形）；
 *  · 四个角在安全矩形内部按 [corner] 停靠，横竖屏旋转后仍落在同一个逻辑角；
 *  · 边距在剩余空间内取较小值，绝不把窗口顶出安全区。
 *
 * 运行时窗口本身已通过 `fitInsetsTypes(systemBars | displayCutout)` 让系统的
 * 布局坐标系以同一块安全矩形为基准，因此 [Placement.x]/[Placement.y] 直接是
 * 相对安全矩形边缘的边距；[Placement.gravity] 保留四角重力语义（START/END 随 RTL）。
 */
object PreviewWindowPlacementPolicy {

    class Placement constructor(
        @JvmField val width: Int,
        @JvmField val height: Int,
        @JvmField val gravity: Int,
        @JvmField val x: Int,
        @JvmField val y: Int,
        /** 是否因为安全区不足而等比缩过尺寸 */
        @JvmField val fitted: Boolean
    )

    /**
     * 计算小窗最终尺寸与停靠参数。
     *
     * @param screenW/screenH 整屏物理像素（不含方向假设，调用方给当前朝向的值）
     * @param insetLeft/insetTop/insetRight/insetBottom 状态栏、导航栏、挖孔等安全区
     * @param marginPx 用户设置的边距（px，非负）
     * @param requestedW/requestedH 按朝向和用户短边算出的期望尺寸（已做竖向高度上限裁剪）
     * @param corner [io.github.wumisc.safewalk.RearCameraOverlay] 的四个 CORNER 常量
     */
    @JvmStatic
    fun place(
        screenW: Int,
        screenH: Int,
        insetLeft: Int,
        insetTop: Int,
        insetRight: Int,
        insetBottom: Int,
        marginPx: Int,
        requestedW: Int,
        requestedH: Int,
        corner: String
    ): Placement {
        val sw = screenW.coerceAtLeast(1)
        val sh = screenH.coerceAtLeast(1)
        val safeLeft = insetLeft.coerceIn(0, sw - 1)
        val safeTop = insetTop.coerceIn(0, sh - 1)
        val safeRight = (sw - insetRight.coerceIn(0, sw - 1)).coerceAtLeast(safeLeft + 1)
        val safeBottom = (sh - insetBottom.coerceIn(0, sh - 1)).coerceAtLeast(safeTop + 1)
        val safeW = safeRight - safeLeft
        val safeH = safeBottom - safeTop

        val margin = marginPx.coerceAtLeast(0)

        var w = requestedW.coerceAtLeast(1)
        var h = requestedH.coerceAtLeast(1)
        // 先按安全矩形本身等比收缩窗口（优先保住用户调的窗口大小）；
        // 只有窗口比整个安全区还大时才缩，缩完再拿剩余空间去夹边距。
        val scale = minOf(1f, safeW / w.toFloat(), safeH / h.toFloat())
        val fitted = scale < 1f
        if (fitted) {
            // 向下取整并至少 1px：宁可少 1px，也绝不因为四舍五入多 1px 出界。
            w = kotlin.math.max(1, kotlin.math.floor(w * scale).toInt())
            h = kotlin.math.max(1, kotlin.math.floor(h * scale).toInt())
        }
        // 取整后极端小屏仍可能多出 1px，再做一次上限兜底。
        if (w > safeW) w = safeW
        if (h > safeH) h = safeH

        // 边距在剩余空间内夹紧：空间不够时先缩边距，绝不把窗口顶出安全区。
        val finalMarginX = minOf(margin, ((safeW - w) / 2).coerceAtLeast(0))
        val finalMarginY = minOf(margin, ((safeH - h) / 2).coerceAtLeast(0))

        val top = corner == RearCameraOverlay.CORNER_TL || corner == RearCameraOverlay.CORNER_TR
        val start = corner == RearCameraOverlay.CORNER_TL || corner == RearCameraOverlay.CORNER_BL
        val gravity = (if (top) Gravity.TOP else Gravity.BOTTOM) or
                (if (start) Gravity.START else Gravity.END)

        return Placement(w, h, gravity, finalMarginX, finalMarginY, fitted)
    }
}