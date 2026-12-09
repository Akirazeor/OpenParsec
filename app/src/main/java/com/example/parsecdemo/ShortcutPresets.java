package com.example.parsecdemo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 常用 Windows 快捷组合键预设、自定义序列化、排序操作与对称按放分发逻辑。
 */
final class ShortcutPresets {
    static final int MOD_CTRL  = 1 << 0;
    static final int MOD_ALT   = 1 << 1;
    static final int MOD_SHIFT = 1 << 2;
    static final int MOD_META  = 1 << 3;
    static final int MOD_MASK_ALL = MOD_CTRL | MOD_ALT | MOD_SHIFT | MOD_META;

    static final int PK_LCTRL  = 224;
    static final int PK_LSHIFT = 225;
    static final int PK_LALT   = 226;
    static final int PK_LGUI   = 227;
    private static final int KEY_0 = 39;
    private static final int KEY_F1 = 58;
    private static final int KEY_F4 = 61;
    private static final int KEY_PRINTSCREEN = 70;
    private static final int KEY_INSERT = 73;
    private static final int FUNCTION_KEY_COUNT = 12;
    private static final int LETTER_COUNT = 26;
    private static final int DIGIT_1_TO_9_COUNT = 9;
    private static final int SERIALIZED_FIELD_COUNT = 3;

    @FunctionalInterface
    interface KeySender {
        void sendKey(int parsecKey, boolean pressed);
    }

    static final class KeyOption {
        final String name;
        final int code;

        KeyOption(String name, int code) {
            this.name = name;
            this.code = code;
        }
    }

    static final class Shortcut {
        final String label;
        final String description;
        final int modMask;
        final int keyCode;
        final boolean groupStart;

        Shortcut(String label, String description, int modMask, int keyCode, boolean groupStart) {
            this.label = label;
            this.description = description;
            this.modMask = modMask & MOD_MASK_ALL;
            this.keyCode = keyCode;
            this.groupStart = groupStart;
        }
    }

    static final List<KeyOption> KEY_OPTIONS = Collections.unmodifiableList(buildKeyOptions());

    static final List<Shortcut> WINDOWS_SHORTCUTS = Collections.unmodifiableList(Arrays.asList(
            new Shortcut("复制", "复制 (Ctrl+C)", MOD_CTRL, letter('C'), false),
            new Shortcut("粘贴", "粘贴 (Ctrl+V)", MOD_CTRL, letter('V'), false),
            new Shortcut("剪切", "剪切 (Ctrl+X)", MOD_CTRL, letter('X'), false),
            new Shortcut("全选", "全选 (Ctrl+A)", MOD_CTRL, letter('A'), false),
            new Shortcut("撤销", "撤销 (Ctrl+Z)", MOD_CTRL, letter('Z'), false),
            new Shortcut("重做", "重做 (Ctrl+Y)", MOD_CTRL, letter('Y'), false),
            new Shortcut("保存", "保存 (Ctrl+S)", MOD_CTRL, letter('S'), false),
            new Shortcut("查找", "查找 (Ctrl+F)", MOD_CTRL, letter('F'), false),
            new Shortcut("切窗", "切换窗口 (Alt+Tab)", MOD_ALT, KeyMap.KEY_TAB, true),
            new Shortcut("关窗口", "关闭窗口 (Alt+F4)", MOD_ALT, KEY_F4, false),
            new Shortcut("桌面", "显示桌面 (Win+D)", MOD_META, letter('D'), false),
            new Shortcut("任务管理器", "任务管理器 (Ctrl+Shift+Esc)", MOD_CTRL | MOD_SHIFT, KeyMap.KEY_ESCAPE, false),
            new Shortcut("截图", "系统截图 (Win+Shift+S)", MOD_META | MOD_SHIFT, letter('S'), false),
            new Shortcut("锁屏", "锁定屏幕 (Win+L)", MOD_META, letter('L'), false),
            new Shortcut("运行", "打开运行 (Win+R)", MOD_META, letter('R'), false),
            new Shortcut("新标签", "新建标签页 (Ctrl+T)", MOD_CTRL, letter('T'), true),
            new Shortcut("关标签", "关闭标签页 (Ctrl+W)", MOD_CTRL, letter('W'), false),
            new Shortcut("刷新", "刷新页面 (Ctrl+R)", MOD_CTRL, letter('R'), false)
    ));

    private ShortcutPresets() {}

    private static List<KeyOption> buildKeyOptions() {
        List<KeyOption> list = new ArrayList<>();
        for (int i = 0; i < LETTER_COUNT; i++) {
            list.add(new KeyOption(String.valueOf((char) ('A' + i)), KeyMap.KEY_A + i));
        }
        for (int i = 0; i < DIGIT_1_TO_9_COUNT; i++) {
            list.add(new KeyOption(String.valueOf((char) ('1' + i)), KeyMap.KEY_1 + i));
        }
        list.add(new KeyOption("0", KEY_0));
        list.add(new KeyOption("Esc", KeyMap.KEY_ESCAPE));
        list.add(new KeyOption("Tab", KeyMap.KEY_TAB));
        list.add(new KeyOption("Enter", KeyMap.KEY_ENTER));
        list.add(new KeyOption("Space", KeyMap.KEY_SPACE));
        list.add(new KeyOption("Backspace", KeyMap.KEY_BACKSPACE));
        list.add(new KeyOption("Delete", KeyMap.KEY_DELETE));
        list.add(new KeyOption("Insert", KEY_INSERT));
        list.add(new KeyOption("Home", KeyMap.KEY_HOME));
        list.add(new KeyOption("End", KeyMap.KEY_END));
        list.add(new KeyOption("PgUp", KeyMap.KEY_PAGEUP));
        list.add(new KeyOption("PgDn", KeyMap.KEY_PAGEDOWN));
        list.add(new KeyOption("PrtSc", KEY_PRINTSCREEN));
        list.add(new KeyOption("←", KeyMap.KEY_LEFT));
        list.add(new KeyOption("↑", KeyMap.KEY_UP));
        list.add(new KeyOption("↓", KeyMap.KEY_DOWN));
        list.add(new KeyOption("→", KeyMap.KEY_RIGHT));
        for (int i = 0; i < FUNCTION_KEY_COUNT; i++) {
            list.add(new KeyOption("F" + (i + 1), KEY_F1 + i));
        }
        addPunctuationOptions(list);
        return list;
    }

    private static void addPunctuationOptions(List<KeyOption> list) {
        list.add(new KeyOption("-", KeyMap.KEY_MINUS));
        list.add(new KeyOption("=", KeyMap.KEY_EQUALS));
        list.add(new KeyOption("[", KeyMap.KEY_LBRACKET));
        list.add(new KeyOption("]", KeyMap.KEY_RBRACKET));
        list.add(new KeyOption("\\", KeyMap.KEY_BACKSLASH));
        list.add(new KeyOption(";", KeyMap.KEY_SEMICOLON));
        list.add(new KeyOption("'", KeyMap.KEY_APOSTROPHE));
        list.add(new KeyOption("`", KeyMap.KEY_BACKTICK));
        list.add(new KeyOption(",", KeyMap.KEY_COMMA));
        list.add(new KeyOption(".", KeyMap.KEY_PERIOD));
        list.add(new KeyOption("/", KeyMap.KEY_SLASH));
    }

    static int letter(char ch) {
        if (ch < 'A' || ch > 'Z') {
            throw new IllegalArgumentException("Expected uppercase ASCII letter, got: " + ch);
        }
        return KeyMap.KEY_A + (ch - 'A');
    }

    /** 根据名称、修饰键和主键构建快捷组合键；名称留空时自动使用组合键文本。 */
    static Shortcut createCustom(String rawLabel, int modMask, int keyCode) {
        String combo = formatCombo(modMask, keyCode);
        String trimmed = rawLabel == null ? "" : rawLabel.trim();
        String label = trimmed.isEmpty() ? combo : trimmed;
        String desc = label.equals(combo) ? combo : label + " (" + combo + ")";
        return new Shortcut(label, desc, modMask, keyCode, false);
    }

    static String keyName(int keyCode) {
        for (KeyOption option : KEY_OPTIONS) {
            if (option.code == keyCode) return option.name;
        }
        return "Key#" + keyCode;
    }

    static String formatCombo(int modMask, int keyCode) {
        StringBuilder sb = new StringBuilder();
        if ((modMask & MOD_CTRL) != 0) appendPart(sb, "Ctrl");
        if ((modMask & MOD_ALT) != 0) appendPart(sb, "Alt");
        if ((modMask & MOD_META) != 0) appendPart(sb, "Win");
        if ((modMask & MOD_SHIFT) != 0) appendPart(sb, "Shift");
        appendPart(sb, keyName(keyCode));
        return sb.toString();
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append('+');
        sb.append(part);
    }

    /** 序列化为逐行 {@code modMask|keyCode|escapedLabel}，供 SharedPreferences 持久化。 */
    static String serialize(List<Shortcut> shortcuts) {
        if (shortcuts == null || shortcuts.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < shortcuts.size(); i++) {
            Shortcut s = shortcuts.get(i);
            if (i > 0) sb.append('\n');
            sb.append(s.modMask & MOD_MASK_ALL)
              .append('|').append(s.keyCode)
              .append('|').append(escapeLabel(s.label));
        }
        return sb.toString();
    }

    /** 反序列化保存的快捷键列表；{@code null} 表示未自定义，返回内置默认列表。 */
    static List<Shortcut> deserialize(String raw) {
        if (raw == null) return new ArrayList<>(WINDOWS_SHORTCUTS);
        List<Shortcut> result = new ArrayList<>();
        if (raw.isEmpty()) return result;
        String[] lines = raw.split("\n", -1);
        for (String line : lines) {
            Shortcut parsed = parseLine(line);
            if (parsed != null) result.add(parsed);
        }
        return result;
    }

    private static Shortcut parseLine(String line) {
        if (line == null || line.isEmpty()) return null;
        String[] parts = line.split("\\|", SERIALIZED_FIELD_COUNT);
        if (parts.length != SERIALIZED_FIELD_COUNT) return null;
        try {
            int mods = Integer.parseInt(parts[0]) & MOD_MASK_ALL;
            int code = Integer.parseInt(parts[1]);
            if (code <= 0) return null;
            return createCustom(unescapeLabel(parts[2]), mods, code);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String escapeLabel(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') sb.append("\\\\");
            else if (c == '|') sb.append("\\p");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else sb.append(c);
        }
        return sb.toString();
    }

    private static String unescapeLabel(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char next = text.charAt(++i);
                if (next == 'p') sb.append('|');
                else if (next == 'n') sb.append('\n');
                else if (next == 'r') sb.append('\r');
                else sb.append(next);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static List<Shortcut> move(List<Shortcut> source, int fromIndex, int toIndex) {
        List<Shortcut> copy = new ArrayList<>(source);
        if (fromIndex < 0 || fromIndex >= copy.size() || toIndex < 0 || toIndex >= copy.size()
                || fromIndex == toIndex) {
            return copy;
        }
        Shortcut item = copy.remove(fromIndex);
        copy.add(toIndex, item);
        return copy;
    }

    static List<Shortcut> withAdded(List<Shortcut> source, Shortcut item) {
        List<Shortcut> copy = new ArrayList<>(source);
        if (item != null) copy.add(item);
        return copy;
    }

    static List<Shortcut> withReplaced(List<Shortcut> source, int index, Shortcut item) {
        List<Shortcut> copy = new ArrayList<>(source);
        if (item != null && index >= 0 && index < copy.size()) copy.set(index, item);
        return copy;
    }

    static List<Shortcut> withRemoved(List<Shortcut> source, int index) {
        List<Shortcut> copy = new ArrayList<>(source);
        if (index >= 0 && index < copy.size()) copy.remove(index);
        return copy;
    }

    /** 发送预设或自定义快捷组合键，不受底部辅助条锁定修饰键干扰。 */
    static void dispatch(Shortcut shortcut, KeySender sender) {
        if (shortcut == null) return;
        dispatchChord(shortcut.modMask, shortcut.keyCode, sender);
    }

    /** 按 Ctrl → Alt → Win → Shift → 主键 顺序按下，再严格逆序释放。 */
    static void dispatchChord(int modMask, int parsecKey, KeySender sender) {
        if (parsecKey <= 0 || sender == null) return;
        boolean ctrl  = (modMask & MOD_CTRL)  != 0;
        boolean alt   = (modMask & MOD_ALT)   != 0;
        boolean meta  = (modMask & MOD_META)  != 0;
        boolean shift = (modMask & MOD_SHIFT) != 0;

        if (ctrl)  sender.sendKey(PK_LCTRL,  true);
        if (alt)   sender.sendKey(PK_LALT,   true);
        if (meta)  sender.sendKey(PK_LGUI,   true);
        if (shift) sender.sendKey(PK_LSHIFT, true);
        sender.sendKey(parsecKey, true);
        sender.sendKey(parsecKey, false);
        if (shift) sender.sendKey(PK_LSHIFT, false);
        if (meta)  sender.sendKey(PK_LGUI,   false);
        if (alt)   sender.sendKey(PK_LALT,   false);
        if (ctrl)  sender.sendKey(PK_LCTRL,  false);
    }
}
