package app.scanpost;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** The selection is relative to the oriented image, independent of preview size or rotation. */
final class CropView extends View {
    private final Palette palette;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF image = new RectF(), frame = new RectF(), selection;
    private final float density;
    private Bitmap preview;
    private int horizontal, vertical;
    private boolean moving;
    private float lastX, lastY;

    CropView(Context context, RectF selection, Palette palette) {
        super(context);
        this.palette = palette;
        this.selection = selection;
        density = getResources().getDisplayMetrics().density;
        setBackgroundColor(palette.canvas);
        setContentDescription("Crop area");
    }

    void show(Bitmap bitmap) {
        preview = bitmap;
        invalidate();
    }

    void reset() {
        selection.set(0, 0, 1, 1);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (preview == null) return;
        float margin = 16 * density;
        float scale = Math.min((getWidth() - 2 * margin) / preview.getWidth(),
                               (getHeight() - 2 * margin) / preview.getHeight());
        if (scale <= 0) return;
        float w = preview.getWidth() * scale, h = preview.getHeight() * scale;
        image.set(0, 0, w, h);
        image.offset((getWidth() - w) / 2, (getHeight() - h) / 2);
        frame.set(image.left + selection.left * w, image.top + selection.top * h,
                  image.left + selection.right * w, image.top + selection.bottom * h);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        canvas.drawBitmap(preview, null, image, paint);
        paint.setColor(palette.scrim);
        canvas.drawRect(image.left, image.top, image.right, frame.top, paint);
        canvas.drawRect(image.left, frame.bottom, image.right, image.bottom, paint);
        canvas.drawRect(image.left, frame.top, frame.left, frame.bottom, paint);
        canvas.drawRect(frame.right, frame.top, image.right, frame.bottom, paint);
        paint.setColor(palette.frame);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * density);
        canvas.drawRect(frame, paint);
        paint.setStyle(Paint.Style.FILL);
        for (float x : new float[]{frame.left, frame.right}) {
            for (float y : new float[]{frame.top, frame.bottom}) {
                paint.setColor(palette.handle);
                canvas.drawCircle(x, y, 7 * density, paint);
                paint.setColor(palette.frame);
                canvas.drawCircle(x, y, 4 * density, paint);
            }
        }
    }

    private static int nearEdge(float point, float start, float end, float radius) {
        float lo = Math.abs(point - start), hi = Math.abs(point - end);
        if (Math.min(lo, hi) > radius) return 0;
        return lo <= hi ? -1 : 1;
    }

    private static float clamp(float value, float low, float high) {
        return Math.max(low, Math.min(value, high));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (preview == null || image.isEmpty()) return false;
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float radius = 24 * density;
                if (x < frame.left - radius || x > frame.right + radius ||
                    y < frame.top - radius || y > frame.bottom + radius) return false;
                horizontal = nearEdge(x, frame.left, frame.right, radius);
                vertical = nearEdge(y, frame.top, frame.bottom, radius);
                moving = horizontal == 0 && vertical == 0;
                lastX = x; lastY = y;
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                float dx = (x - lastX) / image.width(), dy = (y - lastY) / image.height();
                lastX = x; lastY = y;
                if (moving) {
                    selection.offset(clamp(dx, -selection.left, 1 - selection.right),
                                     clamp(dy, -selection.top, 1 - selection.bottom));
                } else {
                    float minW = Math.min(1, 36 * density / image.width());
                    float minH = Math.min(1, 36 * density / image.height());
                    if (horizontal < 0) selection.left = clamp(selection.left + dx, 0, selection.right - minW);
                    if (horizontal > 0) selection.right = clamp(selection.right + dx, selection.left + minW, 1);
                    if (vertical < 0) selection.top = clamp(selection.top + dy, 0, selection.bottom - minH);
                    if (vertical > 0) selection.bottom = clamp(selection.bottom + dy, selection.top + minH, 1);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }
}
