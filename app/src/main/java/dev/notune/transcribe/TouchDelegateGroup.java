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
 *
 * <p>Rectangles are computed after layout and recomputed whenever the parent
 * changes size, because before the first layout every child reports an empty
 * bounds and every hit area would sit in the corner.
 */
public class TouchDelegateGroup extends TouchDelegate {

    private static final class Target {
        final ViewGroup parent;
        final View child;
        final int minPx;

        Target(ViewGroup parent, View child, int minPx) {
            this.parent = parent;
            this.child = child;
            this.minPx = minPx;
        }
    }

    private final List<Target> targets = new ArrayList<>();
    private final List<TouchDelegate> delegates = new ArrayList<>();
    private View installedOn;

    public TouchDelegateGroup(View parent) {
        super(new Rect(), parent);
    }

    /** Expands the child's hit rectangle to at least minSize dp in both axes. */
    public void add(ViewGroup parent, View child, int minSizeDp) {
        if (child == null || parent == null) return;
        int min = Math.round(minSizeDp * child.getResources().getDisplayMetrics().density);
        targets.add(new Target(parent, child, min));
    }

    /** Installs the group on the given parent, if anything was added. */
    public void install(View parent) {
        if (targets.isEmpty()) return;
        installedOn = parent;
        parent.setTouchDelegate(this);
        parent.addOnLayoutChangeListener((v, left, top, right, bottom,
                                          oldLeft, oldTop, oldRight, oldBottom) -> rebuild());
        parent.post(this::rebuild);
    }

    private void rebuild() {
        if (installedOn == null) return;
        delegates.clear();
        for (Target target : targets) {
            // Hidden actions keep their last measured size but are not on
            // screen; a hit area for them would fire invisible buttons.
            if (target.child.getVisibility() != View.VISIBLE) continue;
            // A fresh rectangle per target: TouchDelegate keeps the instance,
            // so a shared one would give every delegate the last child's area.
            Rect bounds = new Rect();
            // offsetDescendantRectToMyCoords only shifts a rectangle, so it
            // has to start from the child's own drawing rect, not empty.
            target.child.getDrawingRect(bounds);
            target.parent.offsetDescendantRectToMyCoords(target.child, bounds);
            if (bounds.isEmpty()) continue;
            int dx = Math.max(0, (target.minPx - bounds.width()) / 2);
            int dy = Math.max(0, (target.minPx - bounds.height()) / 2);
            bounds.inset(-dx, -dy);
            delegates.add(new TouchDelegate(bounds, target.child));
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        for (TouchDelegate delegate : delegates) {
            if (delegate.onTouchEvent(event)) return true;
        }
        return false;
    }
}
