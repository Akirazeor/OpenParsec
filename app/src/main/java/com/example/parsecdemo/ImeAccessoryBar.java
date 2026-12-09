package com.example.parsecdemo;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 悬浮于软键盘上方的双行键盘辅助条：上行为可自定义/排序的快捷组合键栏，下行为修饰键与功能键栏。
 */
public final class ImeAccessoryBar extends FrameLayout {

    public interface Listener {
        /** 发送单个功能键并套用当前辅助条修饰键状态。 */
        void onSpecialKey(int parsecKey);
        /** 轻点修饰键时立即发送一次按下+释放（如单按 ⊞ 打开开始菜单）。 */
        void onModifierTap(int parsecKey);
        /** 一键发送预设或自定义快捷组合键。 */
        void onShortcut(ShortcutPresets.Shortcut shortcut);
        /** 打开快捷组合键自定义与排序弹窗。 */
        void onEditShortcuts();
        /** 修饰键锁定状态变更通知。 */
        void onModifiersChanged(int modBitmask);
    }

    public static final int MOD_CTRL  = ShortcutPresets.MOD_CTRL;
    public static final int MOD_ALT   = ShortcutPresets.MOD_ALT;
    public static final int MOD_SHIFT = ShortcutPresets.MOD_SHIFT;
    public static final int MOD_META  = ShortcutPresets.MOD_META;

    private static final int DIVIDER_HEIGHT_DP  = 1;
    private static final int KEY_PILL_HEIGHT_DP = 36;
    private static final int KEY_ROW_PAD_V_DP   = 5;
    private static final int KEY_INSERT_CODE    = 73;
    private static final int KEY_F1_CODE        = 58;
    private static final int FUNCTION_KEY_COUNT = 12;

    /** 双行辅助条预估总高度（dp），供 Activity 首次收到 IME inset 时提前留白。 */
    public static final int HEIGHT_DP =
            ShortcutBarRow.HEIGHT_DP + DIVIDER_HEIGHT_DP + (KEY_PILL_HEIGHT_DP + KEY_ROW_PAD_V_DP * 2);

    private final Listener listener;
    private final ShortcutBarRow shortcutRow;
    private int armed = 0;
    private int locked = 0;
    private ModButton ctrlBtn, altBtn, shiftBtn, metaBtn;

    public ImeAccessoryBar(Context ctx, Listener listener) {
        super(ctx);
        this.listener = listener;
        setBackgroundColor(MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorSurfaceContainerHigh));

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);

        shortcutRow = new ShortcutBarRow(ctx, new ShortcutBarRow.Listener() {
            @Override public void onShortcut(ShortcutPresets.Shortcut shortcut) {
                listener.onShortcut(shortcut);
            }
            @Override public void onEditShortcuts() {
                listener.onEditShortcuts();
            }
        });
        container.addView(shortcutRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(buildRowDivider(ctx), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(DIVIDER_HEIGHT_DP)));
        container.addView(buildKeyRow(ctx), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(container, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 刷新快捷组合键按钮与顺序。 */
    public void setShortcuts(List<ShortcutPresets.Shortcut> shortcuts) {
        shortcutRow.setShortcuts(shortcuts);
    }

    private HorizontalScrollView buildKeyRow(Context ctx) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(KEY_ROW_PAD_V_DP), dp(6), dp(KEY_ROW_PAD_V_DP));

        ctrlBtn  = addModifier(row, "Ctrl",  MOD_CTRL);
        altBtn   = addModifier(row, "Alt",   MOD_ALT);
        metaBtn  = addModifier(row, "⊞",     MOD_META);
        shiftBtn = addModifier(row, "Shift", MOD_SHIFT);

        addSeparator(row);
        addSpecialActionKeys(row);
        addSeparator(row);

        for (int i = 0; i < FUNCTION_KEY_COUNT; i++) {
            addAction(row, "F" + (i + 1), KEY_F1_CODE + i);
        }

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(row);
        return scroll;
    }

    private void addSpecialActionKeys(LinearLayout row) {
        addAction(row, "Esc",  KeyMap.KEY_ESCAPE);
        addAction(row, "Tab",  KeyMap.KEY_TAB);
        addAction(row, "←",    KeyMap.KEY_LEFT);
        addAction(row, "↑",    KeyMap.KEY_UP);
        addAction(row, "↓",    KeyMap.KEY_DOWN);
        addAction(row, "→",    KeyMap.KEY_RIGHT);
        addAction(row, "Home", KeyMap.KEY_HOME);
        addAction(row, "End",  KeyMap.KEY_END);
        addAction(row, "PgUp", KeyMap.KEY_PAGEUP);
        addAction(row, "PgDn", KeyMap.KEY_PAGEDOWN);
        addAction(row, "Ins",  KEY_INSERT_CODE);
        addAction(row, "Del",  KeyMap.KEY_DELETE);
    }

    private View buildRowDivider(Context ctx) {
        View divider = new View(ctx);
        divider.setBackgroundColor(MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOutlineVariant));
        return divider;
    }

    public int currentModifiers() { return armed | locked; }

    public void clearLatchedModifiers() {
        armed = 0;
        locked = 0;
        refreshButtons();
        listener.onModifiersChanged(0);
    }

    public void consumeArmedModifiers() {
        if (armed != 0) {
            armed = 0;
            refreshButtons();
            listener.onModifiersChanged(currentModifiers());
        }
    }

    private ModButton addModifier(LinearLayout row, String label, final int bit) {
        ModButton b = new ModButton(getContext(), label);
        final int parsecKey = parsecKeyForBit(bit);
        b.setOnClickListener(v -> {
            if ((locked & bit) != 0) {
                locked &= ~bit;
                refreshButtons();
                listener.onModifiersChanged(currentModifiers());
            } else {
                listener.onModifierTap(parsecKey);
            }
        });
        b.setOnLongClickListener(v -> {
            locked ^= bit;
            armed &= ~bit;
            refreshButtons();
            listener.onModifiersChanged(currentModifiers());
            return true;
        });
        addKeyPill(row, b);
        return b;
    }

    private static int parsecKeyForBit(int bit) {
        switch (bit) {
            case MOD_CTRL:  return ShortcutPresets.PK_LCTRL;
            case MOD_ALT:   return ShortcutPresets.PK_LALT;
            case MOD_SHIFT: return ShortcutPresets.PK_LSHIFT;
            case MOD_META:  return ShortcutPresets.PK_LGUI;
            default:        return 0;
        }
    }

    private void addAction(LinearLayout row, String label, final int parsecKey) {
        ModButton b = new ModButton(getContext(), label);
        b.setOnClickListener(v -> listener.onSpecialKey(parsecKey));
        addKeyPill(row, b);
    }

    private void addKeyPill(LinearLayout row, View pill) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(KEY_PILL_HEIGHT_DP));
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        row.addView(pill, lp);
    }

    private void addSeparator(LinearLayout row) {
        View v = new View(getContext());
        v.setBackgroundColor(MaterialUi.color(getContext(),
                com.google.android.material.R.attr.colorOutlineVariant));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(24));
        lp.leftMargin = dp(6);
        lp.rightMargin = dp(6);
        row.addView(v, lp);
    }

    private void refreshButtons() {
        ctrlBtn.setState((armed & MOD_CTRL) != 0, (locked & MOD_CTRL) != 0);
        altBtn.setState((armed & MOD_ALT) != 0, (locked & MOD_ALT) != 0);
        shiftBtn.setState((armed & MOD_SHIFT) != 0, (locked & MOD_SHIFT) != 0);
        metaBtn.setState((armed & MOD_META) != 0, (locked & MOD_META) != 0);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 三态药丸按键：默认 / 单次预备 / 长按锁定。 */
    private final class ModButton extends FrameLayout {
        private final GradientDrawable bg;
        private final TextView label;
        private final int idleBgColor, idleFgColor;
        private final int armedBgColor, armedFgColor;
        private final int lockedBgColor, lockedFgColor;

        ModButton(Context ctx, String text) {
            super(ctx);
            idleBgColor   = MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorSurfaceContainerHighest);
            idleFgColor   = MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorOnSurface);
            armedBgColor  = MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorPrimaryContainer);
            armedFgColor  = MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorOnPrimaryContainer);
            lockedBgColor = MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorPrimary);
            lockedFgColor = MaterialUi.color(ctx,
                    com.google.android.material.R.attr.colorOnPrimary);

            bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(idleBgColor);
            bg.setCornerRadius(dp(18));
            setBackground(bg);
            setClickable(true);
            setLongClickable(true);
            setFocusable(false);
            setFocusableInTouchMode(false);

            label = new TextView(ctx);
            label.setText(text);
            label.setTextColor(idleFgColor);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setGravity(Gravity.CENTER);
            label.setPadding(dp(14), dp(6), dp(14), dp(6));
            addView(label, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER));
        }

        void setState(boolean armedState, boolean lockedState) {
            if (lockedState) {
                bg.setColor(lockedBgColor);
                label.setTextColor(lockedFgColor);
            } else if (armedState) {
                bg.setColor(armedBgColor);
                label.setTextColor(armedFgColor);
            } else {
                bg.setColor(idleBgColor);
                label.setTextColor(idleFgColor);
            }
        }
    }
}
