"""无 Android SDK 的垂直滚轮条回归测试：验证滚动步进、边缘连滚、轻点微调与定位避让计算。

运行：python tests/test_scroll_wheel.py
"""

from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap


ROOT = Path(__file__).resolve().parents[1]
LOGIC = ROOT / "app/src/main/java/com/example/parsecdemo/ScrollWheelLogic.java"
VIEW = ROOT / "app/src/main/java/com/example/parsecdemo/ScrollWheelBar.java"
ACTIVITY = ROOT / "app/src/main/java/com/example/parsecdemo/ParsecActivity.java"

FIXTURES = {
    "com/example/parsecdemo/ScrollWheelRegression.java": r"""
        package com.example.parsecdemo;

        public class ScrollWheelRegression {
            static int passed, failed;

            static void equal(Object expected, Object actual) {
                if (!expected.equals(actual)) {
                    throw new AssertionError("expected " + expected + ", got " + actual);
                }
            }

            static void checkTrue(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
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

            public static void main(String[] args) {
                check("vertical drag accumulates px per tick and emits signed wheel delta", () -> {
                    ScrollWheelLogic.TrackState state = new ScrollWheelLogic.TrackState(18f);
                    state.onDown(150f, 500f, 1000L, 300f);
                    equal(0, state.onMove(155f, 505f, 300f));   // down +5px -> wait
                    equal(-1, state.onMove(160f, 510f, 300f));  // down +10px -> -1 tick (scroll down), -2px left
                    equal(-2, state.onMove(176f, 526f, 300f));  // down +18px -> -2 ticks, -2px left
                    equal(1, state.onMove(164f, 514f, 300f));   // up -12px -> accum +10px -> +1 tick (scroll up)
                    // Once scrolled, lifting does not fire extra tap tick
                    equal(0, state.onUp(164f, 1100L, 300f));
                    equal(false, state.isActive());
                    equal(0f, state.thumbOffsetNorm());
                    equal(0, state.edgeHoldDirection());
                });

                check("edge hold detects top and bottom continuous scroll zones", () -> {
                    ScrollWheelLogic.TrackState state = new ScrollWheelLogic.TrackState(18f);
                    state.onDown(150f, 500f, 1000L, 300f);
                    equal(0, state.edgeHoldDirection());

                    state.onMove(20f, 370f, 300f);
                    equal(1, state.edgeHoldDirection());
                    checkTrue(state.thumbOffsetNorm() < -0.78f, "thumb should move near top edge");

                    state.onMove(150f, 500f, 300f);
                    equal(0, state.edgeHoldDirection());

                    state.onMove(290f, 640f, 300f);
                    equal(-1, state.edgeHoldDirection());
                    checkTrue(state.thumbOffsetNorm() > 0.78f, "thumb should move near bottom edge");

                    state.reset();
                    equal(false, state.isActive());
                    equal(0, state.edgeHoldDirection());
                    equal(0f, state.thumbOffsetNorm());
                });

                check("quick tap on top or bottom half emits single-step nudge without firing on long hold", () -> {
                    ScrollWheelLogic.TrackState state = new ScrollWheelLogic.TrackState(18f);
                    // Tap upper half -> +1 (scroll up)
                    state.onDown(60f, 500f, 1000L, 300f);
                    equal(1, state.onUp(62f, 1120L, 300f));

                    // Tap lower half -> -1 (scroll down)
                    state.onDown(240f, 680f, 2000L, 300f);
                    equal(-1, state.onUp(242f, 2120L, 300f));

                    // Long press without moving -> 0 (not a tap)
                    state.onDown(240f, 680f, 3000L, 300f);
                    equal(0, state.onUp(240f, 3400L, 300f));
                });

                check("placement lands between FAB and keyboard button in landscape and adapts to IME/cutout", () -> {
                    ScrollWheelLogic.BarPlacement p = new ScrollWheelLogic.BarPlacement();
                    float density = 3.0f;
                    int rootH = 1080;
                    int bottomMargin = Math.round(16 * density);

                    ScrollWheelLogic.computeBarPlacement(p, rootH, bottomMargin, true, 60, density);
                    equal(true, p.visible);
                    int fabBottom = Math.round(rootH / 3f) + Math.round(56 * density);
                    int kbTop = rootH - bottomMargin - Math.round(48 * density);
                    checkTrue(p.topPx > fabBottom, "must sit cleanly below FAB: top=" + p.topPx + ", fabBottom=" + fabBottom);
                    checkTrue(p.topPx + p.heightPx < kbTop, "must clear keyboard button: barBottom=" + (p.topPx + p.heightPx) + ", kbTop=" + kbTop);
                    equal(Math.round(16 * density) + 60 + Math.round((48 - 42) * density / 2f), p.rightMarginPx);

                    // When soft keyboard leaves insufficient vertical gap between FAB and keyboard button, hide cleanly
                    ScrollWheelLogic.computeBarPlacement(p, rootH, 600, true, 0, density);
                    equal(false, p.visible);

                    // Zero height before first layout hides cleanly
                    ScrollWheelLogic.computeBarPlacement(p, 0, bottomMargin, true, 0, density);
                    equal(false, p.visible);
                });

                System.out.println(passed + " passed, " + failed + " failed");
                if (failed > 0) System.exit(1);
            }
        }
    """,
    "ParseSources.java": r"""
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
                System.out.println("PASS scroll wheel Java syntax");
            }
        }
    """,
}


def main():
    for command in ("javac", "java"):
        if not shutil.which(command):
            raise SystemExit(f"{command} is required (JDK 17+)")
    with tempfile.TemporaryDirectory(prefix="openparsec-wheel-") as directory:
        work = Path(directory)
        files = []
        for name, source in FIXTURES.items():
            path = work / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(textwrap.dedent(source), encoding="utf-8")
            files.append(str(path))
        logic_dst = work / "com/example/parsecdemo/ScrollWheelLogic.java"
        logic_dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(LOGIC, logic_dst)
        files.append(str(logic_dst))
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-d", str(work), *files],
                       check=True, timeout=20)
        subprocess.run(["java", "-cp", str(work), "ParseSources", str(LOGIC), str(VIEW), str(ACTIVITY)],
                       check=True, timeout=10)
        subprocess.run(["java", "-cp", str(work), "com.example.parsecdemo.ScrollWheelRegression"],
                       check=True, timeout=10)


if __name__ == "__main__":
    main()
