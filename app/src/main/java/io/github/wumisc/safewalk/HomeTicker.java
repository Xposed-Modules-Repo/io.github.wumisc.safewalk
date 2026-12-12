package io.github.wumisc.safewalk;

import android.content.ContentResolver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

/**
 * 首页标题下那行「动态文字」的轮播器。
 *
 * <p>为什么不用 Handler 里 setText 硬切：文字长度不同，直接换字会有一次跳变；
 * 这里做的是「淡出 → 换字 → 淡入 + 4dp 上浮归位」，视觉上是同一行在换气，
 * 不会让人觉得页面在闪。配合布局里的 {@code minLines="2"}，高度恒为两行，
 * 下面的卡片不会被顶得上下抖。
 *
 * <p>三条硬约束（都是踩过的坑）：
 * <ul>
 *   <li><b>必须能停</b>：{@link #stop()} 在 onPause 调用，后台不留 Handler 定时器 ——
 *       这个页面天天开，每 5 秒一次唤醒没有意义，也违背模块自己的省电口径。</li>
 *   <li><b>尊重系统「移除动画」</b>：开发者选项或无动画模式下一律不播动画，
 *       直接换字，避免在低端机上靠动画掉帧。</li>
 *   <li><b>不打扰读屏</b>：不做 live region 播报，只在用户聚焦时读当前这一句；
 *       换字过程中的中间态不会触发播报。</li>
 * </ul>
 *
 * <p>纯 View 逻辑、不碰业务状态，所以可以在 Robolectric 里直接单测。
 */
public final class HomeTicker {

    /** 默认停留时长：两行字读完约 3 秒，留 2 秒缓冲，不至于催人。 */
    public static final long DEFAULT_INTERVAL_MS = 5_200L;

    private static final long FADE_OUT_MS = 170L;
    private static final long FADE_IN_MS = 230L;

    private final TextView view;
    private final String[] lines;
    private final long intervalMs;
    private final boolean animate;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int index;
    private boolean running;

    private final Runnable advanceTask = this::advance;

    public HomeTicker(TextView view, String[] lines) {
        this(view, lines, DEFAULT_INTERVAL_MS, true);
    }

    public HomeTicker(TextView view, String[] lines, long intervalMs, boolean animate) {
        this.view = view;
        this.lines = lines == null ? new String[0] : lines;
        this.intervalMs = Math.max(1_200L, intervalMs);
        this.animate = animate;
    }

    /**
     * 系统是否允许动画。{@code animator_duration_scale == 0} 表示用户关了动画
     * （省电 / 无障碍 / 开发者选项都有可能），此时不要播任何过渡。
     */
    public static boolean animationsAllowed(ContentResolver cr) {
        if (cr == null) return true;
        try {
            return Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 开始轮播：总是从第一条开始，避免用户每次回到首页看到的是随机一句。 */
    public void start() {
        if (lines.length == 0) return;
        handler.removeCallbacks(advanceTask);
        running = true;
        index = 0;
        view.animate().cancel();
        view.setAlpha(1f);
        view.setTranslationY(0f);
        view.setText(lines[0]);
        scheduleNext();
    }

    /** 停止轮播：离开页面就调，之后不会再有任何延时任务。 */
    public void stop() {
        running = false;
        handler.removeCallbacks(advanceTask);
        view.animate().cancel();
        view.setAlpha(1f);
        view.setTranslationY(0f);
    }

    public boolean isRunning() {
        return running;
    }

    /** 当前显示第几条（从 0 起），测试与诊断用。 */
    public int index() {
        return index;
    }

    /** 立即切到下一条：无障碍「跳过」或测试用，不等定时器。 */
    public void next() {
        if (lines.length == 0) return;
        advance();
    }

    private void scheduleNext() {
        handler.removeCallbacks(advanceTask);
        if (!running || lines.length <= 1) return;
        handler.postDelayed(advanceTask, intervalMs);
    }

    private void advance() {
        if (!running || lines.length == 0) return;
        index = (index + 1) % lines.length;
        final String text = lines[index];
        if (!animate) {
            view.setText(text);
            scheduleNext();
            return;
        }
        final float lift = view.getResources().getDisplayMetrics().density * 4f;
        view.animate().cancel();
        view.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction(() -> {
            if (!running) {
                view.setAlpha(1f);
                return;
            }
            view.setText(text);
            view.setTranslationY(lift);
            view.animate().alpha(1f).translationY(0f).setDuration(FADE_IN_MS)
                    .withEndAction(this::scheduleNext).start();
        }).start();
    }

    /** 供布局里那条 TextView 做无障碍描述：一眼能读出「还有几条」。 */
    public static CharSequence accessibilitySummary(String[] lines) {
        if (lines == null || lines.length == 0) return "";
        StringBuilder sb = new StringBuilder(lines[0]);
        if (lines.length > 1) sb.append("（共 ").append(lines.length).append(" 条说明，会轮换）");
        return sb;
    }

    /** 空实现兜底：某些 ROM 会把 animate() 的 endAction 丢掉，这里保证不会卡在半透明。 */
    void ensureVisible() {
        if (view.getAlpha() < 1f) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setVisibility(View.VISIBLE);
        }
    }
}
