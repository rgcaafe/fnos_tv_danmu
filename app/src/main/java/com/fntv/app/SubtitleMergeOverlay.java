package com.fntv.app;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.android.exoplayer2.text.Cue;

import java.util.ArrayList;
import java.util.List;

/**
 * 双语字幕合并覆层
 * 严格按时间匹配：连续两次 onCues 在极短时间内交替出现不同文本 → 合并显示
 */
public class SubtitleMergeOverlay {

    private static final long MATCH_WINDOW_MS = 80;
    private static final float BASE_TEXT_SIZE_SP = 22f;
    private final TextView overlay;
    private final FrameLayout parent;
    private List<CharSequence> prevTexts = new ArrayList<>();
    private long prevCueTime = 0;
    private boolean hasMerged = false;
    private boolean enabled = true;
    private View subtitleView; // ExoPlayer 原版字幕视图
    private float positionFraction = 0.02f; // 距底部高度占屏幕高度的比例
    private float sizeScale = 1f;           // 字幕字号缩放
    private float appliedSizeScale = -1f;
    private int appliedMaxWidth = -1;

    public SubtitleMergeOverlay(FrameLayout parent) {
        this.parent = parent;
        overlay = new TextView(parent.getContext());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        overlay.setLayoutParams(lp);
        overlay.setTextColor(Color.WHITE);
        overlay.setTextSize(BASE_TEXT_SIZE_SP);
        overlay.setShadowLayer(3, 0, 2, Color.BLACK);
        overlay.setGravity(Gravity.CENTER);
        overlay.setVisibility(View.GONE);
        overlay.setLineSpacing(6, 1);
        int pad = (int) (16 * parent.getResources().getDisplayMetrics().density);
        overlay.setPadding(pad, 0, pad, 0);
        parent.addView(overlay, 1); // 插入在 PlayerView 之后、UI 控件之前
        // 横竖屏/窗口尺寸变化后重新计算底部偏移
        parent.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyStyle());
        applyStyle();
    }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public TextView getView() { return overlay; }
    /** 设置 ExoPlayer 原版字幕视图，图形字幕退回原版渲染 */
    public void setSubtitleView(View v) { this.subtitleView = v; }
    public View getSubtitleView() { return subtitleView; }

    /**
     * 设置字幕位置与大小。
     * @param positionFraction 字幕底部距屏幕底部的比例（0~0.45）
     * @param sizeScale 字号缩放（0.5~2.0，1.0 为默认）
     */
    public void setStyle(float positionFraction, float sizeScale) {
        this.positionFraction = Math.max(0f, Math.min(0.45f, positionFraction));
        this.sizeScale = Math.max(0.5f, Math.min(2.0f, sizeScale));
        applyStyle();
    }

    private void applyStyle() {
        if (appliedSizeScale != sizeScale) {
            overlay.setTextSize(BASE_TEXT_SIZE_SP * sizeScale);
            appliedSizeScale = sizeScale;
        }
        ViewGroup.LayoutParams raw = overlay.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
        int height = parent.getHeight() > 0
                ? parent.getHeight()
                : parent.getResources().getDisplayMetrics().heightPixels;
        int width = parent.getWidth() > 0
                ? parent.getWidth()
                : parent.getResources().getDisplayMetrics().widthPixels;
        int bottomMargin = Math.round(height * positionFraction);
        if (lp.bottomMargin != bottomMargin || lp.gravity != (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL)) {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.bottomMargin = bottomMargin;
            overlay.setLayoutParams(lp);
        }
        int maxWidth = width - (int) (48 * parent.getResources().getDisplayMetrics().density);
        if (maxWidth > 0 && appliedMaxWidth != maxWidth) {
            overlay.setMaxWidth(maxWidth);
            appliedMaxWidth = maxWidth;
        }
    }

    /** 是否有图形字幕（PGS/DVB 等，text=null） */
    public boolean hasBitmapCue(List<Cue> cues) {
        if (cues == null) return false;
        for (Cue c : cues) {
            if (c.text == null && c.bitmap != null) return true;
        }
        return false;
    }

    public void onNewCues(List<Cue> cues) {
        if (!enabled || cues == null) return;
        if (cues.isEmpty()) { clear(); return; }

        // 图形字幕 → 显示原版 SubtitleView，隐藏覆层
        if (hasBitmapCue(cues)) {
            if (subtitleView != null) subtitleView.setVisibility(View.VISIBLE);
            overlay.setVisibility(View.GONE);
            return;
        }
        // 文字字幕 → 隐藏原版 SubtitleView，使用覆层
        if (subtitleView != null) subtitleView.setVisibility(View.GONE);

        long now = System.currentTimeMillis();
        List<CharSequence> curTexts = new ArrayList<>();
        for (Cue c : cues) {
            if (c.text != null && c.text.length() > 0) curTexts.add(c.text);
        }
        if (curTexts.isEmpty()) { clear(); return; }
        if (textsEqual(prevTexts, curTexts)) return;

        long gap = now - prevCueTime;

        if (gap < MATCH_WINDOW_MS && !prevTexts.isEmpty() && !hasMerged) {
            StringBuilder sb = new StringBuilder();
            for (CharSequence t : prevTexts) { sb.append(t).append("\n"); }
            for (CharSequence t : curTexts) { sb.append(t).append("\n"); }
            if (sb.length() > 0) sb.setLength(sb.length() - 1);
            overlay.setText(sb.toString());
            overlay.setVisibility(View.VISIBLE);
            hasMerged = true;
        } else {
            StringBuilder sb = new StringBuilder();
            for (CharSequence t : curTexts) { sb.append(t).append("\n"); }
            if (sb.length() > 0) sb.setLength(sb.length() - 1);
            overlay.setText(sb.toString());
            overlay.setVisibility(View.VISIBLE);
            hasMerged = false;
        }

        prevTexts = curTexts;
        prevCueTime = now;
    }

    public void clear() {
        prevTexts.clear();
        prevCueTime = 0;
        hasMerged = false;
        overlay.setVisibility(View.GONE);
    }

    private boolean textsEqual(List<CharSequence> a, List<CharSequence> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).toString().equals(b.get(i).toString())) return false;
        }
        return true;
    }
}
