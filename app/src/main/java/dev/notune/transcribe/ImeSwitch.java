package dev.notune.transcribe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.widget.CompoundButton;

import com.google.android.material.color.MaterialColors;

/**
 * Small on/off switch for the keyboard panel.
 *
 * <p>The platform and Material switches are too tall for a 22 dp row, so the
 * track and thumb are drawn here. Behaviour, accessibility and change events
 * still come from {@link CompoundButton}.
 */
public class ImeSwitch extends CompoundButton {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int trackOn;
    private final int trackOff;
    private final int thumbOn;
    private final int thumbOff;
    private final float inset;

    public ImeSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
        setBackground(null);
        setClickable(true);
        setFocusable(true);
        trackOn = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, 0xFF2F6BFF);
        trackOff = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE3E4E9);
        thumbOn = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
        thumbOff = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF8A8C96);
        inset = dp(3f);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension((int) dp(38f), (int) dp(22f));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float h = getHeight();
        float w = getWidth();
        float radius = h / 2f;
        trackPaint.setColor(isChecked() ? trackOn : trackOff);
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, trackPaint);

        float thumbRadius = radius - inset;
        float cx = isChecked() ? w - radius : radius;
        thumbPaint.setColor(isChecked() ? thumbOn : thumbOff);
        canvas.drawCircle(cx, radius, thumbRadius, thumbPaint);
    }

    @Override
    public void setChecked(boolean checked) {
        super.setChecked(checked);
        invalidate();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
