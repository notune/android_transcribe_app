package dev.notune.transcribe;

import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * Lets several small controls share one parent for touch expansion.
 *
 * <p>{@link View#setTouchDelegate} accepts a single delegate per parent, so a
 * row of small icons cannot each install its own. This delegate holds a list of
 * rectangles and routes a touch to the first matching view, which keeps the
 * visible layout compact while the hit area stays 44 dp.
 */
public class TouchDelegateGroup extends TouchDelegate {

    private final List<TouchDelegate> delegates = new ArrayList<>();

    public TouchDelegateGroup(View parent) {
        super(new Rect(), parent);
    }

    /** Expands the child's hit rectangle to at least minSize dp in both axes. */
    public void add(ViewGroup parent, View child, int minSizeDp) {
        if (child == null || parent == null) return;
        Rect rect = new Rect();
        parent.offsetDescendantRectToMyCoords(child, rect);
        int min = Math.round(minSizeDp * child.getResources().getDisplayMetrics().density);
        int dx = Math.max(0, (min - rect.width()) / 2);
        int dy = Math.max(0, (min - rect.height()) / 2);
        rect.inset(-dx, -dy);
        delegates.add(new TouchDelegate(rect, child));
    }

    /** Installs the group on the given parent, if anything was added. */
    public void install(View parent) {
        if (!delegates.isEmpty()) parent.setTouchDelegate(this);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        for (TouchDelegate delegate : delegates) {
            if (delegate.onTouchEvent(event)) return true;
        }
        return false;
    }
}
