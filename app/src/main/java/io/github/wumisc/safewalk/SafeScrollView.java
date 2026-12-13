package io.github.wumisc.safewalk;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

/**
 * 【5.8.7】能真正"接住"竖向手势的 ScrollView。
 *
 * <h3>它解决的两个现象</h3>
 * 用户反馈：「列表滑不动」+「一滑就点到最底下那个诊断日志开关」。
 *
 * <h3>为什么标准 ScrollView 不接</h3>
 * {@code android.widget.ScrollView#onInterceptTouchEvent} 先判断"我还能不能滚"：
 * 内容没超过一屏（{@code canScroll} 为 false）时它**不拦截**，事件继续留在子 View 身上。
 * 结果是：
 * <ul>
 *   <li>手指上下滑，页面纹丝不动（本来就滚不动）；</li>
 *   <li>子 View（那一行可点的开关）拿到了完整 DOWN→MOVE→UP 事件，标准 {@code View}
 *       在 MOVE 超出 slop 后只是取消按压态，**UP 时照样 performClick** —— 于是"滑一下"
 *       变成"点一下"，正好点在那行诊断日志开关上。</li>
 * </ul>
 *
 * <h3>做法</h3>
 * 一旦竖向位移超过 slop（且竖向分量大于横向），就无条件
 * {@code return true} 接管事件流。接管之后系统会给目标子 View 补发
 * {@code ACTION_CANCEL}，它的按压态被清掉、onClick 不会触发。
 * 内容确实超屏时，接管后照常滚动；不足一屏时至少"滑不会变成点"。
 *
 * <p>横向手势一律放行：主界面的左右滑动切页由 Activity 的
 * {@code dispatchTouchEvent} 判定（要求 {@code |dx| > |dy| * 1.5f}），
 * 这里不抢，两条手势不会互相打架。
 */
public class SafeScrollView extends ScrollView {

    private final int touchSlop;

    private float downX;
    private float downY;
    /** 本次手势是否已判定为"竖向拖动" */
    private boolean verticalDrag;

    public SafeScrollView(Context context) {
        this(context, null);
    }

    public SafeScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            verticalDrag = false;
            return super.onInterceptTouchEvent(ev);
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                verticalDrag = false;
                super.onInterceptTouchEvent(ev);
                // DOWN 不抢：万一是点击，得让子 View 先记录按压，点到才有点到的反馈。
                return false;

            case MotionEvent.ACTION_MOVE: {
                float dx = Math.abs(ev.getX() - downX);
                float dy = Math.abs(ev.getY() - downY);
                if (!verticalDrag && dy > touchSlop && dy > dx) {
                    verticalDrag = true;
                }
                if (verticalDrag) {
                    // 先把父类内部状态同步一次（它据此记录 mLastMotionY），再宣称接管。
                    super.onInterceptTouchEvent(ev);
                    return true;
                }
                break;
            }

            default:
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        boolean handled = super.onTouchEvent(ev);
        boolean wasDragging = verticalDrag;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            verticalDrag = false;
        }
        // 内容不足一屏时父类返回 false；但我们已接管过事件流，必须继续消费到底，
        // 否则抬起时事件又会被上抛给父容器，重新出现"滑=点"。
        return handled || wasDragging;
    }

    /** 仅供测试与诊断：本次手势是否被判定为竖向拖动。 */
    boolean isVerticalDragForTest() {
        return verticalDrag;
    }
}
