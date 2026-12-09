package com.example.parsecdemo;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * 快捷组合键列表管理弹窗：支持新增、点击编辑、上移/下移调序、删除与恢复默认。
 */
final class ShortcutManagerDialog {
    private static final int MAX_LIST_HEIGHT_DP = 320;
    private static final int ACTION_BTN_SIZE_DP = 34;

    private final Context ctx;
    private final Settings settings;
    private final Runnable onChanged;
    private List<ShortcutPresets.Shortcut> items;
    private LinearLayout listContainer;

    private ShortcutManagerDialog(Context ctx, Settings settings, Runnable onChanged) {
        this.ctx = ctx;
        this.settings = settings;
        this.onChanged = onChanged;
        this.items = new ArrayList<>(settings.shortcuts());
    }

    static void show(Context ctx, Settings settings, Runnable onChanged) {
        new ShortcutManagerDialog(ctx, settings, onChanged).openManager();
    }

    private void openManager() {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(4));

        root.addView(buildTopActions());

        ScrollView scroll = new ScrollView(ctx);
        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(MAX_LIST_HEIGHT_DP));
        scrollLp.topMargin = dp(8);
        root.addView(scroll, scrollLp);

        renderList();

        new MaterialAlertDialogBuilder(ctx)
                .setTitle("管理快捷组合键")
                .setView(root)
                .setPositiveButton("完成", null)
                .show();
    }

    private LinearLayout buildTopActions() {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        MaterialButton addBtn = new MaterialButton(ctx);
        addBtn.setText("+ 新增快捷键");
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        addBtn.setOnClickListener(v -> ShortcutEditorDialog.show(ctx, null,
                created -> commitAndRefresh(ShortcutPresets.withAdded(items, created))));
        bar.addView(addBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialButton resetBtn = new MaterialButton(ctx, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        resetBtn.setText("恢复默认");
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        resetBtn.setOnClickListener(v -> confirmReset());
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetLp.leftMargin = dp(8);
        bar.addView(resetBtn, resetLp);
        return bar;
    }

    private void confirmReset() {
        new MaterialAlertDialogBuilder(ctx)
                .setTitle("恢复默认快捷键")
                .setMessage("将清空自定义项并恢复内置 Windows 快捷组合键与默认顺序，确认继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (d, w) -> {
                    settings.resetShortcuts();
                    items = new ArrayList<>(settings.shortcuts());
                    renderList();
                    if (onChanged != null) onChanged.run();
                    Toast.makeText(ctx, "已恢复默认快捷组合键", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void renderList() {
        listContainer.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("暂无快捷组合键，点击上方“+ 新增快捷键”添加");
            empty.setTextColor(MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(32), 0, dp(32));
            listContainer.addView(empty);
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            listContainer.addView(buildItemRow(i, items.get(i)));
        }
    }

    private View buildItemRow(final int index, final ShortcutPresets.Shortcut shortcut) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(6), dp(6), dp(6));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setColor(MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorSurfaceContainerHigh));
        cardBg.setCornerRadius(dp(12));
        row.setBackground(cardBg);

        row.addView(buildItemInfo(index, shortcut),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(miniActionButton("↑", index > 0, () -> commitAndRefresh(
                ShortcutPresets.move(items, index, index - 1))));
        row.addView(miniActionButton("↓", index < items.size() - 1, () -> commitAndRefresh(
                ShortcutPresets.move(items, index, index + 1))));
        row.addView(miniActionButton("×", true, () -> commitAndRefresh(
                ShortcutPresets.withRemoved(items, index))));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    private LinearLayout buildItemInfo(final int index, final ShortcutPresets.Shortcut shortcut) {
        LinearLayout info = new LinearLayout(ctx);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClickable(true);
        info.setOnClickListener(v -> ShortcutEditorDialog.show(ctx, shortcut,
                edited -> commitAndRefresh(ShortcutPresets.withReplaced(items, index, edited))));

        TextView title = new TextView(ctx);
        title.setText(shortcut.label);
        title.setTextColor(MaterialUi.color(ctx, com.google.android.material.R.attr.colorOnSurface));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        info.addView(title);

        TextView combo = new TextView(ctx);
        combo.setText(ShortcutPresets.formatCombo(shortcut.modMask, shortcut.keyCode) + " · 点击编辑");
        combo.setTextColor(MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
        combo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        info.addView(combo);
        return info;
    }

    private View miniActionButton(String symbol, boolean enabled, Runnable onClick) {
        TextView btn = new TextView(ctx);
        btn.setText(symbol);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setTextColor(MaterialUi.color(ctx, enabled
                ? com.google.android.material.R.attr.colorOnSurface
                : com.google.android.material.R.attr.colorOutlineVariant));
        btn.setEnabled(enabled);
        btn.setClickable(enabled);
        if (enabled) btn.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                dp(ACTION_BTN_SIZE_DP), dp(ACTION_BTN_SIZE_DP));
        lp.leftMargin = dp(2);
        btn.setLayoutParams(lp);
        return btn;
    }

    private void commitAndRefresh(List<ShortcutPresets.Shortcut> next) {
        items = new ArrayList<>(next);
        settings.shortcuts(items);
        renderList();
        if (onChanged != null) onChanged.run();
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
