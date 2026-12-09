package com.example.parsecdemo;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 键盘辅助条上行的快捷组合键栏：左侧横向滚动预设/自定义快捷键，右侧固定“编辑”入口。
 */
final class ShortcutBarRow extends LinearLayout {
    static final int PILL_HEIGHT_DP = 32;
    static final int ROW_PAD_V_DP   = 4;
    static final int HEIGHT_DP      = PILL_HEIGHT_DP + ROW_PAD_V_DP * 2;
    private static final int RIPPLE_ALPHA_MASK = 0x26000000;

    interface Listener {
        void onShortcut(ShortcutPresets.Shortcut shortcut);
        void onEditShortcuts();
    }

    private final Listener listener;
    private final LinearLayout pillContainer;

    ShortcutBarRow(Context ctx, Listener listener) {
        super(ctx);
        this.listener = listener;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);

        pillContainer = new LinearLayout(ctx);
        pillContainer.setOrientation(HORIZONTAL);
        pillContainer.setGravity(Gravity.CENTER_VERTICAL);
        pillContainer.setPadding(dp(6), dp(ROW_PAD_V_DP), dp(6), dp(ROW_PAD_V_DP));

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.addView(pillContainer);
        addView(scroll, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        addDivider(this, dp(20));
        addView(buildEditButton(ctx));
        setShortcuts(ShortcutPresets.WINDOWS_SHORTCUTS);
    }

    /** 更新显示的快捷组合键及顺序。 */
    void setShortcuts(List<ShortcutPresets.Shortcut> shortcuts) {
        pillContainer.removeAllViews();
        if (shortcuts == null) return;
        for (int i = 0; i < shortcuts.size(); i++) {
            ShortcutPresets.Shortcut shortcut = shortcuts.get(i);
            if (i > 0 && shortcut.groupStart) addDivider(pillContainer, dp(18));
            addShortcutPill(shortcut);
        }
    }

    private void addShortcutPill(final ShortcutPresets.Shortcut shortcut) {
        Context ctx = getContext();
        int bgColor = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorSecondaryContainer);
        int fgColor = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOnSecondaryContainer);
        TextView pill = createPill(ctx, shortcut.label, shortcut.description, bgColor, fgColor);
        pill.setOnClickListener(v -> listener.onShortcut(shortcut));
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(PILL_HEIGHT_DP));
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        pillContainer.addView(pill, lp);
    }

    private View buildEditButton(Context ctx) {
        int bgColor = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorTertiaryContainer);
        int fgColor = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOnTertiaryContainer);
        TextView btn = createPill(ctx, "编辑", "自定义与排序快捷组合键", bgColor, fgColor);
        btn.setOnClickListener(v -> listener.onEditShortcuts());
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(PILL_HEIGHT_DP));
        lp.rightMargin = dp(6);
        btn.setLayoutParams(lp);
        return btn;
    }

    private TextView createPill(Context ctx, String text, String desc, int bgColor, int fgColor) {
        int rippleColor = MaterialUi.color(ctx, com.google.android.material.R.attr.colorOnSurface);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(bgColor);
        shape.setCornerRadius(dp(16));

        TextView pill = new TextView(ctx);
        pill.setText(text);
        pill.setContentDescription(desc);
        pill.setTextColor(fgColor);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(11), 0, dp(11), 0);
        pill.setBackground(new RippleDrawable(
                ColorStateList.valueOf((rippleColor & 0x00FFFFFF) | RIPPLE_ALPHA_MASK), shape, null));
        pill.setClickable(true);
        // 禁止抢占隐藏输入框焦点，避免点击快捷键时断开软键盘。
        pill.setFocusable(false);
        pill.setFocusableInTouchMode(false);
        return pill;
    }

    private void addDivider(LinearLayout parent, int heightPx) {
        View divider = new View(getContext());
        divider.setBackgroundColor(MaterialUi.color(getContext(),
                com.google.android.material.R.attr.colorOutlineVariant));
        LayoutParams lp = new LayoutParams(dp(1), heightPx);
        lp.leftMargin = dp(6);
        lp.rightMargin = dp(6);
        parent.addView(divider, lp);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
