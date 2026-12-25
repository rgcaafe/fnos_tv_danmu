package com.fntv.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.util.AttributeSet;
import androidx.appcompat.widget.AppCompatImageView;

public class RoundedImageView extends AppCompatImageView {
    private float radius = 10;
    private Path clipPath;
    private RectF rect;
    private boolean drawPoster;
    private final Paint posterPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix posterMatrix = new Matrix();
    private Bitmap posterBitmap;
    private BitmapShader posterShader;

    public RoundedImageView(Context c) { this(c, null); }
    public RoundedImageView(Context c, AttributeSet a) { this(c, a, 0); }
    public RoundedImageView(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        // 软件层裁剪圆角才有抗锯齿，硬件层会在角上留下黑边
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void setCornerRadius(float dp) {
        radius = dp * getResources().getDisplayMetrics().density;
    }

    /** 直接按像素设置圆角，保证和描边框的圆角完全一致 */
    public void setCornerRadiusPx(float px) {
        radius = px;
    }

    /**
     * 列表海报直接绘制圆角，避开旧电视软件图层的透明区域露黑。
     * 直绘固定按 CENTER_CROP 居中填空，调用方需保持 scaleType 为 CENTER_CROP。
     */
    public void usePosterDrawing() {
        drawPoster = true;
        setLayerType(LAYER_TYPE_NONE, null);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        rect = new RectF(0, 0, w, h);
        clipPath = new Path();
        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
    }

    @Override
    public void draw(Canvas canvas) {
        if (drawPoster && rect != null) {
            drawPoster(canvas);
            return;
        }
        int saved = canvas.save();
        if (clipPath != null) {
            canvas.clipPath(clipPath);
        }
        super.draw(canvas);
        canvas.restoreToCount(saved);
    }

    private void drawPoster(Canvas canvas) {
        if (rect.isEmpty()) {
            return;
        }
        Bitmap bitmap = getDrawable() instanceof BitmapDrawable
                ? ((BitmapDrawable) getDrawable()).getBitmap() : null;
        if (bitmap != posterBitmap) {
            posterBitmap = bitmap;
            posterShader = bitmap == null || bitmap.isRecycled()
                    || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0
                    ? null
                    : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
        if (getBackground() instanceof ColorDrawable) {
            posterPaint.setShader(null);
            posterPaint.setColorFilter(null);
            posterPaint.setColor(((ColorDrawable) getBackground()).getColor());
            canvas.drawRoundRect(rect, radius, radius, posterPaint);
        }
        if (posterShader == null) {
            return;
        }
        // 与列表的 CENTER_CROP 一致，按比例填满并居中裁切。
        float scale = Math.max(rect.width() / bitmap.getWidth(), rect.height() / bitmap.getHeight());
        posterMatrix.setScale(scale, scale);
        posterMatrix.postTranslate(Math.round((rect.width() - bitmap.getWidth() * scale) / 2f),
                Math.round((rect.height() - bitmap.getHeight() * scale) / 2f));
        posterShader.setLocalMatrix(posterMatrix);
        posterPaint.setShader(posterShader);
        posterPaint.setAlpha(getImageAlpha());
        posterPaint.setColorFilter(getColorFilter());
        canvas.drawRoundRect(rect, radius, radius, posterPaint);
    }
}
