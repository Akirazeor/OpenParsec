"""无 Android SDK 的快捷组合键回归测试：验证全部内置 Windows 组合键键码与按放对称性。

运行：python tests/test_shortcuts.py
"""

from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap


ROOT = Path(__file__).resolve().parents[1]
KEY_MAP = ROOT / "app/src/main/java/com/example/parsecdemo/KeyMap.java"
PRESETS = ROOT / "app/src/main/java/com/example/parsecdemo/ShortcutPresets.java"
BAR_ROW = ROOT / "app/src/main/java/com/example/parsecdemo/ShortcutBarRow.java"
EDITOR = ROOT / "app/src/main/java/com/example/parsecdemo/ShortcutEditorDialog.java"
DIALOG = ROOT / "app/src/main/java/com/example/parsecdemo/ShortcutManagerDialog.java"
IME_BAR = ROOT / "app/src/main/java/com/example/parsecdemo/ImeAccessoryBar.java"
SETTINGS = ROOT / "app/src/main/java/com/example/parsecdemo/Settings.java"
PANEL = ROOT / "app/src/main/java/com/example/parsecdemo/SettingsPanel.java"
ACTIVITY = ROOT / "app/src/main/java/com/example/parsecdemo/ParsecActivity.java"

FIXTURES = {
    "android/view/KeyEvent.java": """
        package android.view;
        public class KeyEvent {
            public static final int KEYCODE_0=7, KEYCODE_1=8, KEYCODE_9=16,
                KEYCODE_A=29, KEYCODE_Z=54, KEYCODE_ENTER=66, KEYCODE_ESCAPE=111,
                KEYCODE_DEL=67, KEYCODE_TAB=61, KEYCODE_SPACE=62, KEYCODE_MINUS=69,
                KEYCODE_EQUALS=70, KEYCODE_LEFT_BRACKET=71, KEYCODE_RIGHT_BRACKET=72,
                KEYCODE_BACKSLASH=73, KEYCODE_SEMICOLON=74, KEYCODE_APOSTROPHE=75,
                KEYCODE_GRAVE=68, KEYCODE_COMMA=55, KEYCODE_PERIOD=56, KEYCODE_SLASH=76,
                KEYCODE_DPAD_LEFT=21, KEYCODE_DPAD_RIGHT=22, KEYCODE_DPAD_UP=19,
                KEYCODE_DPAD_DOWN=20, KEYCODE_FORWARD_DEL=112, KEYCODE_MOVE_HOME=122,
                KEYCODE_MOVE_END=123, KEYCODE_PAGE_UP=92, KEYCODE_PAGE_DOWN=93;
        }
    """,
    "com/example/parsecdemo/ShortcutRegression.java": r"""
        package com.example.parsecdemo;

        import java.util.ArrayList;
        import java.util.HashMap;
        import java.util.List;
        import java.util.Map;

        public class ShortcutRegression {
            static int passed, failed;

            static void equal(Object expected, Object actual) {
                if (!expected.equals(actual)) {
                    throw new AssertionError("expected " + expected + ", got " + actual);
                }
            }

            static void check(String name, Runnable test) {
                try {
                    test.run();
                    passed++;
                    System.out.println("PASS " + name);
                } catch (AssertionError | RuntimeException e) {
                    failed++;
                    System.out.println("FAIL " + name + ": " + e.getMessage());
                }
            }

            static List<String> capture(ShortcutPresets.Shortcut shortcut) {
                List<String> seq = new ArrayList<>();
                ShortcutPresets.dispatch(shortcut, (k, p) -> seq.add(k + ":" + (p ? "down" : "up")));
                return seq;
            }

            public static void main(String[] args) {
                Map<String, ShortcutPresets.Shortcut> byLabel = new HashMap<>();
                for (ShortcutPresets.Shortcut s : ShortcutPresets.WINDOWS_SHORTCUTS) {
                    byLabel.put(s.label, s);
                }

                check("all presets have valid labels descriptions and symmetric press-release", () -> {
                    if (ShortcutPresets.WINDOWS_SHORTCUTS.size() < 12) {
                        throw new AssertionError("too few shortcuts");
                    }
                    for (ShortcutPresets.Shortcut s : ShortcutPresets.WINDOWS_SHORTCUTS) {
                        if (s.label == null || s.label.isEmpty()) {
                            throw new AssertionError("empty label");
                        }
                        if (s.description == null || s.description.isEmpty()) {
                            throw new AssertionError("empty description for " + s.label);
                        }
                        if (s.modMask == 0 || s.keyCode <= 0) {
                            throw new AssertionError("invalid combo for " + s.label);
                        }
                        List<String> seq = capture(s);
                        if (seq.size() < 4 || seq.size() % 2 != 0) {
                            throw new AssertionError("odd sequence for " + s.label + ": " + seq);
                        }
                        int half = seq.size() / 2;
                        for (int i = 0; i < half; i++) {
                            String down = seq.get(i);
                            String up = seq.get(seq.size() - 1 - i);
                            equal(down.replace(":down", ":up"), up);
                        }
                    }
                });

                check("copy paste cut send exact Ctrl+C/V/X sequences", () -> {
                    equal(List.of("224:down", "6:down", "6:up", "224:up"), capture(byLabel.get("复制")));
                    equal(List.of("224:down", "25:down", "25:up", "224:up"), capture(byLabel.get("粘贴")));
                    equal(List.of("224:down", "27:down", "27:up", "224:up"), capture(byLabel.get("剪切")));
                });

                check("edit shortcuts send exact Ctrl+A/Z/Y/S/F sequences", () -> {
                    equal(List.of("224:down", "4:down", "4:up", "224:up"), capture(byLabel.get("全选")));
                    equal(List.of("224:down", "29:down", "29:up", "224:up"), capture(byLabel.get("撤销")));
                    equal(List.of("224:down", "28:down", "28:up", "224:up"), capture(byLabel.get("重做")));
                    equal(List.of("224:down", "22:down", "22:up", "224:up"), capture(byLabel.get("保存")));
                    equal(List.of("224:down", "9:down", "9:up", "224:up"), capture(byLabel.get("查找")));
                });

                check("window and system shortcuts send exact Windows combos", () -> {
                    equal(List.of("226:down", "43:down", "43:up", "226:up"), capture(byLabel.get("切窗")));
                    equal(List.of("226:down", "61:down", "61:up", "226:up"), capture(byLabel.get("关窗口")));
                    equal(List.of("227:down", "7:down", "7:up", "227:up"), capture(byLabel.get("桌面")));
                    equal(List.of("224:down", "225:down", "41:down", "41:up", "225:up", "224:up"),
                            capture(byLabel.get("任务管理器")));
                    equal(List.of("227:down", "225:down", "22:down", "22:up", "225:up", "227:up"),
                            capture(byLabel.get("截图")));
                    equal(List.of("227:down", "15:down", "15:up", "227:up"), capture(byLabel.get("锁屏")));
                    equal(List.of("227:down", "21:down", "21:up", "227:up"), capture(byLabel.get("运行")));
                });

                check("browser tab shortcuts send exact Ctrl+T/W/R sequences", () -> {
                    equal(List.of("224:down", "23:down", "23:up", "224:up"), capture(byLabel.get("新标签")));
                    equal(List.of("224:down", "26:down", "26:up", "224:up"), capture(byLabel.get("关标签")));
                    equal(List.of("224:down", "21:down", "21:up", "224:up"), capture(byLabel.get("刷新")));
                });

                check("dispatchChord handles all modifiers, zero modifiers, and invalid key safely", () -> {
                    List<String> all = new ArrayList<>();
                    int allMods = ShortcutPresets.MOD_CTRL | ShortcutPresets.MOD_ALT
                            | ShortcutPresets.MOD_META | ShortcutPresets.MOD_SHIFT;
                    ShortcutPresets.dispatchChord(allMods, KeyMap.KEY_A,
                            (k, p) -> all.add(k + ":" + (p ? "down" : "up")));
                    equal(List.of("224:down", "226:down", "227:down", "225:down", "4:down",
                            "4:up", "225:up", "227:up", "226:up", "224:up"), all);

                    List<String> plain = new ArrayList<>();
                    ShortcutPresets.dispatchChord(0, KeyMap.KEY_ENTER,
                            (k, p) -> plain.add(k + ":" + (p ? "down" : "up")));
                    equal(List.of("40:down", "40:up"), plain);

                    List<String> invalid = new ArrayList<>();
                    ShortcutPresets.dispatchChord(ShortcutPresets.MOD_CTRL, 0,
                            (k, p) -> invalid.add(k + ":" + p));
                    ShortcutPresets.dispatch(null, (k, p) -> invalid.add(k + ":" + p));
                    equal(List.of(), invalid);
                });

                check("createCustom formats combo and defaults blank label", () -> {
                    ShortcutPresets.Shortcut named = ShortcutPresets.createCustom(
                            "  新建无痕  ", ShortcutPresets.MOD_CTRL | ShortcutPresets.MOD_SHIFT,
                            ShortcutPresets.letter('N'));
                    equal("新建无痕", named.label);
                    equal("新建无痕 (Ctrl+Shift+N)", named.description);

                    ShortcutPresets.Shortcut unnamed = ShortcutPresets.createCustom(
                            "   ", ShortcutPresets.MOD_META | ShortcutPresets.MOD_CTRL,
                            KeyMap.KEY_RIGHT);
                    equal("Ctrl+Win+→", unnamed.label);
                    equal("Ctrl+Win+→", unnamed.description);
                });

                check("serialize and deserialize preserve custom order, labels, special chars and empty list", () -> {
                    // null falls back to built-in defaults
                    equal(ShortcutPresets.WINDOWS_SHORTCUTS.size(),
                            ShortcutPresets.deserialize(null).size());
                    // empty string stays empty (user deliberately cleared all)
                    equal(0, ShortcutPresets.deserialize("").size());

                    List<ShortcutPresets.Shortcut> custom = List.of(
                            ShortcutPresets.createCustom("切|换\\行\n测试",
                                    ShortcutPresets.MOD_ALT, KeyMap.KEY_TAB),
                            ShortcutPresets.createCustom("截图",
                                    ShortcutPresets.MOD_META | ShortcutPresets.MOD_SHIFT,
                                    ShortcutPresets.letter('S')),
                            ShortcutPresets.createCustom("单键F5", 0, 62)
                    );
                    String encoded = ShortcutPresets.serialize(custom);
                    List<ShortcutPresets.Shortcut> decoded = ShortcutPresets.deserialize(encoded);
                    equal(3, decoded.size());
                    equal("切|换\\行\n测试", decoded.get(0).label);
                    equal(ShortcutPresets.MOD_ALT, decoded.get(0).modMask);
                    equal(KeyMap.KEY_TAB, decoded.get(0).keyCode);
                    equal("截图", decoded.get(1).label);
                    equal(ShortcutPresets.MOD_META | ShortcutPresets.MOD_SHIFT, decoded.get(1).modMask);
                    equal("单键F5", decoded.get(2).label);
                    equal(0, decoded.get(2).modMask);
                    equal(62, decoded.get(2).keyCode);
                });

                check("immutable reorder add replace and remove operations preserve source list", () -> {
                    List<ShortcutPresets.Shortcut> base = new ArrayList<>(
                            ShortcutPresets.WINDOWS_SHORTCUTS.subList(0, 3));
                    List<ShortcutPresets.Shortcut> movedDown = ShortcutPresets.move(base, 0, 2);
                    equal("粘贴", movedDown.get(0).label);
                    equal("剪切", movedDown.get(1).label);
                    equal("复制", movedDown.get(2).label);
                    // original list untouched
                    equal("复制", base.get(0).label);

                    List<ShortcutPresets.Shortcut> movedUp = ShortcutPresets.move(movedDown, 2, 1);
                    equal("复制", movedUp.get(1).label);
                    equal("剪切", movedUp.get(2).label);

                    // out-of-bounds move is a safe no-op
                    equal(3, ShortcutPresets.move(base, 0, -1).size());
                    equal(3, ShortcutPresets.move(base, 2, 5).size());

                    ShortcutPresets.Shortcut added = ShortcutPresets.createCustom(
                            "关闭标签", ShortcutPresets.MOD_CTRL, ShortcutPresets.letter('W'));
                    List<ShortcutPresets.Shortcut> withNew = ShortcutPresets.withAdded(base, added);
                    equal(4, withNew.size());
                    equal("关闭标签", withNew.get(3).label);

                    ShortcutPresets.Shortcut edited = ShortcutPresets.createCustom(
                            "粘贴纯文本", ShortcutPresets.MOD_CTRL | ShortcutPresets.MOD_SHIFT,
                            ShortcutPresets.letter('V'));
                    List<ShortcutPresets.Shortcut> replaced = ShortcutPresets.withReplaced(withNew, 1, edited);
                    equal("粘贴纯文本", replaced.get(1).label);

                    List<ShortcutPresets.Shortcut> removed = ShortcutPresets.withRemoved(replaced, 0);
                    equal(3, removed.size());
                    equal("粘贴纯文本", removed.get(0).label);
                });

                System.out.println(passed + " passed, " + failed + " failed");
                if (failed > 0) System.exit(1);
            }
        }
    """,
    "ParseSources.java": """
        import com.sun.source.util.JavacTask;
        import javax.tools.*;
        import java.util.List;
        public class ParseSources {
            public static void main(String[] args) throws Exception {
                JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
                DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
                try (StandardJavaFileManager files = compiler.getStandardFileManager(
                        diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
                    JavacTask task = (JavacTask) compiler.getTask(null, files, diagnostics,
                            List.of("-proc:none"), null, files.getJavaFileObjects(args));
                    task.parse();
                    for (Diagnostic<?> d : diagnostics.getDiagnostics()) {
                        if (d.getKind() == Diagnostic.Kind.ERROR) {
                            throw new AssertionError(d.toString());
                        }
                    }
                }
                System.out.println("PASS shortcut UI Java syntax");
            }
        }
    """,
}


def main():
    for command in ("javac", "java"):
        if not shutil.which(command):
            raise SystemExit(f"{command} is required (JDK 17+)")
    with tempfile.TemporaryDirectory(prefix="openparsec-shortcuts-") as directory:
        work = Path(directory)
        files = []
        for name, source in FIXTURES.items():
            path = work / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(textwrap.dedent(source), encoding="utf-8")
            files.append(str(path))
        for prod in (KEY_MAP, PRESETS):
            target = work / "com/example/parsecdemo" / prod.name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(prod, target)
            files.append(str(target))
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-d", str(work), *files],
                       check=True, timeout=20)
        subprocess.run(["java", "-cp", str(work), "ParseSources",
                        str(PRESETS), str(BAR_ROW), str(EDITOR), str(DIALOG),
                        str(IME_BAR), str(SETTINGS), str(PANEL), str(ACTIVITY)],
                       check=True, timeout=10)
        subprocess.run(["java", "-cp", str(work), "com.example.parsecdemo.ShortcutRegression"],
                       check=True, timeout=10)


if __name__ == "__main__":
    main()
