package app.naghola.proxy;

import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import java.util.function.IntConsumer;

final class SwipePager extends FrameLayout {
    private final int slop;
    private final IntConsumer turn;
    private float downX, downY;
    private boolean consuming, exempt;
    private View horizontalStrip;

    SwipePager(Context context, IntConsumer turn) {
        super(context);
        this.turn = turn;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    void horizontalStrip(View strip) { horizontalStrip = strip; }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                consuming = false;
                exempt = false;
                if (horizontalStrip != null && horizontalStrip.isShown()) {
                    Rect bounds = new Rect();
                    if (horizontalStrip.getGlobalVisibleRect(bounds)) {
                        exempt = bounds.contains((int) event.getRawX(), (int) event.getRawY());
                    }
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (exempt || event.getPointerCount() != 1) return false;
                float horizontal = Math.abs(event.getX() - downX);
                float vertical = Math.abs(event.getY() - downY);
                consuming = horizontal > slop * 2 && horizontal > vertical * 1.5f;
                return consuming;
            default: return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!consuming && event.getActionMasked() == MotionEvent.ACTION_MOVE && !exempt) {
            float horizontal = Math.abs(event.getX() - downX);
            consuming = horizontal > slop * 2 && horizontal > Math.abs(event.getY() - downY) * 1.5f;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            float dx = event.getX() - downX;
            float threshold = Math.max(slop * 4f, getWidth() * 0.12f);
            if (consuming && Math.abs(dx) >= threshold) turn.accept(dx < 0 ? 1 : -1);
            consuming = false;
        } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) consuming = false;
        return true;
    }
}
