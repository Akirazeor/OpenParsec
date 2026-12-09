package com.example.parsecdemo;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import parsec.bindings.Parsec;

public class ParsecActivity extends Activity {
    private Parsec parsec;
    private ClientGLSurface surface;
    private TextView statusView;
    private View cursorView;
    private final float[] cursorPosition = new float[2];
    private FrameLayout root;
    private SessionFab fab;
    private ImageButton keyboardButton;
    private ImageButton rotationButton;
    private ScrollWheelBar scrollWheelBar;
    private EditText keyboardCapture;
    private boolean ignoreCaptureChange = false;
    private MouseButtonRow mouseButtonRow;
    private ImeAccessoryBar imeBar;
    private int imeAccessoryHeightPx;
    private int heldButtonCount = 0; // tracks how many virtual buttons are pressed
    private int imeBottomInset = 0;
    private FrameLayout settingsOverlay;
    private Settings settings;
    /** When the IME pushes a user-positioned mouse row out of the way, we
     *  stash the original Y here and restore it when the IME closes. Null
     *  while the user-positioned row is in its normal place. */
    private Float mouseRowImeBackupY = null;

    /** Tracks the active gesture for the 4-finger recovery tap. We reset both
     *  the FAB and the mouse-button row when a single tap reaches 4 fingers
     *  down (so users can rescue them if they drift offscreen). */
    private int gestureMaxPointerCount = 0;
    private long gestureStartMs = 0L;
    private static final long FOUR_FINGER_TAP_WINDOW_MS = 500L;

    /** Connection credentials, cached so the user can reconnect from the FAB
     *  menu without bouncing back through the host list. */
    private String connSessionId;
    private String connPeerId;

    /** Virtual on-screen gamepad overlay; null when hidden. */
    private VirtualGamepad virtualGamepad;
    /** Stable id used for the on-screen pad's button/axis messages. */
    private static final int VIRTUAL_GAMEPAD_ID = 1;

    // ----- IO pump: cursor-mode, rumble, clipboard, stats (100ms tick) -----
    private android.os.Handler ioHandler;
    private final Runnable ioPump = this::tickIoPump;
    private static final long IO_PUMP_INTERVAL_MS = 100L;
    private android.os.Vibrator vibrator;
    private android.content.ClipboardManager clipboard;
    /** Stats HUD (latency / FPS), shown when Settings → Show Performance Stats. */
    private TextView statsView;
    private long lastFrameSnapshot = 0L;
    private long lastFpsSampleMs = 0L;
    private int currentFps = 0;
    private long ioTickCount = 0L;
    /** Tracks the last relative-mode value pushed to the surface so we only
     *  toggle the cursor view / mode on an actual change. */
    private boolean lastRelativeMode = false;

    // ----- Auto-reconnect watchdog -----
    /** Looper handler that runs the health check on the main thread. */
    private android.os.Handler healthHandler;
    private final Runnable healthCheck = this::tickHealthCheck;
    /** True while we're in the middle of a reconnect handshake; suppresses
     *  re-entry from the watchdog. */
    private boolean isReconnecting = false;
    /** Consecutive ticks where networkFailure was reported. We require two
     *  in a row to avoid bouncing on a one-off blip. */
    private int consecutiveFailureTicks = 0;
    /** Backoff after a failed reconnect — keeps doubling until success or
     *  cap. Reset to base on success. */
    private long reconnectBackoffMs = 0L;
    private static final long HEALTH_CHECK_INTERVAL_MS = 2500L;
    private static final long INITIAL_CHECK_DELAY_MS   = 5000L;
    private static final long RECONNECT_BACKOFF_BASE_MS = 2000L;
    private static final long RECONNECT_BACKOFF_MAX_MS  = 15000L;
    private static final int  FAILURE_TICKS_TO_RECONNECT = 2;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new Settings(this);
        applyOrientationFromSettings();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // SOFT_INPUT_ADJUST_RESIZE causes WindowInsets.ime() to dispatch so
        // we can react when the soft keyboard opens.
        getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        // Allow FAB shadow + cursor view to render at any edge of the viewport
        // (default FrameLayout clips children to its padding box).
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setFitsSystemWindows(false);

        statusView = new TextView(this);
        statusView.setText("Connecting…");
        statusView.setTextColor(getResources().getColor(R.color.opForeground));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusView.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams statusLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        root.addView(statusView, statusLp);

        buildSessionFab();
        buildRotationButton();

        cursorView = makeCursor();
        FrameLayout.LayoutParams cursorLp = new FrameLayout.LayoutParams(
                cursorSizePx(), cursorSizePx());
        cursorView.setVisibility(View.GONE);
        root.addView(cursorView, cursorLp);

        buildStatsView();

        vibrator = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        clipboard = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);

        setContentView(root);
        applyImmersive(); // re-apply now that root exists so insets are consumed
        root.addOnLayoutChangeListener((v, left, top, right, bottom,
                                       oldLeft, oldTop, oldRight, oldBottom) -> {
            // 等整页及子控件完成布局，再按新尺寸恢复输入和浮动工具栏。
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                recoverFromConfigurationChange();
            }
        });

        String sessionId = getIntent().getStringExtra(LoginActivity.EXTRA_SESSION_ID);
        String peerId = getIntent().getStringExtra(HostListActivity.EXTRA_PEER_ID);
        if (sessionId == null || peerId == null) {
            statusView.setText("Missing session/peer.");
            return;
        }
        connSessionId = sessionId;
        connPeerId = peerId;

        parsec = new Parsec();
        parsec.setLogCallback();
        parsec.init();
        int e = connectWithConfig(parsec, sessionId, peerId);
        // If the first attempt fails (very common when reconnecting to a host
        // we just disconnected from — Parsec's relay holds the stale session
        // warm on the host for ~1-2s), schedule up to 3 deferred retries with
        // 1500ms spacing. Retries happen off the main thread to avoid ANR.
        if (e != parsec.PARSEC_OK) {
            scheduleConnectRetry(1);
            return;
        }
        setupAfterConnect();
    }

    private void buildSessionFab() {
        List<SessionFab.Item> items = new ArrayList<>();
        items.add(new SessionFab.Item("Settings", () -> openSettings()));
        // Label reflects the CURRENT mode; tapping toggles to the other mode.
        items.add(new SessionFab.Item(
                settings.isTouchpadMode() ? "Mouse: Touchpad" : "Mouse: Direct",
                () -> {
                    String next = settings.isTouchpadMode()
                            ? Settings.CURSOR_DIRECT : Settings.CURSOR_TOUCHPAD;
                    settings.cursorMode(next);
                    if (surface != null) surface.setTrackpadMode(Settings.CURSOR_TOUCHPAD.equals(next));
                    updateMouseButtonRow();
                    rebuildSessionFab();
                }));
        items.add(new SessionFab.Item("视频旋转：" + settings.videoQuarterTurns() * 90 + "°", this::rotateVideo));
        items.add(new SessionFab.Item(
                surface != null && surface.isInputDiagnosticsRunning() ? "复制输入诊断" : "开始输入诊断",
                this::toggleInputDiagnostics));
        // Ctrl+Alt+Del — buried in the menu so it isn't fired by accident
        items.add(new SessionFab.Item("Ctrl+Alt+Del", this::sendCtrlAltDel));
        items.add(new SessionFab.Item(
                virtualGamepad != null ? "Hide gamepad" : "Show gamepad",
                this::toggleVirtualGamepad));
        // Zoom is opt-in. When the toggle is OFF, pinch falls through to the
        // regular touch handler so the host receives a normal trackpad-style
        // scroll. Toggle ON to enable view-level pinch/pan without touching
        // the host stream.
        items.add(new SessionFab.Item(
                surface != null && surface.isZoomEnabled() ? "Zoom: On" : "Zoom: Off",
                () -> {
                    if (surface == null) return;
                    surface.setZoomEnabled(!surface.isZoomEnabled());
                    rebuildSessionFab();
                }));
        // Push the phone's clipboard to the host (best-effort: depends on the
        // host honoring the user-data clipboard id).
        items.add(new SessionFab.Item("Paste to host", this::sendClipboardToHost));
        items.add(new SessionFab.Item("Reconnect", this::reconnectSession));
        items.add(new SessionFab.Item("Disconnect", true, this::finish));

        fab = new SessionFab(this, root, items);
        fab.setVisible(!settings.noOverlay());
    }

    private void toggleInputDiagnostics() {
        if (surface == null) return;
        if (surface.isInputDiagnosticsRunning()) {
            String report = surface.stopInputDiagnostics();
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OpenParsec input diagnostics", report));
            Toast.makeText(this, "输入诊断已复制，请粘贴到问题反馈中", Toast.LENGTH_LONG).show();
        } else {
            surface.startInputDiagnostics("OpenParsec " + BuildConfig.VERSION_NAME
                    + "\ndevice=" + Build.MANUFACTURER + " " + Build.MODEL
                    + ", Android=" + Build.VERSION.RELEASE
                    + ", displayRotation=" + getWindowManager().getDefaultDisplay().getRotation()
                    + "\nviewMatrix=" + surface.getMatrix().toShortString());
            Toast.makeText(this, "请依次向左、右、上、下滑动，再从菜单复制输入诊断", Toast.LENGTH_LONG).show();
        }
        rebuildSessionFab();
    }

    private void updateCursorPosition(float x, float y, boolean visible) {
        if (cursorView == null || surface == null) return;
        if (!visible) { cursorView.setVisibility(View.GONE); return; }
        float hotspot = cursorView.getLayoutParams().width / 24f;
        cursorPosition[0] = x;
        cursorPosition[1] = y;
        surface.getMatrix().mapPoints(cursorPosition);
        cursorView.setTranslationX(surface.getLeft() + cursorPosition[0] - hotspot);
        cursorView.setTranslationY(surface.getTop() + cursorPosition[1] - hotspot);
        cursorView.setVisibility(View.VISIBLE);
    }

    private void buildMouseButtonRow() {
        if (mouseButtonRow != null) return;
        mouseButtonRow = new MouseButtonRow(this, new MouseButtonRow.ButtonListener() {
            @Override public void onButton(int parsecButton, boolean pressed) {
                if (surface == null) return;
                surface.sendButtonExternal(parsecButton, pressed);
                heldButtonCount = Math.max(0, heldButtonCount + (pressed ? 1 : -1));
                surface.setExternalButtonHeld(heldButtonCount > 0);
            }
            @Override public void onScrollDelta(int ticksX, int ticksY) {
                if (surface == null) return;
                surface.sendScrollDelta(ticksX, ticksY);
            }
            @Override public void onMiddleClick() {
                if (surface == null) return;
                // Fire a momentary middle-button press+release on the host.
                surface.sendButtonExternal(2 /* MOUSE_MIDDLE */, true);
                surface.sendButtonExternal(2 /* MOUSE_MIDDLE */, false);
            }
            @Override public void onRepositioned(float xPx, float yPx) {
                // User chose this spot — adopt it as the new resting position
                // and forget any IME-temporary backup.
                settings.mouseRowPosition(xPx, yPx);
                mouseRowImeBackupY = null;
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(16);
        root.addView(mouseButtonRow, lp);
        mouseButtonRow.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                  oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applyCutoutToOverlayButtons();
            }
        });
        // Restore previously-saved drag position once the row has been measured.
        mouseButtonRow.post(this::applyMouseRowSavedPosition);
        updateMouseButtonRow();
    }

    private void applyMouseRowSavedPosition() {
        if (mouseButtonRow == null) return;
        float sx = settings.mouseRowX();
        float sy = settings.mouseRowY();
        if (sx < 0 || sy < 0) return; // never dragged → leave at default bottom-center
        // Clamp to current viewport in case rotation / fold changed the bounds.
        float maxX = Math.max(0, root.getWidth()  - mouseButtonRow.getWidth());
        float maxY = Math.max(0, root.getHeight() - mouseButtonRow.getHeight());
        mouseButtonRow.setX(Math.min(Math.max(0, sx), maxX));
        mouseButtonRow.setY(Math.min(Math.max(0, sy), maxY));
    }

    private void updateMouseButtonRow() {
        if (mouseButtonRow == null) return;
        // Show only in touchpad mode; in direct mode the user taps the screen directly.
        mouseButtonRow.setVisibility(settings.isTouchpadMode() && !settings.noOverlay()
                ? View.VISIBLE : View.GONE);
        applyCutoutToOverlayButtons();
    }

    private void rebuildSessionFab() {
        if (fab != null) fab.setVisible(false);
        buildSessionFab();
    }

    /** Tiny transparent EditText that captures soft-keyboard input and
     *  translates each typed character into a ParsecKeycode press/release. */
    private void buildKeyboardCapture() {
        if (keyboardCapture != null) return;
        keyboardCapture = new EditText(this);
        // TYPE_TEXT_FLAG_MULTI_LINE makes Enter insert a newline INTO the
        // capture field instead of firing IME_ACTION_DONE (which would close
        // the soft keyboard). The TextWatcher then translates the inserted
        // '\n' into a Parsec ENTER keypress without dismissing the IME.
        keyboardCapture.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        keyboardCapture.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        keyboardCapture.setBackground(null);
        keyboardCapture.setCursorVisible(false);
        keyboardCapture.setAlpha(0.01f);
        keyboardCapture.setSingleLine(false);
        keyboardCapture.setHorizontallyScrolling(false);
        keyboardCapture.setText(CAPTURE_SENTINEL);
        keyboardCapture.setSelection(1);

        keyboardCapture.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (ignoreCaptureChange) return;
                // Inserted characters
                if (count > before) {
                    for (int i = start + before; i < start + count; i++) {
                        sendCharToHost(s.charAt(i));
                    }
                } else if (count < before) {
                    int dels = before - count;
                    for (int i = 0; i < dels; i++) sendKeyToHost(KeyMap.KEY_BACKSPACE, false);
                }
            }
            @Override public void afterTextChanged(Editable s) {
                if (ignoreCaptureChange) return;
                // Reset to a single sentinel so we can keep detecting backspaces
                // even when the visible text would otherwise be empty. Skip if
                // the text already IS the sentinel (calling setText(" ") on a
                // " "-valued field still re-enters afterTextChanged via some
                // IMEs and would recurse infinitely).
                if (s.length() == 1 && s.charAt(0) == CAPTURE_SENTINEL.charAt(0)) return;
                ignoreCaptureChange = true;
                try {
                    s.replace(0, s.length(), CAPTURE_SENTINEL);
                    keyboardCapture.setSelection(1);
                } finally {
                    ignoreCaptureChange = false;
                }
            }
        });

        keyboardCapture.setOnKeyListener((v, keyCode, event) -> {
            int pk = KeyMap.fromAndroidKey(keyCode);
            if (pk == 0) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                sendKey(pk, true);
                sendKey(pk, false);
                return true;
            }
            return false;
        });

        // 8x8 px is too small for the IME to accept focus on some devices.
        // Keep it tiny but big enough to be a valid input target.
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(40),
                Gravity.TOP | Gravity.START);
        lp.leftMargin = -dp(48); // offscreen so it isn't visible to the user
        root.addView(keyboardCapture, lp);
    }

    private static final int PK_LCTRL = 224;
    private static final int PK_LSHIFT = 225;
    private static final int PK_LALT = 226;
    private static final int PK_LGUI = 227;

    /** Non-typeable Private Use Area character used as a placeholder in the
     *  hidden keyboardCapture EditText. Lets us detect backspaces even when
     *  the user has cleared the field, without colliding with any character
     *  a real keyboard can produce (including spacebar — previously this was
     *  ' ' which silently ate every space typed). */
    private static final String CAPTURE_SENTINEL = "";

    /** Send a key press+release surrounded by modifier press/release pairs from
     *  the accessory bar plus an optional implicit shift. One-shot modifiers
     *  are cleared via {@link ImeAccessoryBar#consumeArmedModifiers()}. */
    private void sendWithAccessoryModifiers(int parsecKey, boolean implicitShift) {
        int mods = imeBar != null ? imeBar.currentModifiers() : 0;
        if (implicitShift) mods |= ImeAccessoryBar.MOD_SHIFT;
        ShortcutPresets.dispatchChord(mods, parsecKey, this::sendKey);
        if (imeBar != null) imeBar.consumeArmedModifiers();
    }

    private void sendCharToHost(char ch) {
        if (ch == CAPTURE_SENTINEL.charAt(0)) {
            // Sentinel char — used to detect backspaces; don't forward to host.
            return;
        }
        int pk = KeyMap.fromChar(ch);
        if (pk == 0) return;
        sendWithAccessoryModifiers(pk, KeyMap.needsShift(ch));
    }

    private void sendKeyToHost(int parsecKey, boolean withShift) {
        sendWithAccessoryModifiers(parsecKey, withShift);
    }

    private void tickHealthCheck() {
        if (isFinishing() || isDestroyed()) return;
        if (isReconnecting || parsec == null) {
            scheduleNextHealthCheck();
            return;
        }
        boolean failure;
        try {
            failure = parsec.clientHasNetworkFailure();
        } catch (Throwable t) {
            failure = true;
        }
        if (failure) {
            consecutiveFailureTicks++;
            if (consecutiveFailureTicks >= FAILURE_TICKS_TO_RECONNECT) {
                Log.d("ParsecHealth", "auto-reconnect triggered after "
                        + consecutiveFailureTicks + " failure ticks");
                consecutiveFailureTicks = 0;
                reconnectSession();
                return; // reconnectSession reschedules
            }
        } else {
            // Healthy — reset both the streak and the backoff.
            consecutiveFailureTicks = 0;
            reconnectBackoffMs = 0L;
        }
        scheduleNextHealthCheck();
    }

    private void scheduleNextHealthCheck() {
        if (healthHandler == null) return;
        healthHandler.removeCallbacks(healthCheck);
        healthHandler.postDelayed(healthCheck, HEALTH_CHECK_INTERVAL_MS);
    }

    private void startHealthWatchdog() {
        if (healthHandler == null) healthHandler = new android.os.Handler(getMainLooper());
        healthHandler.removeCallbacks(healthCheck);
        healthHandler.postDelayed(healthCheck, INITIAL_CHECK_DELAY_MS);
        // Reset freeze-detection state on each (re)start so a clean session
        // can't inherit a stale signal from before.
        lastFreezeSignal = 0L;
        freezeUnchangedSamples = 0;
        healthHandler.removeCallbacks(freezeCheck);
        healthHandler.postDelayed(freezeCheck, FREEZE_CHECK_INTERVAL_MS);
    }

    private void stopHealthWatchdog() {
        if (healthHandler != null) {
            healthHandler.removeCallbacks(healthCheck);
            healthHandler.removeCallbacks(freezeCheck);
        }
    }

    // ===================== IO pump (cursor/rumble/clipboard/stats) =========

    private void startIoPump() {
        if (ioHandler == null) ioHandler = new android.os.Handler(getMainLooper());
        ioHandler.removeCallbacks(ioPump);
        ioTickCount = 0L;
        lastFpsSampleMs = 0L;
        syncStatsHud();
        ioHandler.post(ioPump);
    }

    private void stopIoPump() {
        if (ioHandler != null) ioHandler.removeCallbacks(ioPump);
        // Drop relative mode so a paused/ended session doesn't leave the cursor hidden.
        if (surface != null && lastRelativeMode) {
            surface.setRelativeMouseMode(false);
            lastRelativeMode = false;
        }
    }

    /** Fires every 100ms while connected. Consumes the C-side event state the
     *  GL render thread accumulates (cursor pointer-lock mode, rumble, host
     *  clipboard) and refreshes the stats HUD. */
    private void tickIoPump() {
        if (isFinishing() || isDestroyed() || parsec == null) return;
        ioTickCount++;

        // --- Relative (pointer-lock) cursor mode ---
        boolean rel;
        try { rel = parsec.clientGetCursorRelative(); }
        catch (Throwable t) { rel = false; }
        if (rel != lastRelativeMode) {
            lastRelativeMode = rel;
            if (surface != null) surface.setRelativeMouseMode(rel);
            // In pointer-lock the host draws its own cursor; hide ours.
            if (rel && cursorView != null) cursorView.setVisibility(View.GONE);
        }

        // --- Controller rumble (host -> client) ---
        try {
            int r = parsec.clientPollRumble();
            if (r >= 0) {
                int big = (r >> 8) & 0xFF;
                int small = r & 0xFF;
                triggerRumble(big, small);
            }
        } catch (Throwable ignored) {}

        // --- Host clipboard -> Android clipboard (experimental) ---
        try {
            String clip = parsec.clientPollClipboard();
            if (clip != null && !clip.isEmpty() && clipboard != null) {
                clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText("Parsec", clip));
            }
        } catch (Throwable ignored) {}

        // --- Stats HUD (refresh ~2x/sec) ---
        if (statsView != null && statsView.getVisibility() == View.VISIBLE
                && (ioTickCount % 5 == 0)) {
            updateStatsHud();
        }

        if (ioHandler != null) ioHandler.postDelayed(ioPump, IO_PUMP_INTERVAL_MS);
    }

    /** Vibrate to mirror a gamepad rumble. Scales the larger of the two motor
     *  values into a short device vibration. */
    private void triggerRumble(int big, int small) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        int amp = Math.max(big, small);
        if (amp <= 0) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        60, Math.max(1, Math.min(255, amp))));
            } else {
                vibrator.vibrate(60);
            }
        } catch (Throwable ignored) {}
    }

    private void buildStatsView() {
        statsView = new TextView(this);
        statsView.setTextColor(0xFFB9F6CA);
        statsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statsView.setTypeface(Typeface.MONOSPACE);
        statsView.setBackgroundColor(0x99000000);
        statsView.setPadding(dp(8), dp(4), dp(8), dp(4));
        statsView.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        lp.topMargin = dp(8);
        lp.leftMargin = dp(8);
        root.addView(statsView, lp);
    }

    /** Show/hide the stats HUD per the current setting. Called on connect and
     *  when the settings panel closes. */
    private void syncStatsHud() {
        if (statsView == null) return;
        statsView.setVisibility(settings.showStats() ? View.VISIBLE : View.GONE);
    }

    private void updateStatsHud() {
        if (parsec == null || statsView == null) return;
        // FPS from the surface frame counter over the elapsed wall time.
        long now = android.os.SystemClock.uptimeMillis();
        if (surface != null) {
            long frames = surface.framesRenderedSnapshot();
            if (lastFpsSampleMs != 0) {
                long dtMs = now - lastFpsSampleMs;
                if (dtMs > 0) currentFps = (int) Math.round((frames - lastFrameSnapshot) * 1000.0 / dtMs);
            }
            lastFrameSnapshot = frames;
            lastFpsSampleMs = now;
        }
        float dec, net, enc;
        boolean fellBack;
        try {
            dec = parsec.clientGetDecodeLatency();
            net = parsec.clientGetNetworkLatency();
            enc = parsec.clientGetEncodeLatency();
            fellBack = parsec.clientDecoderFellBack();
        } catch (Throwable t) { return; }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(java.util.Locale.US,
                "%d fps  ping %.0fms\ndec %.1fms  enc %.1fms", currentFps, net, dec, enc));
        if (fellBack) sb.append("  [SW decode]");
        // Inline warnings — colorize red when degraded.
        boolean warn = net > 80f || dec > 30f || fellBack;
        statsView.setTextColor(warn ? 0xFFFF8A80 : 0xFFB9F6CA);
        if (net > 120f) sb.append("\n⚠ high latency");
        statsView.setText(sb.toString());
    }

    /** Sidecar watchdog that fires every {@link #FREEZE_CHECK_INTERVAL_MS}
     *  ms and looks at the SDK's reported decode + network latency. If
     *  neither value changes for {@link #FREEZE_TICKS_TO_RECONNECT}
     *  consecutive samples the client is treated as frozen and we force a
     *  reconnect. Complements the existing networkFailure watchdog —
     *  catches "transport is alive but no fresh frames" hangs that the
     *  hard-failure flag doesn't trip on. */
    private long lastFreezeSignal = 0L;
    private int freezeUnchangedSamples = 0;
    private static final long FREEZE_CHECK_INTERVAL_MS = 5000L;
    private static final int FREEZE_TICKS_TO_RECONNECT = 3; // 3 × 5s = 15s
    private final Runnable freezeCheck = this::tickFreezeCheck;

    private void tickFreezeCheck() {
        if (isFinishing() || isDestroyed()) return;
        if (isReconnecting || parsec == null) {
            scheduleNextFreezeCheck();
            return;
        }
        long signal;
        try { signal = parsec.clientGetFreezeSignal(); }
        catch (Throwable t) { signal = 0L; }
        if (signal != 0L && signal == lastFreezeSignal) {
            freezeUnchangedSamples++;
            if (freezeUnchangedSamples >= FREEZE_TICKS_TO_RECONNECT) {
                Log.d("ParsecHealth", "freeze watchdog tripped — signal stuck at 0x"
                        + Long.toHexString(signal) + " for "
                        + (FREEZE_TICKS_TO_RECONNECT * FREEZE_CHECK_INTERVAL_MS / 1000) + "s");
                freezeUnchangedSamples = 0;
                reconnectSession();
                return; // reconnectSession will reschedule
            }
        } else {
            freezeUnchangedSamples = 0;
            lastFreezeSignal = signal;
        }
        scheduleNextFreezeCheck();
    }

    private void scheduleNextFreezeCheck() {
        if (healthHandler == null) return;
        healthHandler.removeCallbacks(freezeCheck);
        healthHandler.postDelayed(freezeCheck, FREEZE_CHECK_INTERVAL_MS);
    }

    /** Deferred connect retry — same Parsec instance, schedule another
     *  clientConnect on a worker thread after a delay so a stale-session
     *  linger on the host clears before we try again. {@code attempt} is
     *  1-based for the retry (1 = first retry, 2 = second, etc.). */
    private void scheduleConnectRetry(final int attempt) {
        if (attempt > 3) {
            statusView.setText("Connect failed after retries.");
            Toast.makeText(this, "Couldn't reach host. Tap a host again to retry.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        statusView.setText("Connecting… (retry " + attempt + ")");
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            if (isFinishing() || isDestroyed() || parsec == null) return;
            new Thread(() -> {
                final int rc = connectWithConfig(parsec, connSessionId, connPeerId);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (rc == parsec.PARSEC_OK) {
                        setupAfterConnect();
                    } else {
                        Log.d("ParsecConnect", "retry " + attempt
                                + " rc=" + rc + " — scheduling next");
                        scheduleConnectRetry(attempt + 1);
                    }
                });
            }, "ParsecConnectRetry").start();
        }, 1500L);
    }

    /** Builds the surface + overlays after a successful clientConnect.
     *  Extracted so both the initial path in {@code onCreate} and the
     *  deferred retry path can share it. */
    private void setupAfterConnect() {
        statusView.setVisibility(View.GONE);
        surface = new ClientGLSurface(getApplicationContext());
        surface.setParsec(parsec);
        applySettingsToSurface();
        surface.setTrackpadListener(this::updateCursorPosition);
        root.addView(surface, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        surface.renderInit();
        buildMouseButtonRow();
        buildKeyboardCapture();
        buildKeyboardButton();
        buildScrollWheelBar();
        buildImeAccessoryBar();
        startHealthWatchdog();
        startIoPump();
    }

    /** Tear down the current Parsec session and reconnect using the cached
     *  sessionId / peerId. Lets the user recover from "session died while
     *  backgrounded / network dropped" without going back to the host list. */
    private void reconnectSession() {
        if (connSessionId == null || connPeerId == null) {
            Toast.makeText(this, "No saved connection to reconnect.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (isReconnecting) return;
        isReconnecting = true;
        statusView.setText("Reconnecting…");
        statusView.setVisibility(View.VISIBLE);

        // KEEP THE GL SURFACE ALIVE across reconnects. Tearing it down and
        // recreating it forces a new EGL context, and the Parsec SDK's cached
        // GL handles from the previous context become invalid → segfault.
        // We just detach the dead Parsec instance from the surface, dispose
        // it on a worker, then hand the freshly-connected Parsec back to the
        // same surface.
        if (surface != null) surface.setParsec(null);
        final Parsec dying = parsec;
        parsec = null;
        heldButtonCount = 0;
        if (imeBar != null) imeBar.clearLatchedModifiers();

        new Thread(() -> {
            if (dying != null) {
                try { dying.clientDestroy(); } catch (Throwable ignored) {}
                try { dying.destroy(); } catch (Throwable ignored) {}
            }
            final Parsec p = new Parsec();
            p.setLogCallback();
            p.init();
            final int rc = connectWithConfig(p, connSessionId, connPeerId);
            runOnUiThread(() -> {
                isReconnecting = false;
                if (rc != 0) {
                    // Failed — bump backoff and schedule another attempt.
                    long next = Math.max(reconnectBackoffMs * 2,
                            RECONNECT_BACKOFF_BASE_MS);
                    reconnectBackoffMs = Math.min(next, RECONNECT_BACKOFF_MAX_MS);
                    statusView.setText("Reconnect failed (code " + rc + ") — retrying in "
                            + (reconnectBackoffMs / 1000) + "s");
                    try { p.clientDestroy(); } catch (Throwable ignored) {}
                    try { p.destroy(); } catch (Throwable ignored) {}
                    if (healthHandler != null) {
                        healthHandler.removeCallbacks(healthCheck);
                        healthHandler.postDelayed(this::reconnectSession, reconnectBackoffMs);
                    }
                    return;
                }
                // SDK 尺寸由 Surface 在重新绑定时恢复，不能使用可能包含键盘区域的 root 尺寸。
                reconnectBackoffMs = 0L;
                consecutiveFailureTicks = 0;
                parsec = p;
                if (surface == null) {
                    // Defensive: rebuild the surface only if it's truly gone
                    // (e.g. shutdown raced an early activity teardown).
                    surface = new ClientGLSurface(getApplicationContext());
                    surface.setTrackpadListener(this::updateCursorPosition);
                    root.addView(surface, 0, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    surface.renderInit();
                }
                surface.setParsec(parsec);
                applySettingsToSurface();
                statusView.setVisibility(View.GONE);
                scheduleNextHealthCheck();
                startIoPump();
            });
        }, "ParsecReconnect").start();
    }

    /** Toggle the on-screen virtual gamepad overlay. Floats above the GL
     *  surface in landscape and emits gamepad messages on the dedicated
     *  virtual-pad id so it doesn't collide with a connected physical pad. */
    private void toggleVirtualGamepad() {
        if (virtualGamepad != null) {
            // Send a final unplug so the host doesn't hold stale state.
            if (parsec != null) {
                try { parsec.clientSendGamepadUnplug(VIRTUAL_GAMEPAD_ID); }
                catch (Throwable ignored) {}
            }
            root.removeView(virtualGamepad);
            virtualGamepad = null;
            rebuildSessionFab();
            return;
        }
        virtualGamepad = new VirtualGamepad(this, new VirtualGamepad.Listener() {
            @Override public void onButton(int parsecButton, boolean pressed) {
                if (parsec == null) return;
                parsec.clientSendGamepadButton(VIRTUAL_GAMEPAD_ID, parsecButton, pressed);
            }
            @Override public void onAxis(int parsecAxis, int value) {
                if (parsec == null) return;
                parsec.clientSendGamepadAxis(VIRTUAL_GAMEPAD_ID, parsecAxis, value);
            }
        });
        root.addView(virtualGamepad, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rebuildSessionFab();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Forward physical gamepad button presses straight to Parsec.
        if (GamepadInputHandler.handleKeyEvent(parsec, event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        // Forward physical gamepad stick / trigger axis updates.
        if (GamepadInputHandler.handleMotionEvent(parsec, ev)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    /** Send the phone's current clipboard text to the host as Parsec user-data.
     *  Best-effort: whether the host pastes it depends on the host honoring
     *  the reserved clipboard message id. */
    private void sendClipboardToHost() {
        if (parsec == null || clipboard == null) return;
        CharSequence text = null;
        if (clipboard.hasPrimaryClip() && clipboard.getPrimaryClip() != null
                && clipboard.getPrimaryClip().getItemCount() > 0) {
            text = clipboard.getPrimaryClip().getItemAt(0)
                    .coerceToText(this);
        }
        if (text == null || text.length() == 0) {
            Toast.makeText(this, "Clipboard is empty.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            parsec.clientSendUserData(Parsec.CLIPBOARD_MSG_ID, text.toString());
            Toast.makeText(this, "Sent clipboard to host.", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Couldn't send clipboard.", Toast.LENGTH_SHORT).show();
        }
    }

    /** Fire the Ctrl+Alt+Del chord as a single sequence. Note: by default
     *  Windows blocks software-injected SAS; to make this work the host needs
     *  {@code host_ctrl_alt_del=1} in its Parsec config. */
    private void sendCtrlAltDel() {
        sendKey(PK_LCTRL, true);
        sendKey(PK_LALT,  true);
        sendKey(KeyMap.KEY_DELETE, true);
        sendKey(KeyMap.KEY_DELETE, false);
        sendKey(PK_LALT,  false);
        sendKey(PK_LCTRL, false);
    }

    private void sendKey(int parsecKey, boolean pressed) {
        if (parsec != null) {
            int rc = parsec.clientSendKeyboard(parsecKey, 0, pressed);
            Log.d("ParsecKey", "sendKey key=" + parsecKey + " pressed=" + pressed + " rc=" + rc);
        }
    }

    /** Show/hide the soft keyboard. Focuses the hidden capture EditText so the
     *  IME has somewhere to send characters. */
    private void toggleKeyboard() {
        if (keyboardCapture == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        boolean imeVisible = imeBar != null && imeBar.getVisibility() == View.VISIBLE;
        if (imeVisible) {
            imm.hideSoftInputFromWindow(keyboardCapture.getWindowToken(), 0);
        } else {
            keyboardCapture.setFocusable(true);
            keyboardCapture.setFocusableInTouchMode(true);
            keyboardCapture.requestFocus();
            imm.showSoftInput(keyboardCapture, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void buildKeyboardButton() {
        if (keyboardButton != null) return;
        keyboardButton = new ImageButton(this);
        keyboardButton.setImageResource(R.drawable.ic_keyboard);
        keyboardButton.setImageTintList(ColorStateList.valueOf(MaterialUi.color(this,
                com.google.android.material.R.attr.colorOnPrimaryContainer)));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(MaterialUi.color(this,
                com.google.android.material.R.attr.colorPrimaryContainer));
        keyboardButton.setBackground(bg);
        keyboardButton.setOnClickListener(v -> toggleKeyboard());

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.BOTTOM | Gravity.END);
        lp.bottomMargin = dp(16);
        lp.rightMargin = dp(16);
        root.addView(keyboardButton, lp);
        updateKeyboardButton();
    }

    private void updateKeyboardButton() {
        if (keyboardButton == null) return;
        keyboardButton.setVisibility(
                settings.showKeyboardButton() && !settings.noOverlay()
                        ? View.VISIBLE : View.GONE);
    }

    private void buildScrollWheelBar() {
        if (scrollWheelBar != null) return;
        scrollWheelBar = new ScrollWheelBar(this, ticksY -> {
            if (surface != null) surface.sendScrollDelta(0, ticksY);
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                dp(ScrollWheelLogic.BAR_WIDTH_DP), dp(ScrollWheelLogic.BAR_PREFERRED_HEIGHT_DP),
                Gravity.TOP | Gravity.END);
        root.addView(scrollWheelBar, lp);
        updateScrollWheelBar();
    }

    private void updateScrollWheelBar() {
        if (scrollWheelBar == null) return;
        if (settings.noOverlay()) {
            scrollWheelBar.reset();
            scrollWheelBar.setVisibility(View.GONE);
            return;
        }
        applyCutoutToOverlayButtons();
    }

    private void buildRotationButton() {
        rotationButton = new ImageButton(this);
        rotationButton.setImageResource(R.drawable.ic_screen_rotation);
        rotationButton.setContentDescription("顺时针旋转画面 90 度");
        rotationButton.setImageTintList(ColorStateList.valueOf(MaterialUi.color(this,
                com.google.android.material.R.attr.colorOnPrimaryContainer)));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(MaterialUi.color(this,
                com.google.android.material.R.attr.colorPrimaryContainer));
        rotationButton.setBackground(bg);
        rotationButton.setOnClickListener(v -> rotateVideo());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = dp(16);
        lp.bottomMargin = dp(16);
        root.addView(rotationButton, lp);
        rotationButton.setVisibility(settings.noOverlay() ? View.GONE : View.VISIBLE);
    }

    private void rotateVideo() {
        settings.videoQuarterTurns(settings.videoQuarterTurns() + 1);
        if (surface != null) {
            surface.resetZoom();
            surface.setVideoQuarterTurns(settings.videoQuarterTurns());
        }
        rebuildSessionFab();
    }

    /** Accessory bar that floats above the soft keyboard with Ctrl/Alt/⊞/Shift
     *  modifiers and Esc/Tab/arrows/Home/End/PgUp/PgDn/Ins/Del/F1–F12. */
    private void buildImeAccessoryBar() {
        if (imeBar != null) return;
        imeBar = new ImeAccessoryBar(this, new ImeAccessoryBar.Listener() {
            @Override public void onSpecialKey(int parsecKey) {
                Log.d("ParsecIME", "onSpecialKey parsecKey=" + parsecKey);
                sendWithAccessoryModifiers(parsecKey, false);
            }
            @Override public void onModifierTap(int parsecKey) {
                Log.d("ParsecIME", "onModifierTap parsecKey=" + parsecKey);
                // Single-tap of a modifier fires a momentary press+release
                // (e.g. ⊞ alone opens Start menu).
                sendKey(parsecKey, true);
                sendKey(parsecKey, false);
            }
            @Override public void onShortcut(ShortcutPresets.Shortcut shortcut) {
                Log.d("ParsecIME", "onShortcut " + shortcut.description);
                ShortcutPresets.dispatch(shortcut, ParsecActivity.this::sendKey);
            }
            @Override public void onEditShortcuts() {
                ShortcutManagerDialog.show(ParsecActivity.this, settings,
                        ParsecActivity.this::refreshImeShortcuts);
            }
            @Override public void onModifiersChanged(int modBitmask) { /* state only */ }
        });
        imeBar.setShortcuts(settings.shortcuts());
        imeBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        root.addView(imeBar, lp);

        // Track the IME's bottom inset using the modern API. The lambda is
        // invoked every time the IME shows/hides so we can position the bar
        // immediately above it and trim the desktop letterbox to share the
        // remaining vertical space with the keyboard.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int imeBottom = 0;
            int navBottom = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            }
            Log.d("ParsecIME", "onApplyWindowInsets imeBottom=" + imeBottom
                    + " navBottom=" + navBottom);
            applyCutoutInsets(insets);
            onImeInsetChanged(imeBottom);
            return insets;
        });
        // Request the listener fire now to pick up an already-shown IME
        if (root.isAttachedToWindow()) root.requestApplyInsets();
    }

    /** Estimated height of the IME accessory bar (Ctrl/Alt/⊞/Shift + action row).
     *  Used directly instead of {@code imeBar.getHeight()} because the bar may
     *  not be laid out yet when the first IME-show inset arrives — reading 0
     *  would let the bar overlap the bottom of the desktop surface. */
    private int imeAccessoryHeightEstimatePx() {
        return dp(ImeAccessoryBar.HEIGHT_DP);
    }

    private void onImeInsetChanged(int imeBottomPx) {
        imeBottomInset = imeBottomPx;
        boolean imeVisible = imeBottomPx > 0;
        int barH = imeAccessoryHeightEstimatePx();

        // Accessory bar sits directly above the IME.
        if (imeBar != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) imeBar.getLayoutParams();
            lp.bottomMargin = imeBottomPx;
            lp.height = barH;
            imeBar.setLayoutParams(lp);
            imeBar.setVisibility(imeVisible ? View.VISIBLE : View.GONE);
            imeAccessoryHeightPx = barH;
        }

        // Dynamic viewport: when the keyboard is open, absorb its height into
        // the host's existing letterbox space FIRST before shrinking the
        // surface. So on a foldable showing 16:9 content on a near-square
        // screen, the keyboard slides into the bottom letterbox and the
        // host content keeps its full size.
        if (surface != null) {
            FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) surface.getLayoutParams();
            if (slp != null) {
                int reservedBottom = imeVisible ? imeBottomPx + barH : 0;
                int letterboxBottom = computeBottomLetterboxPx();
                // If the IME + bar fit entirely inside the existing bottom
                // letterbox, leave the surface at full size (host content
                // unchanged). Otherwise shrink the surface so its bottom edge
                // sits exactly at the top of the accessory bar — the host
                // content is then re-fit by Parsec into the smaller surface.
                int targetBottomMargin = (reservedBottom > letterboxBottom)
                        ? reservedBottom : 0;
                if (slp.bottomMargin != targetBottomMargin) {
                    slp.bottomMargin = targetBottomMargin;
                    surface.setLayoutParams(slp);
                }
            }
        }

        int liftBy = imeVisible ? imeBottomPx + barH + dp(8) : dp(16);
        applyCutoutToOverlayButtons();

        // Mouse-button row: two modes.
        //  • Default (never dragged) — adjust its bottomMargin so it rides
        //    above the accessory bar when the IME opens.
        //  • User-positioned (dragged) — if the row would be covered by the
        //    IME, temporarily translate it just above the bar; restore the
        //    user's position when the IME closes.
        if (mouseButtonRow != null) {
            boolean userPositioned =
                    settings.mouseRowX() >= 0 && settings.mouseRowY() >= 0;
            if (!userPositioned) {
                FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) mouseButtonRow.getLayoutParams();
                mlp.bottomMargin = liftBy;
                mouseButtonRow.setLayoutParams(mlp);
            } else if (imeVisible) {
                // The IME (+ accessory bar) occludes from the top of imeBar
                // downwards. If the row's bottom edge crosses that, slide it up.
                int rowH = mouseButtonRow.getHeight();
                int rootH = root.getHeight();
                float occlusionTop = rootH - imeBottomPx - barH;
                float currentY = mouseButtonRow.getY();
                if (currentY + rowH > occlusionTop) {
                    if (mouseRowImeBackupY == null) mouseRowImeBackupY = currentY;
                    float targetY = Math.max(0, occlusionTop - rowH - dp(8));
                    mouseButtonRow.setY(targetY);
                }
            } else if (mouseRowImeBackupY != null) {
                // IME closed — restore the user's drag position.
                mouseButtonRow.setY(mouseRowImeBackupY);
                mouseRowImeBackupY = null;
            }
        }
    }

    /** Compute the current bottom letterbox space (in pixels) inside the
     *  surface, based on the host aspect and the surface dimensions. */
    private int computeBottomLetterboxPx() {
        if (root == null) return 0;
        int sw = root.getWidth();
        int sh = root.getHeight();
        if (sw <= 0 || sh <= 0) return 0;
        int hostW = settings.hostWidth();
        int hostH = settings.hostHeight();
        if (hostW <= 0 || hostH <= 0) return 0;
        // Aspect-fit: host fills width OR height while preserving aspect.
        float hostAspect = (float) hostW / hostH;
        float screenAspect = (float) sw / sh;
        int renderedHeight;
        if (screenAspect > hostAspect) {
            // Screen wider than host → fills full height, side letterbox.
            renderedHeight = sh;
        } else {
            // Screen taller than host → fills full width, top+bottom letterbox.
            renderedHeight = Math.round(sw / hostAspect);
        }
        int totalLetterboxV = Math.max(0, sh - renderedHeight);
        // Symmetric — bottom half of the letterbox is what can absorb the IME.
        return totalLetterboxV / 2;
    }

    /** Cached display-cutout safe insets. Surface + root are deliberately
     *  NOT padded with these — the host frame should render edge-to-edge
     *  underneath any camera punch-out, matching how the host desktop fills
     *  a normal monitor. Only the floating overlay buttons add these to
     *  their own edge margins so they steer clear of the cutout. */
    private int cutoutSafeLeftPx = 0;
    private int cutoutSafeTopPx = 0;
    private int cutoutSafeRightPx = 0;
    private int cutoutSafeBottomPx = 0;

    private void applyCutoutInsets(WindowInsets insets) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        android.view.DisplayCutout cutout = insets.getDisplayCutout();
        if (cutout == null) {
            cutoutSafeLeftPx = cutoutSafeTopPx = cutoutSafeRightPx = cutoutSafeBottomPx = 0;
        } else {
            cutoutSafeLeftPx   = cutout.getSafeInsetLeft();
            cutoutSafeTopPx    = cutout.getSafeInsetTop();
            cutoutSafeRightPx  = cutout.getSafeInsetRight();
            cutoutSafeBottomPx = cutout.getSafeInsetBottom();
        }
        // Surface fills the full root. Clear any padding a previous build set.
        if (root != null) root.setPadding(0, 0, 0, 0);
        // Re-apply button positions so they pick up the new safe-edge inset.
        applyCutoutToOverlayButtons();
    }

    /** 浮动按钮避开刘海、键盘和窄屏下的鼠标按键栏，不改变视频 Surface。 */
    private void applyCutoutToOverlayButtons() {
        int bottom = imeBottomInset > 0
                ? imeBottomInset + imeAccessoryHeightEstimatePx() + dp(8) : dp(16);
        if (mouseButtonRow != null && mouseButtonRow.getVisibility() == View.VISIBLE
                && root.getWidth() < mouseButtonRow.getWidth() + dp(128)) {
            bottom += mouseButtonRow.getHeight() + dp(8);
        }
        bottom += cutoutSafeBottomPx;
        positionSessionButton(rotationButton, true, bottom);
        positionSessionButton(keyboardButton, false, bottom);
        positionScrollWheelBar(bottom);
    }

    private void positionScrollWheelBar(int bottom) {
        if (scrollWheelBar == null) return;
        if (settings.noOverlay()) {
            scrollWheelBar.setVisibility(View.GONE);
            return;
        }
        ScrollWheelLogic.BarPlacement placement = new ScrollWheelLogic.BarPlacement();
        ScrollWheelLogic.computeBarPlacement(
                placement,
                root.getHeight(),
                bottom,
                settings.showKeyboardButton(),
                cutoutSafeRightPx,
                getResources().getDisplayMetrics().density);
        if (!placement.visible) {
            scrollWheelBar.reset();
            scrollWheelBar.setVisibility(View.GONE);
            return;
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) scrollWheelBar.getLayoutParams();
        if (lp.topMargin != placement.topPx
                || lp.height != placement.heightPx
                || lp.rightMargin != placement.rightMarginPx) {
            lp.topMargin = placement.topPx;
            lp.height = placement.heightPx;
            lp.rightMargin = placement.rightMarginPx;
            scrollWheelBar.setLayoutParams(lp);
        }
        scrollWheelBar.setVisibility(View.VISIBLE);
    }

    private void positionSessionButton(ImageButton button, boolean left, int bottom) {
        if (button == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) button.getLayoutParams();
        int edge = dp(16) + (left ? cutoutSafeLeftPx : cutoutSafeRightPx);
        if (lp.bottomMargin == bottom && (left ? lp.leftMargin : lp.rightMargin) == edge) return;
        lp.bottomMargin = bottom;
        if (left) lp.leftMargin = edge;
        else lp.rightMargin = edge;
        button.setLayoutParams(lp);
    }

    private View makeCursor() {
        View v = new View(this);
        v.setBackgroundResource(R.drawable.ic_mouse_pointer);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private int cursorSizePx() {
        // 箭头尖端位于图形坐标 (1, 1)，热点随用户设置等比缩放。
        return Math.max(dp(12), Math.round(dp(24) * settings.cursorScale()));
    }

    /** Apply the user's orientation preference (auto / landscape / portrait)
     *  via setRequestedOrientation. Re-callable from Settings → applies live. */
    private void applyOrientationFromSettings() {
        String mode = settings.orientation();
        int orient;
        switch (mode) {
            case Settings.ORIENT_LANDSCAPE:
                orient = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; break;
            case Settings.ORIENT_PORTRAIT:
                orient = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; break;
            default:
                orient = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR; break;
        }
        setRequestedOrientation(orient);
    }

    /** Single choke point for clientConnect so the user's Settings
     *  (software-decode + requested host resolution/refresh) are applied
     *  consistently on the initial connect, retries, and reconnects. */
    private int connectWithConfig(Parsec p, String sessionId, String peerId) {
        return p.clientConnect(sessionId, peerId,
                settings.decoderSoftwareFlag(),
                settings.configResolutionX(),
                settings.configResolutionY(),
                settings.configRefreshRate());
    }

    private void applySettingsToSurface() {
        if (surface == null) return;
        surface.setVideoQuarterTurns(settings.videoQuarterTurns());
        surface.setTrackpadMode(settings.isTouchpadMode());
        surface.setSensitivity(settings.mouseSensitivity());
        surface.setScrollSensitivity(settings.scrollSensitivity());
        if (cursorView != null) {
            int sz = cursorSizePx();
            ViewGroup.LayoutParams lp = cursorView.getLayoutParams();
            if (lp != null) {
                lp.width = sz; lp.height = sz;
                cursorView.setLayoutParams(lp);
            }
        }
        if (fab != null) fab.setVisible(!settings.noOverlay());
        updateMouseButtonRow();
        updateKeyboardButton();
        updateScrollWheelBar();
        if (rotationButton != null) {
            rotationButton.setVisibility(settings.noOverlay() ? View.GONE : View.VISIBLE);
        }
        applyCutoutToOverlayButtons();
        refreshImeShortcuts();
        // Re-apply orientation in case user changed it from the in-session
        // settings panel.
        applyOrientationFromSettings();
    }

    private void refreshImeShortcuts() {
        if (imeBar != null) imeBar.setShortcuts(settings.shortcuts());
    }

    private void openSettings() {
        if (settingsOverlay != null) return;
        settingsOverlay = SettingsPanel.build(this, settings, this::closeSettings);
        root.addView(settingsOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void closeSettings() {
        if (settingsOverlay != null) {
            root.removeView(settingsOverlay);
            settingsOverlay = null;
            applySettingsToSurface();
            syncStatsHud(); // user may have toggled Show Performance Stats
        }
    }

    private void applyImmersive() {
        Window window = getWindow();
        // Edge-to-edge: extend the layout under system bars (does NOT relocate
        // the window — leaves the Material3 NoActionBar theme to handle bounds).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            window.getDecorView();
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
        if (root != null) {
            root.setFitsSystemWindows(false);
            // Insets listener intentionally NOT set here: buildImeAccessoryBar
            // installs its own listener that tracks IME state. Re-applying
            // immersive on onResume must not overwrite it.
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // 4-finger tap recovery: if any single gesture reaches 4 simultaneous
        // pointers, snap the FAB and mouse-button row back to their default
        // positions so the user can recover from accidentally dragging them
        // offscreen.
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gestureMaxPointerCount = 1;
                gestureStartMs = System.currentTimeMillis();
                break;
            case MotionEvent.ACTION_POINTER_DOWN: {
                int pc = ev.getPointerCount();
                if (pc > gestureMaxPointerCount) gestureMaxPointerCount = pc;
                if (gestureMaxPointerCount >= 4
                        && System.currentTimeMillis() - gestureStartMs < FOUR_FINGER_TAP_WINDOW_MS) {
                    triggerOverlayReset();
                    // Reset only once per gesture
                    gestureMaxPointerCount = 0;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                gestureMaxPointerCount = 0;
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Recovery hatch invoked by a 4-finger tap. Snaps overlays back to their
     *  default positions and clears any saved drag location, so a user who
     *  has dragged the mouse row or FAB offscreen can get them back. */
    private void triggerOverlayReset() {
        if (fab != null) fab.resetPosition();
        if (mouseButtonRow != null) {
            settings.resetMouseRowPosition();
            mouseRowImeBackupY = null;
            // Clear drag translation so the LayoutParams gravity takes over again.
            mouseButtonRow.setTranslationX(0);
            mouseButtonRow.setTranslationY(0);
            FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) mouseButtonRow.getLayoutParams();
            mlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            mlp.bottomMargin = dp(16);
            mouseButtonRow.setLayoutParams(mlp);
        }
        Toast.makeText(this, "Controls reset", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (surface != null) {
            surface.resetTouchState();
            surface.resetZoom();
        }
        applyImmersive();
        if (fab != null) fab.hideMenu();
        // 新尺寸由布局回调处理，不能在配置回调中继续使用旧的竖屏边界。
        root.requestLayout();
    }

    /** Run after a fold/unfold (or other config change) once the layout pass
     *  has produced new dimensions. Re-centers the desktop view, releases any
     *  phantom input state, and re-clamps overlays so the user can't lose them
     *  by folding around them. */
    private void recoverFromConfigurationChange() {
        // FIRST: clear any stale layout state (e.g. surface bottomMargin from a
        // pre-fold IME-open scenario) so the surface re-occupies the full root.
        // This must happen BEFORE the GL onSurfaceChanged callback fires, so
        // the host frame is centered against the correct viewport.
        if (surface != null) {
            FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) surface.getLayoutParams();
            if (slp != null && slp.bottomMargin != 0) {
                slp.bottomMargin = 0;
                surface.setLayoutParams(slp);
            }
            surface.requestLayout();
        }
        // Release any locked/armed modifiers — the host may not have received
        // the matching release events if the gesture was interrupted by fold.
        if (imeBar != null) imeBar.clearLatchedModifiers();
        heldButtonCount = 0;
        if (fab != null) fab.resetPosition();
        onImeInsetChanged(imeBottomInset);
        // Re-clamp user-positioned mouse-button row so it can't drift offscreen.
        reclampMouseRow();
        // After the next layout pass, reset touch state & cursor against the
        // freshly-laid-out surface dimensions.
        root.post(() -> {
            if (surface != null) surface.resetTouchState();
        });
    }

    /** If the mouse-button row has a saved drag position, clamp it to the
     *  current viewport bounds. Folding from large→small screen can leave the
     *  saved coords entirely offscreen. */
    private void reclampMouseRow() {
        if (mouseButtonRow == null) return;
        float sx = settings.mouseRowX();
        float sy = settings.mouseRowY();
        if (sx < 0 || sy < 0) return; // never dragged
        int rw = root.getWidth();
        int rh = root.getHeight();
        int rowW = mouseButtonRow.getWidth();
        int rowH = mouseButtonRow.getHeight();
        if (rw <= 0 || rh <= 0 || rowW <= 0 || rowH <= 0) return;
        // If the row would be more than half offscreen, snap it back to the
        // default bottom-center placement and forget the saved position.
        float maxX = Math.max(0, rw - rowW);
        float maxY = Math.max(0, rh - rowH);
        boolean wayOff = sx > rw - rowW / 2f || sy > rh - rowH / 2f
                || sx + rowW / 2f < 0 || sy + rowH / 2f < 0;
        if (wayOff) {
            settings.resetMouseRowPosition();
            mouseRowImeBackupY = null;
            mouseButtonRow.setTranslationX(0);
            mouseButtonRow.setTranslationY(0);
            FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) mouseButtonRow.getLayoutParams();
            mlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            mlp.bottomMargin = dp(16);
            mouseButtonRow.setLayoutParams(mlp);
            return;
        }
        float cx = Math.min(Math.max(0, sx), maxX);
        float cy = Math.min(Math.max(0, sy), maxY);
        if (cx != sx || cy != sy) settings.mouseRowPosition(cx, cy);
        mouseButtonRow.setX(cx);
        mouseButtonRow.setY(cy);
    }

    @Override
    protected void onPause() {
        if (scrollWheelBar != null) scrollWheelBar.reset();
        if (surface != null) surface.onPause();
        // Release any held physical-gamepad inputs so the host doesn't see a
        // stuck button while we're backgrounded.
        GamepadInputHandler.unplug(parsec);
        // Pause the watchdog while backgrounded; checking a dead session over
        // and over while the OS has the network paused is pointless.
        stopHealthWatchdog();
        stopIoPump();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (surface != null) surface.onResume();
        applyImmersive();
        // Resume the watchdog. If we came back from background and the session
        // died, the first health tick (5s after resume) will catch it and
        // auto-reconnect within ~2 ticks.
        if (parsec != null) { startHealthWatchdog(); startIoPump(); }
    }

    @Override
    protected void onDestroy() {
        if (scrollWheelBar != null) scrollWheelBar.reset();
        stopHealthWatchdog();
        stopIoPump();
        if (surface != null) surface.shutdown();
        if (parsec != null) {
            parsec.clientDestroy();
            parsec.destroy();
            parsec = null;
        }
        super.onDestroy();
    }
}
