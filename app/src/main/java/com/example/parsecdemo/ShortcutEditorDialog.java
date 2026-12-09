package com.example.parsecdemo;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

/**
 * 单条快捷组合键的新增/编辑弹窗：支持自定义名称、多选修饰键与选择主按键。
 */
final class ShortcutEditorDialog {

    interface OnSaveListener {
        void onSave(ShortcutPresets.Shortcut shortcut);
    }

    private ShortcutEditorDialog() {}

    static void show(Context ctx, ShortcutPresets.Shortcut existing, OnSaveListener onSave) {
        final int[] modMask = { existing != null ? existing.modMask : ShortcutPresets.MOD_CTRL };
        final int[] keyCode = { existing != null ? existing.keyCode : ShortcutPresets.letter('C') };

        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(ctx, 20), dp(ctx, 12), dp(ctx, 20), dp(ctx, 4));

        EditText nameInput = new EditText(ctx);
        nameInput.setHint("按钮名称（留空则自动使用组合键名）");
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        nameInput.setSingleLine(true);
        if (existing != null) nameInput.setText(existing.label);
        form.addView(nameInput);

        TextView preview = new TextView(ctx);
        preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        preview.setTextColor(MaterialUi.color(ctx, com.google.android.material.R.attr.colorPrimary));
        preview.setPadding(0, dp(ctx, 10), 0, dp(ctx, 6));
        form.addView(preview);

        Runnable syncPreview = () -> preview.setText(
                "当前组合：" + ShortcutPresets.formatCombo(modMask[0], keyCode[0]));
        syncPreview.run();

        form.addView(buildModifierRow(ctx, modMask, syncPreview));
        form.addView(buildKeyPickerButton(ctx, keyCode, syncPreview));

        new MaterialAlertDialogBuilder(ctx)
                .setTitle(existing != null ? "编辑快捷组合键" : "新增快捷组合键")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> onSave.onSave(ShortcutPresets.createCustom(
                        nameInput.getText().toString(), modMask[0], keyCode[0])))
                .show();
    }

    private static LinearLayout buildModifierRow(Context ctx, int[] modMask, Runnable onToggle) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(ctx, 4), 0, dp(ctx, 10));
        int[] bits = {
                ShortcutPresets.MOD_CTRL, ShortcutPresets.MOD_ALT,
                ShortcutPresets.MOD_META, ShortcutPresets.MOD_SHIFT
        };
        String[] names = { "Ctrl", "Alt", "Win", "Shift" };
        for (int i = 0; i < bits.length; i++) {
            row.addView(buildModifierChip(ctx, names[i], bits[i], modMask, onToggle));
        }
        return row;
    }

    private static View buildModifierChip(Context ctx, String text, final int bit,
                                          final int[] modMask, final Runnable onToggle) {
        TextView chip = new TextView(ctx);
        chip.setText(text);
        chip.setGravity(Gravity.CENTER);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(ctx, 16));
        chip.setBackground(bg);

        Runnable applyStyle = () -> {
            boolean active = (modMask[0] & bit) != 0;
            bg.setColor(MaterialUi.color(ctx, active
                    ? com.google.android.material.R.attr.colorPrimary
                    : com.google.android.material.R.attr.colorSurfaceContainerHighest));
            chip.setTextColor(MaterialUi.color(ctx, active
                    ? com.google.android.material.R.attr.colorOnPrimary
                    : com.google.android.material.R.attr.colorOnSurface));
        };
        applyStyle.run();

        chip.setClickable(true);
        chip.setOnClickListener(v -> {
            modMask[0] ^= bit;
            applyStyle.run();
            onToggle.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(ctx, 34), 1f);
        lp.leftMargin = dp(ctx, 3);
        lp.rightMargin = dp(ctx, 3);
        chip.setLayoutParams(lp);
        return chip;
    }

    private static View buildKeyPickerButton(Context ctx, final int[] keyCode, final Runnable onPicked) {
        MaterialButton picker = new MaterialButton(ctx, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        picker.setText("主按键：" + ShortcutPresets.keyName(keyCode[0]));
        picker.setOnClickListener(v -> {
            List<ShortcutPresets.KeyOption> options = ShortcutPresets.KEY_OPTIONS;
            String[] labels = new String[options.size()];
            for (int i = 0; i < options.size(); i++) labels[i] = options.get(i).name;
            new MaterialAlertDialogBuilder(ctx)
                    .setTitle("选择主按键")
                    .setItems(labels, (d, which) -> {
                        keyCode[0] = options.get(which).code;
                        picker.setText("主按键：" + options.get(which).name);
                        onPicked.run();
                    })
                    .show();
        });
        return picker;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
