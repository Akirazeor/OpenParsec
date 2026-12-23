package com.example.parsecdemo;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Looper;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.widget.Toast;


import parsec.bindings.Parsec;

/** 视频和输入共用同一个 View；SDK 负责缓冲区内的黑边与主机分辨率映射。 */
public class ClientGLSurface extends TextureView implements TextureView.SurfaceTextureListener {
    public interface TrackpadListener {
        void onTrackpadCursorChanged(float x, float y, boolean visible);
    }

    private Parsec parsec;
    private final Object parsecLock = new Object();
    private final Object audioLock = new Object();
    private volatile boolean parsecAlive = false;

    private volatile int surfaceWidth = 0;
    private volatile int surfaceHeight = 0;
    private int glViewportX = 0;
    private int glViewportY = 0;
    private int glViewportWidth = 0;
    private int glViewportHeight = 0;
    private boolean viewportSynced = false;
    // SDK 的首次有效定位属于连接，不随旋转或手势重置。
    private enum MouseSync { WAITING_FOR_VIDEO, NEEDS_POSITION, READY }
    private MouseSync mouseSync = MouseSync.WAITING_FOR_VIDEO;
    private boolean inRightOverflowZone = false;
    private int lastOverflowHostX, lastOverflowHostY;
    private float lastOverflowViewX, lastOverflowViewY;
    // 取奇数帧间隔，避免 30 fps 视频在 60 Hz 屏幕上总在空帧时采样。
    private static final int FRAME_SIZE_RETRY_FRAMES = 7;
    private static final int FRAME_SIZE_REFRESH_FRAMES = 181;
    private long nextFrameSizeProbe;
    private volatile int videoQuarterTurns;
    private static final int CURSOR_NOTICE_NONE = 0;
    private static final int CURSOR_NOTICE_HIDE = 1;
    private static final int CURSOR_NOTICE_SHOW = 2;
    private final Matrix videoMatrix = new Matrix();
    private final float[] videoMatrixValues = new float[9];
    private final float[] mappedInput = new float[2];
    private final VideoRotation.ViewportLayout viewportLayout = new VideoRotation.ViewportLayout();
    private boolean renderInitialized;
    private boolean renderPaused;
    private VideoRenderer renderer;

    private final java.util.ArrayDeque<String> inputDiagnosticLines = new java.util.ArrayDeque<>();
    private String inputDiagnosticContext = "";
    private volatile boolean inputDiagnosticEnabled;
    private volatile boolean inputDiagnosticViewportPending;
    private boolean inputDiagnosticTexturePending;
    private boolean inputDiagnosticSample;
    private long inputDiagnosticLastMove;
    private float inputDiagnosticLastX, inputDiagnosticLastY;

    private volatile boolean trackpadMode = true;
    private volatile boolean remoteCursorMode;
    private float sensitivity = 1.6f;
    private float relAccumX = 0f;
    private float relAccumY = 0f;
    /** Set by external mouse-button row: when any virtual mouse button is held,
     *  the trackpad surface should NOT generate tap-clicks (we're in drag mode). */
    private volatile boolean externalButtonHeld = false;
    /** When middle-button scroll mode is active, vertical finger movement on the
     *  trackpad is translated into mouse wheel events instead of cursor motion. */
    private volatile boolean scrollMode = false;
    private float scrollAccum = 0f;
    /** Pixels of centroid drift per emitted wheel tick. Smaller = snappier
     *  scrolling. 8px feels close to a Mac/Windows precision touchpad — a
     *  100px finger swipe produces ~12 wheel ticks, which on Windows with
     *  the default 3-lines-per-tick setting is ~36 lines of scroll. */
    private static final float SCROLL_PX_PER_TICK = 8f;
    /** Base multiplier applied to each emitted wheel tick. The Parsec SDK
     *  wheel delta is a small integer; sending 2 per tick gives noticeably
     *  stronger scroll without overflowing the field or causing page-warps.
     *  The user-controllable {@link #scrollSensitivity} scales on top of this. */
    private static final int WHEEL_TICK_BASE = 2;
    /** User-configurable scroll sensitivity multiplier (Settings → Interactivity).
     *  1.0 = default, < 1.0 = slower, > 1.0 = faster. */
    private volatile float scrollSensitivity = 1.0f;
    private volatile float cursorX = 0f;
    private volatile float cursorY = 0f;
    private float lastX = 0f;
    private float lastY = 0f;
    private float downX = 0f;
    private float downY = 0f;
    private long downTime = 0L;
    private volatile boolean touchGestureActive = false;
    private static final float TAP_SLOP_PX = 12f;
    private static final long TAP_MAX_MS = 180L;

    // ----- Multi-touch scroll state (used in both direct & trackpad modes) -----
    /** Engaged when a second finger touches down during a gesture. While true,
     *  finger motion translates to wheel events instead of cursor motion. */
    private boolean twoFingerScroll = false;
    private float twoFingerLastCentroidY = 0f;
    private float twoFingerLastCentroidX = 0f;
    private float twoFingerScrollAccum = 0f;
    private float twoFingerScrollAccumX = 0f;
    /** Tracks whether a two-finger gesture actually scrolled (moved enough to
     *  cross a scroll-tick threshold). Used to distinguish a two-finger TAP
     *  (right click on Win/Mac touchpads) from a two-finger drag. */
    private boolean twoFingerScrollFired = false;
    /** Cursor position at the moment ACTION_DOWN fired. When a second finger
     *  lands shortly after, we restore the cursor to this value so the brief
     *  one-finger drift before the multi-touch gesture engaged doesn't move
     *  the host mouse. */
    private float gestureStartCursorX = 0f, gestureStartCursorY = 0f;
    private long twoFingerDownTime = 0L;
    private float twoFingerDownCentroidX = 0f;
    private float twoFingerDownCentroidY = 0f;
    private static final long TWO_FINGER_TAP_MAX_MS = 220L;
    private static final float TWO_FINGER_TAP_SLOP_PX = 24f;

    // ----- Tap-tap-hold drag (trackpad mode) -----
    /** Time of the most recent ACTION_UP that completed a quick tap. A second
     *  ACTION_DOWN within {@link #TAP_TAP_HOLD_WINDOW_MS} of this time engages
     *  click-and-drag: the left button is held while that finger moves, and
     *  released on its lift. Standard trackpad behavior. */
    private long lastTapUpMs = 0L;
    private float lastTapUpX = 0f, lastTapUpY = 0f;
    private boolean tapTapHoldDragActive = false;
    private static final long TAP_TAP_HOLD_WINDOW_MS = 280L;
    private static final float TAP_TAP_HOLD_SLOP_PX = 32f;

    /** Left button is currently held by direct-touch mode (1-finger drag). */
    private boolean directLeftHeld = false;
    /** Direct-mode click is deferred briefly so a quick second finger can
     *  cancel it (preventing a stray click+drag at the start of a 2-finger
     *  scroll). Null when no pending click. */
    private Runnable directPendingClick = null;
    private static final long DIRECT_CLICK_DEFER_MS = 60L;

    // ----- Pinch zoom + pan (RustDesk-style, opt-in) -----
    /** Gating flag. When OFF (default), pinch / two-finger gestures pass
     *  through to the regular trackpad-style touch handler so the host
     *  sees them as normal scroll/touch input — no view-level zoom. When
     *  ON, two fingers zoom + pan the local GL surface. Toggled from the
     *  in-session FAB menu. */
    private volatile boolean zoomEnabled = false;
    private ScaleGestureDetector scaleDetector;
    private float zoom = 1.0f;
    private float panX = 0f, panY = 0f;
    private static final float MIN_ZOOM = 1.0f;
    private static final float MAX_ZOOM = 5.0f;
    /** Triggered when the user is actively pinching. Suppresses cursor /
     *  scroll handling so the pinch doesn't double-fire as e.g. a wheel
     *  event. */
    private boolean pinching = false;
    /** True for the duration of a 2-finger gesture once we've decided it's
     *  a PAN (not a scroll). Switching mid-gesture would feel jittery, so
     *  the decision sticks until all fingers lift. */
    private boolean panning = false;


    private TrackpadListener trackpadListener;
    private final java.util.concurrent.atomic.AtomicBoolean cursorNoticePosted =
            new java.util.concurrent.atomic.AtomicBoolean();
    private final Runnable cursorNotice = () -> {
        cursorNoticePosted.set(false);
        dispatchCursorNotice();
    };

    private void dispatchCursorNotice() {
        if (trackpadListener != null) {
            trackpadListener.onTrackpadCursorChanged(cursorX, cursorY,
                    parsecAlive && shouldShowLocalCursor());
        }
    }

    public ClientGLSurface(Context context) {
        super(context);
        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                        pinching = true;
                        return true;
                    }
                    @Override public boolean onScale(ScaleGestureDetector d) {
                        float prevZoom = zoom;
                        float newZoom = clamp(zoom * d.getScaleFactor(), MIN_ZOOM, MAX_ZOOM);
                        if (newZoom == prevZoom) return true;
                        // Zoom around the gesture focal point so the pixel
                        // under the user's fingers stays put.
                        float fx = d.getFocusX();
                        float fy = d.getFocusY();
                        float ratio = newZoom / prevZoom;
                        // Solve: new_pan + fx * new_zoom = old_pan + fx * old_zoom
                        // (we want the host pixel currently under fx to remain
                        // under fx after the scale change).
                        panX = fx - (fx - panX) * ratio;
                        panY = fy - (fy - panY) * ratio;
                        zoom = newZoom;
                        clampPanAndApply();
                        return true;
                    }
                    @Override public void onScaleEnd(ScaleGestureDetector d) {
                        pinching = false;
                    }
                });
    }

    /** Apply current zoom/pan as View transforms. Touch events are
     *  matrix-inverted by Android automatically, so motion coordinates
     *  reported to onTouchEvent stay in the un-transformed local space —
     *  no manual remapping required for cursor / direct-touch dispatch. */
    private void applyTransform() {
        setPivotX(0f);
        setPivotY(0f);
        setScaleX(zoom);
        setScaleY(zoom);
        setTranslationX(panX);
        setTranslationY(panY);
        notifyCursor(shouldShowLocalCursor());
    }

    /** Clamp pan so the scaled surface can't be dragged completely off the
     *  visible area. At zoom=1 this snaps pan to (0,0). */
    private void clampPanAndApply() {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            float scaledW = w * zoom;
            float scaledH = h * zoom;
            float minX = w - scaledW; // negative or zero
            float minY = h - scaledH;
            if (zoom <= 1.001f) {
                panX = 0f;
                panY = 0f;
            } else {
                if (panX > 0) panX = 0;
                if (panX < minX) panX = minX;
                if (panY > 0) panY = 0;
                if (panY < minY) panY = minY;
            }
        }
        applyTransform();
    }

    /** Reset zoom/pan back to 1× / centered. Called from the FAB menu. */
    public void resetZoom() {
        zoom = 1.0f;
        panX = panY = 0f;
        clampPanAndApply();
    }

    public boolean isZoomed() { return zoom > 1.001f; }

    /** Enable / disable view-level pinch zoom. When disabled, two-finger
     *  gestures fall through to the regular trackpad / direct-touch path
     *  (which translates them to host scroll events). Snaps view back to
     *  1× when toggled off so the user doesn't have a permanently-zoomed
     *  surface after disabling. */
    public void setZoomEnabled(boolean enabled) {
        this.zoomEnabled = enabled;
        if (!enabled) {
            pinching = false;
            panning = false;
            resetZoom();
        }
    }
    public boolean isZoomEnabled() { return zoomEnabled; }

    public void setParsec(Parsec parsec) {
        resetTouchState();
        synchronized (audioLock) {
            synchronized (parsecLock) {
                if (this.parsec != parsec) mouseSync = MouseSync.WAITING_FOR_VIDEO;
                this.parsec = parsec;
                this.parsecAlive = parsec != null;
                invalidateViewportLocked();
                if (parsecAlive && surfaceWidth > 0 && surfaceHeight > 0
                        && (renderer == null || !renderer.resizePending)) {
                    parsec.clientSetDimensions(surfaceWidth, surfaceHeight);
                }
            }
        }
        if (parsec != null) startRenderer();
    }

    public void setTrackpadListener(TrackpadListener l) {
        this.trackpadListener = l;
    }

    public void setTrackpadMode(boolean enabled) {
        this.trackpadMode = enabled;
        resetRelativeAccumulator();
        if (!shouldShowLocalCursor()) {
            notifyCursor(false);
            return;
        }
        if (getWidth() > 0 && getHeight() > 0) {
            cursorX = getWidth() / 2f;
            cursorY = getHeight() / 2f;
            sendAbsoluteMotionMapped(cursorX, cursorY);
            notifyCursor(true);
        }
    }

    /** 远端光标由主机画进视频；首次定位后触控板只发相对位移。 */
    public void setRemoteCursorMode(boolean enabled) {
        synchronized (parsecLock) {
            if (remoteCursorMode == enabled) return;
            remoteCursorMode = enabled;
        }
        resetTouchState();
        setPointerIcon(enabled ? PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_NULL) : null);
        notifyCursor(shouldShowLocalCursor());
    }

    private boolean shouldShowLocalCursor() {
        return trackpadMode && !relativeMouseMode && !remoteCursorMode;
    }

    private void resetRelativeAccumulator() {
        synchronized (parsecLock) {
            resetRelativeAccumulatorLocked();
        }
    }

    private void resetRelativeAccumulatorLocked() {
        relAccumX = 0f;
        relAccumY = 0f;
    }

    private void clearOverflowStateLocked() {
        inRightOverflowZone = false;
    }

    private void invalidateViewportLocked() {
        viewportSynced = false;
        viewportLayout.frameWidth = viewportLayout.frameHeight = 0;
        nextFrameSizeProbe = 0;
        clearOverflowStateLocked();
    }

    public boolean isTrackpadMode() { return trackpadMode; }

    public void setSensitivity(float v) { this.sensitivity = Math.max(0.1f, v); }

    /** Setter for the scroll-sensitivity multiplier. Lower bound at 0.1f to
     *  avoid swallowing scroll entirely; upper bound is enforced by the UI
     *  slider in {@code SettingsPanel}. */
    public void setScrollSensitivity(float v) {
        this.scrollSensitivity = Math.max(0.1f, v);
    }

    /** Resolved per-tick wheel delta (base × user multiplier, rounded). */
    private int scaledTick(int ticks) {
        int out = Math.round(ticks * (float) WHEEL_TICK_BASE * scrollSensitivity);
        // Preserve sign even for very small multipliers — at least one notch
        // in the direction the user is dragging so scroll never feels dead.
        if (out == 0 && ticks != 0) out = ticks > 0 ? 1 : -1;
        return out;
    }

    /** When true, suppress the auto-tap-to-click behaviour so the user can hold
     *  an external mouse button and drag with another finger. */
    public void setExternalButtonHeld(boolean held) { this.externalButtonHeld = held; }

    /** When true, vertical drags on the trackpad are translated to wheel ticks. */
    public void setScrollMode(boolean on) {
        this.scrollMode = on;
        this.scrollAccum = 0f;
    }

    /** Emit a wheel event with the user's scroll-sensitivity multiplier
     *  applied. Called by the on-screen middle-button row when the user
     *  drags up/down on the M button itself. */
    public void sendScrollDelta(int ticksX, int ticksY) {
        sendWheel(scaledTick(ticksX), scaledTick(ticksY));
    }

    /** Press or release a specific mouse button (used by the on-screen button row). */
    public void sendButtonExternal(int parsecButton, boolean pressed) {
        synchronized (parsecLock) {
            if (parsecAlive && parsec != null) sendButtonLocked(parsecButton, pressed);
        }
    }


    /** Wipe transient input state so a fold/unfold (which can drop touch events
     *  mid-gesture) doesn't leave us with phantom held buttons, stuck scroll
     *  mode, or a frozen finger position. Releases all mouse buttons on the
     *  host side, clears scroll accumulation, and re-centers the cursor. */
    public void resetTouchState() {
        cancelDirectPendingClick();
        touchGestureActive = false;
        pinching = false;
        panning = false;
        lastMouseButtons = 0;
        lastMousePositionValid = false;
        scrollMode = false;
        scrollAccum = 0f;
        resetRelativeAccumulator();
        externalButtonHeld = false;
        downTime = 0L;
        downX = downY = 0f;
        lastX = lastY = 0f;
        twoFingerScroll = false;
        twoFingerScrollAccum = 0f;
        twoFingerScrollAccumX = 0f;
        twoFingerLastCentroidX = 0f;
        twoFingerLastCentroidY = 0f;
        tapTapHoldDragActive = false;
        directLeftHeld = false;
        lastTapUpMs = 0L;
        synchronized (parsecLock) {
            clearOverflowStateLocked();
            if (parsecAlive && parsec != null) {
                sendButtonLocked(1, false);
                sendButtonLocked(2, false);
                sendButtonLocked(3, false);
            }
        }
        if (getWidth() > 0 && getHeight() > 0) {
            cursorX = getWidth() / 2f;
            cursorY = getHeight() / 2f;
            if (shouldShowLocalCursor()) {
                sendAbsoluteMotionMapped(cursorX, cursorY);
                notifyCursor(true);
            }
        }
    }

    public boolean isInputDiagnosticsRunning() { return inputDiagnosticEnabled; }

    public void startInputDiagnostics(String deviceContext) {
        synchronized (inputDiagnosticLines) {
            inputDiagnosticLines.clear();
            inputDiagnosticContext = deviceContext + "\nview=" + getWidth() + "x" + getHeight()
                    + ", EGL=" + surfaceWidth + "x" + surfaceHeight
                    + ", videoRotation=" + videoQuarterTurns * 90
                    + ", touchpad=" + trackpadMode + ", relative=" + relativeMouseMode
                    + ", remoteCursor=" + remoteCursorMode
                    + ", sensitivity=" + sensitivity
                    + "\nvideoMatrix=" + java.util.Arrays.toString(videoMatrixValues);
        }
        inputDiagnosticLastMove = 0;
        inputDiagnosticSample = false;
        inputDiagnosticTexturePending = true;
        inputDiagnosticViewportPending = true;
        inputDiagnosticEnabled = true;
    }

    public String stopInputDiagnostics() {
        inputDiagnosticEnabled = false;
        inputDiagnosticSample = false;
        synchronized (inputDiagnosticLines) {
            return inputDiagnosticContext + "\n" + String.join("\n", inputDiagnosticLines);
        }
    }

    private void recordInputDiagnostic(String line) {
        if (!inputDiagnosticEnabled) return;
        synchronized (inputDiagnosticLines) {
            if (inputDiagnosticLines.size() == 160) inputDiagnosticLines.removeFirst();
            inputDiagnosticLines.addLast(line);
        }
    }

    private void traceInputEvent(MotionEvent event) {
        inputDiagnosticSample = false;
        if (!inputDiagnosticEnabled) return;
        int action = event.getActionMasked();
        long time = event.getEventTime();
        if ((action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE)
                && time - inputDiagnosticLastMove < 100) return;
        float x = event.getX(), y = event.getY();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_HOVER_ENTER) {
            inputDiagnosticLastX = x;
            inputDiagnosticLastY = y;
        }
        inputDiagnosticSample = true;
        recordInputDiagnostic("event t=" + time + " action=" + action + " source=" + event.getSource()
                + " local=" + x + "," + y + " raw=" + event.getRawX() + "," + event.getRawY()
                + " delta=" + (x - inputDiagnosticLastX) + "," + (y - inputDiagnosticLastY)
                + " relative=" + relativeMouseMode);
        inputDiagnosticLastMove = time;
        inputDiagnosticLastX = x;
        inputDiagnosticLastY = y;
    }

    public void setVideoQuarterTurns(int quarterTurns) {
        int next = quarterTurns & 3;
        if (videoQuarterTurns == next) return;
        videoQuarterTurns = next;
        synchronized (parsecLock) {
            invalidateViewportLocked();
        }
        updateVideoLayout(getWidth(), getHeight());
    }

    private void updateVideoLayout(int width, int height) {
        if (width <= 0 || height <= 0) return;
        boolean sideways = (videoQuarterTurns & 1) != 0;
        int bufferWidth = sideways ? height : width;
        int bufferHeight = sideways ? width : height;
        VideoRotation.textureMatrix(videoMatrixValues, width, height, videoQuarterTurns);
        videoMatrix.setValues(videoMatrixValues);
        setTransform(videoMatrix);
        synchronized (parsecLock) {
            boolean resized = surfaceWidth != bufferWidth || surfaceHeight != bufferHeight;
            if (resized) {
                glViewportX = glViewportY = glViewportWidth = glViewportHeight = 0;
                invalidateViewportLocked();
                if (renderer != null) renderer.resizePending = true;
            }
            surfaceWidth = bufferWidth;
            surfaceHeight = bufferHeight;
            SurfaceTexture texture = getSurfaceTexture();
            if (texture != null) texture.setDefaultBufferSize(bufferWidth, bufferHeight);
            if (parsecAlive && parsec != null && (renderer == null || !renderer.resizePending)) {
                parsec.clientSetDimensions(bufferWidth, bufferHeight);
            }
        }
        resetTouchState();
    }

    public void renderInit() {
        renderInitialized = true;
        setSurfaceTextureListener(this);
        startRenderer();
    }

    private void startRenderer() {
        if (!renderInitialized || renderPaused || renderer != null || !isAvailable()) return;
        updateVideoLayout(getWidth(), getHeight());
        renderer = new VideoRenderer(getSurfaceTexture());
        renderer.start();
    }

    public void onPause() {
        renderPaused = true;
        resetTouchState();
        if (renderer != null) renderer.stopping = true;
    }

    public void onResume() {
        renderPaused = false;
        startRenderer();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        updateVideoLayout(width, height);
        startRenderer();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        updateVideoLayout(width, height);
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        if (renderer != null && renderer.texture == texture) {
            renderer.releaseTexture = true;
            renderer.stopping = true;
        } else {
            texture.release();
        }
        // 不阻塞 UI 等待 eglSwapBuffers；渲染线程退出后再释放其纹理。
        return false;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (inputDiagnosticEnabled && inputDiagnosticTexturePending) {
            inputDiagnosticTexturePending = false;
            float[] matrix = new float[16];
            texture.getTransformMatrix(matrix);
            synchronized (inputDiagnosticLines) {
                inputDiagnosticContext += "\nsurfaceTextureMatrix=" + java.util.Arrays.toString(matrix);
            }
        }
    }

    private final class VideoRenderer extends Thread {
        final SurfaceTexture texture;
        volatile boolean stopping;
        volatile boolean resizePending = true;
        boolean releaseTexture;
        final Thread audioThread = new Thread(this::pumpAudio, "ParsecAudio");

        private void pumpAudio() {
            while (!stopping && !Thread.currentThread().isInterrupted()) {
                // 音频播放可等待设备缓冲区；输入和视频不持有这把生命周期锁。
                synchronized (audioLock) {
                    Parsec audioClient;
                    synchronized (parsecLock) {
                        audioClient = parsecAlive ? parsec : null;
                    }
                    if (audioClient != null) audioClient.clientPollAudio();
                }
                try {
                    Thread.sleep(2);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }

        VideoRenderer(SurfaceTexture texture) {
            super("ParsecVideo");
            this.texture = texture;
        }

        private void checkEgl(boolean success, String operation) {
            if (!success) {
                throw new IllegalStateException(operation + ": EGL 0x"
                        + Integer.toHexString(EGL14.eglGetError()));
            }
        }

        @Override public void run() {
            EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            EGLContext context = EGL14.EGL_NO_CONTEXT;
            EGLSurface window = EGL14.EGL_NO_SURFACE;
            boolean current = false;
            Parsec glClient = null;
            try {
                checkEgl(display != EGL14.EGL_NO_DISPLAY, "eglGetDisplay");
                int[] version = new int[2];
                checkEgl(EGL14.eglInitialize(display, version, 0, version, 1), "eglInitialize");
                int[] attributes = {
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE};
                EGLConfig[] configs = new EGLConfig[1];
                int[] count = new int[1];
                checkEgl(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)
                        && count[0] > 0, "eglChooseConfig");
                context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                        new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
                checkEgl(context != EGL14.EGL_NO_CONTEXT, "eglCreateContext");
                int[] dimensions = new int[2];
                int[] diagnosticViewport = new int[4];
                audioThread.start();
                while (!stopping) {
                    int cursorNotice = CURSOR_NOTICE_NONE;
                    float noticeX = 0f;
                    float noticeY = 0f;
                    synchronized (parsecLock) {
                        if (stopping) break;
                        if (resizePending) {
                            // 缓冲区尺寸变化后重建 EGL 绘制面，保留当前 GL 上下文和 SDK 纹理。
                            if (current) {
                                checkEgl(EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE,
                                        EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT), "eglMakeCurrent");
                                current = false;
                            }
                            if (window != EGL14.EGL_NO_SURFACE) {
                                checkEgl(EGL14.eglDestroySurface(display, window), "eglDestroySurface");
                                window = EGL14.EGL_NO_SURFACE;
                            }
                            texture.setDefaultBufferSize(surfaceWidth, surfaceHeight);
                            window = EGL14.eglCreateWindowSurface(display, configs[0], texture,
                                    new int[]{EGL14.EGL_NONE}, 0);
                            checkEgl(window != EGL14.EGL_NO_SURFACE, "eglCreateWindowSurface");
                            checkEgl(EGL14.eglMakeCurrent(display, window, window, context), "eglMakeCurrent");
                            current = true;
                            checkEgl(EGL14.eglSwapInterval(display, 1), "eglSwapInterval");
                            checkEgl(EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, dimensions, 0)
                                    && EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, dimensions, 1)
                                    && dimensions[0] > 0 && dimensions[1] > 0, "eglQuerySurface");
                            surfaceWidth = dimensions[0];
                            surfaceHeight = dimensions[1];
                            glViewportX = glViewportY = glViewportWidth = glViewportHeight = 0;
                            invalidateViewportLocked();
                            glClient = null;
                            resizePending = false;
                            GLES20.glClearColor(0f, 0f, 0f, 1f);
                            Log.i("ParsecVideo", "EGL surface " + surfaceWidth + "x" + surfaceHeight
                                    + ", video rotation " + videoQuarterTurns * 90);
                        }
                        if (parsecAlive && parsec != null) {
                            if (glClient != parsec) {
                                glClient = parsec;
                                invalidateViewportLocked();
                                glClient.clientSetDimensions(surfaceWidth, surfaceHeight);
                            }
                            parsec.clientPollEvents();
                            boolean reanchor = sampleFrameSizeLocked();
                            boolean newFrame = parsec.clientGLRenderFrame();
                            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, diagnosticViewport, 0);
                            long hostCursor = parsec.clientPollCursorPosition();
                            cursorNotice = updateViewportAndSyncLocked(diagnosticViewport, hostCursor, reanchor, newFrame);
                            noticeX = cursorX;
                            noticeY = cursorY;
                            if (inputDiagnosticEnabled && inputDiagnosticViewportPending) {
                                inputDiagnosticViewportPending = false;
                                synchronized (inputDiagnosticLines) {
                                    inputDiagnosticContext += "\nGLViewport="
                                            + java.util.Arrays.toString(diagnosticViewport)
                                            + " EGL=" + surfaceWidth + "x" + surfaceHeight
                                            + " frame=" + viewportLayout.frameWidth + "x" + viewportLayout.frameHeight;
                                }
                            }
                            framesRendered++;
                        } else {
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                        }
                    }
                    if (cursorNotice == CURSOR_NOTICE_HIDE) notifyCursorAt(noticeX, noticeY, false);
                    else if (cursorNotice == CURSOR_NOTICE_SHOW) notifyCursorAt(noticeX, noticeY, true);
                    if (!EGL14.eglSwapBuffers(display, window)) {
                        if (stopping) break;
                        checkEgl(false, "eglSwapBuffers");
                    }
                }
            } catch (IllegalStateException error) {
                if (!stopping) {
                    Log.e("ParsecVideo", "视频渲染失败", error);
                    post(() -> Toast.makeText(getContext(), "视频渲染失败，请重新连接", Toast.LENGTH_LONG).show());
                }
            } finally {
                audioThread.interrupt();
                try {
                    audioThread.join();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                if (current) {
                    synchronized (parsecLock) {
                        // shutdown 后 SDK 可能已销毁，不能再使用旧客户端的指针。
                        if (parsecAlive && glClient != null && glClient == parsec) {
                            glClient.clientGLDestroy();
                        }
                    }
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                }
                if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window);
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
                if (display != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(display);
                EGL14.eglReleaseThread();
                post(() -> {
                    if (releaseTexture) texture.release();
                    if (renderer == this) {
                        renderer = null;
                        if (stopping) startRenderer();
                    }
                });
            }
        }
    }

    public void shutdown() {
        renderPaused = true;
        if (renderer != null) renderer.stopping = true;
        synchronized (audioLock) {
            synchronized (parsecLock) {
                parsecAlive = false;
                parsec = null;
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        super.onTouchEvent(ev);
        traceInputEvent(ev);
        if (!parsecAlive || (renderer != null && renderer.resizePending)) return true;

        // External mouse / trackpad input (Bluetooth, USB, DeX, ChromeOS) —
        // route to a dedicated handler so right-click + middle-click +
        // wheel land on the right host buttons.
        if (isMouseSource(ev)) return handleMouseTouchEvent(ev);

        int touchAction = ev.getActionMasked();
        if (touchAction == MotionEvent.ACTION_DOWN) touchGestureActive = true;
        else if (!touchGestureActive) return true;
        if (touchAction == MotionEvent.ACTION_UP || touchAction == MotionEvent.ACTION_CANCEL) {
            touchGestureActive = false;
        }

        // Zoom mode is opt-in via the FAB. When it's OFF, every touch flows
        // straight to the regular trackpad / direct handler — pinches become
        // scroll/touch events on the host, matching how a real precision
        // touchpad behaves.
        if (zoomEnabled) {
            scaleDetector.onTouchEvent(ev);

            int pointers = ev.getPointerCount();
            int action = ev.getActionMasked();

            if (action == MotionEvent.ACTION_POINTER_DOWN && pointers == 2) {
                // While zoom mode is active, the 2-finger drag pans the
                // surface unconditionally (matches RustDesk). At 1× the pan
                // is clamped to (0,0) so it's a no-op; the user has to pinch
                // first.
                panning = true;
                panLastCx = centroidX(ev);
                panLastCy = centroidY(ev);
            }
            if (action == MotionEvent.ACTION_UP) {
                panning = false;
            }

            if (panning && pointers >= 2 && action == MotionEvent.ACTION_MOVE
                    && !pinching) {
                float cx = centroidX(ev);
                float cy = centroidY(ev);
                panX += cx - panLastCx;
                panY += cy - panLastCy;
                panLastCx = cx;
                panLastCy = cy;
                clampPanAndApply();
                return true;
            }
            if (pinching || panning) return true;
        }

        // Under host-requested pointer-lock, absolute positioning is
        // meaningless — always route through the trackpad (delta) path.
        if (relativeMouseMode) return onTrackpadEvent(ev);
        if (trackpadMode) return onTrackpadEvent(ev);
        return onDirectTouchEvent(ev);
    }

    private float panLastCx = 0f, panLastCy = 0f;

    /** 相对位移保持正向桌面轴并累计亚像素余量；触摸应用灵敏度，硬件相对鼠标保留原始增量。 */
    private void sendRelativeMotion(float dx, float dy, float scale) {
        synchronized (parsecLock) {
            clearOverflowStateLocked();
            emitRelativeMotionLocked(dx, dy, scale);
        }
    }

    private boolean emitRelativeMotionLocked(float dx, float dy, float scale) {
        if (!parsecAlive || parsec == null) return false;
        relAccumX += dx * scale;
        relAccumY += dy * scale;
        int rx = Math.round(relAccumX);
        int ry = Math.round(relAccumY);
        relAccumX -= rx;
        relAccumY -= ry;
        if (inputDiagnosticEnabled && inputDiagnosticSample) {
            recordInputDiagnostic("relative input=" + dx + "," + dy + " sdk=" + rx + "," + ry);
        }
        return (rx == 0 && ry == 0) || parsec.clientSendMouseMotion(true, rx, ry) == 0;
    }

    /** Last-seen mouse button bitmask (BUTTON_PRIMARY, BUTTON_SECONDARY, ...).
     *  We diff against the new state on each event so left→right transitions
     *  generate one release + one press, never a stuck button. */
    private int lastMouseButtons = 0;

    /** Monotonic count of rendered frames; the stats overlay diffs this each
     *  second to estimate FPS. */
    private volatile long framesRendered = 0;
    public long framesRenderedSnapshot() { return framesRendered; }

    /** 主机请求相对输入时发送有符号增量并隐藏本地光标；模式与位置在同一渲染帧同步。 */
    private volatile boolean relativeMouseMode = false;
    public void setRelativeMouseMode(boolean on) {
        this.relativeMouseMode = on;
        if (on) notifyCursor(false);
        else if (trackpadMode) notifyCursor(true);
    }
    public boolean isRelativeMouseMode() { return relativeMouseMode; }

    @Override
    public boolean onGenericMotionEvent(MotionEvent ev) {
        traceInputEvent(ev);
        if (!parsecAlive || (renderer != null && renderer.resizePending)) return false;
        if (!isMouseSource(ev)) return super.onGenericMotionEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_HOVER_MOVE
                || action == MotionEvent.ACTION_HOVER_ENTER
                || action == MotionEvent.ACTION_HOVER_EXIT) {
            if (relativeMouseMode) {
                // Pointer-lock: send the hardware mouse delta. RELATIVE-source
                // devices report deltas in X/Y directly; absolute-source mice
                // are diffed against the last position.
                sendHardwareMouseRelative(ev);
            } else {
                sendAbsoluteMotionMapped(ev.getX(), ev.getY());
                lastMouseRawX = ev.getX();
                lastMouseRawY = ev.getY();
                lastMousePositionValid = true;
            }
            return true;
        }
        if (action == MotionEvent.ACTION_SCROLL) {
            float vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
            float hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL);
            // Parsec wheel y is "positive = scroll down", Android VSCROLL is
            // "positive = away from user = scroll up", so we invert.
            int ticksY = Math.round(-vs);
            int ticksX = Math.round(hs);
            if (ticksY != 0 || ticksX != 0) {
                sendWheel(scaledTick(ticksX), scaledTick(ticksY));
            }
            return true;
        }
        return super.onGenericMotionEvent(ev);
    }

    private float lastMouseRawX = 0f, lastMouseRawY = 0f;
    private volatile boolean lastMousePositionValid = false;

    /** Emit a relative motion delta from a hardware-mouse event for pointer-lock. */
    private void sendHardwareMouseRelative(MotionEvent ev) {
        float dx, dy;
        if ((ev.getSource() & InputDevice.SOURCE_MOUSE_RELATIVE)
                == InputDevice.SOURCE_MOUSE_RELATIVE) {
            // Relative-source device: X/Y already carry the delta.
            dx = ev.getX();
            dy = ev.getY();
        } else {
            dx = lastMousePositionValid ? ev.getX() - lastMouseRawX : 0f;
            dy = lastMousePositionValid ? ev.getY() - lastMouseRawY : 0f;
            lastMouseRawX = ev.getX();
            lastMouseRawY = ev.getY();
            lastMousePositionValid = true;
        }
        sendRelativeMotion(dx, dy, 1f);
    }

    /** Handle a SOURCE_MOUSE touch event: position update + edge-triggered
     *  button press/release. */
    private boolean handleMouseTouchEvent(MotionEvent ev) {
        // Position update — relative delta under pointer-lock, else absolute.
        if (relativeMouseMode) {
            sendHardwareMouseRelative(ev);
        } else {
            sendAbsoluteMotionMapped(ev.getX(), ev.getY());
            lastMouseRawX = ev.getX();
            lastMouseRawY = ev.getY();
            lastMousePositionValid = true;
        }

        int now = ev.getButtonState();
        int changed = now ^ lastMouseButtons;
        if (changed != 0) {
            dispatchMouseButton(changed, now, MotionEvent.BUTTON_PRIMARY,
                    1 /* MOUSE_L */);
            dispatchMouseButton(changed, now, MotionEvent.BUTTON_SECONDARY,
                    3 /* MOUSE_R */);
            dispatchMouseButton(changed, now, MotionEvent.BUTTON_TERTIARY,
                    2 /* MOUSE_MIDDLE */);
            lastMouseButtons = now;
        }
        return true;
    }

    private void dispatchMouseButton(int changed, int now, int androidMask,
                                     int parsecButton) {
        if ((changed & androidMask) == 0) return;
        sendButtonExternal(parsecButton, (now & androidMask) != 0);
    }

    private static boolean isMouseSource(MotionEvent ev) {
        int s = ev.getSource();
        return (s & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
            || (s & InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE;
    }

    private boolean onDirectTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        int pointers = ev.getPointerCount();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                final float x = ev.getX();
                final float y = ev.getY();
                cursorX = x; cursorY = y;
                // Defer the actual click + position-send briefly so a quick
                // second finger landing within DIRECT_CLICK_DEFER_MS can
                // cancel it. Prevents a stray click+drag at the start of a
                // 2-finger scroll gesture in direct mode.
                cancelDirectPendingClick();
                directPendingClick = () -> {
                    if (directPendingClick == null) return;
                    directPendingClick = null;
                    sendAbsoluteMotionMapped(x, y);
                    sendButton(true);
                    directLeftHeld = true;
                };
                postDelayed(directPendingClick, DIRECT_CLICK_DEFER_MS);
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                // Second finger joined — enter two-finger scroll mode. If a
                // direct-mode click was still pending we cancel it cleanly so
                // the host never sees the press. If it had already fired,
                // release the held button so we don't drag-select.
                cancelDirectPendingClick();
                if (directLeftHeld) {
                    sendButton(false);
                    directLeftHeld = false;
                }
                beginTwoFingerScroll(ev);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (twoFingerScroll && pointers >= 2) {
                    updateTwoFingerScroll(ev);
                } else if (!twoFingerScroll && directPendingClick == null) {
                    float x = ev.getX();
                    float y = ev.getY();
                    cursorX = x; cursorY = y;
                    sendAbsoluteMotionMapped(x, y);
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                // Stay in scroll mode until the LAST finger lifts — bouncing
                // back to drag mid-gesture causes spurious clicks.
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelDirectPendingClick();
                if (directLeftHeld) sendButton(false);
                directLeftHeld = false;
                twoFingerScroll = false;
                return true;
            case MotionEvent.ACTION_UP: {
                if (twoFingerScroll) {
                    if (action == MotionEvent.ACTION_UP) maybeFireTwoFingerTap(ev);
                    twoFingerScroll = false;
                } else if (directLeftHeld) {
                    float x = ev.getX();
                    float y = ev.getY();
                    if (x != cursorX || y != cursorY) {
                        cursorX = x;
                        cursorY = y;
                        sendAbsoluteMotionMapped(x, y);
                    }
                    sendButton(false);
                    directLeftHeld = false;
                } else if (directPendingClick != null) {
                    // Very fast tap that lifted before the defer window: fire
                    // a synchronous click+release at the touch position so
                    // the user still gets a click.
                    final float x = ev.getX();
                    final float y = ev.getY();
                    cancelDirectPendingClick();
                    sendAbsoluteMotionMapped(x, y);
                    sendButton(true);
                    sendButton(false);
                }
                return true;
            }
        }
        return true;
    }

    private void cancelDirectPendingClick() {
        if (directPendingClick != null) {
            removeCallbacks(directPendingClick);
            directPendingClick = null;
        }
    }

    private void moveTrackpad(MotionEvent ev) {
        float dx = ev.getX() - lastX;
        float dy = ev.getY() - lastY;
        lastX = ev.getX();
        lastY = ev.getY();
        if (dx == 0f && dy == 0f) return;
        if (scrollMode) {
            scrollAccum += dy;
            int ticks = (int) (scrollAccum / SCROLL_PX_PER_TICK);
            if (ticks != 0) {
                scrollAccum -= ticks * SCROLL_PX_PER_TICK;
                sendWheel(0, scaledTick(ticks));
            }
        } else if (relativeMouseMode || remoteCursorMode) {
            sendRelativeMotion(dx, dy, sensitivity);
        } else {
            float nextX;
            float nextY;
            synchronized (parsecLock) {
                fillViewportLayoutLocked(getWidth(), getHeight());
                mappedInput[0] = cursorX + dx * sensitivity;
                mappedInput[1] = cursorY + dy * sensitivity;
                VideoRotation.clampViewPointToVideo(mappedInput, viewportLayout);
                cursorX = nextX = mappedInput[0];
                cursorY = nextY = mappedInput[1];
                sendAbsoluteMotionMappedLocked(nextX, nextY);
            }
            notifyCursorAt(nextX, nextY, true);
        }
    }

    private boolean onTrackpadEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        int pointers = ev.getPointerCount();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                lastX = ev.getX();
                lastY = ev.getY();
                downX = lastX;
                downY = lastY;
                downTime = ev.getEventTime();
                // Snapshot the cursor so we can roll it back if a second
                // finger lands and turns this into a 2-finger scroll.
                synchronized (parsecLock) {
                    gestureStartCursorX = cursorX;
                    gestureStartCursorY = cursorY;
                    resetRelativeAccumulatorLocked();
                }
                if (shouldShowLocalCursor()) notifyCursor(true);

                // Tap-tap-hold drag: if this DOWN follows a quick recent tap-up
                // near the same spot, engage left-button drag for this gesture.
                long sinceLastTap = downTime - lastTapUpMs;
                float distFromLastTap = Math.abs(downX - lastTapUpX) + Math.abs(downY - lastTapUpY);
                if (lastTapUpMs > 0
                        && sinceLastTap <= TAP_TAP_HOLD_WINDOW_MS
                        && distFromLastTap <= TAP_TAP_HOLD_SLOP_PX
                        && !externalButtonHeld) {
                    tapTapHoldDragActive = true;
                    sendButton(true);
                }
                // Consume the trigger either way so a slow third tap doesn't
                // re-engage drag.
                lastTapUpMs = 0L;
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                // Second finger → two-finger scroll. If a tap-tap-hold drag was
                // in progress, release the left button so we don't drag-select.
                if (tapTapHoldDragActive) {
                    sendButton(false);
                    tapTapHoldDragActive = false;
                }
                // Restore the cursor to where the gesture started so the brief
                // one-finger drift before finger 2 landed doesn't leak through
                // to the host as a small mouse move.
                if (shouldShowLocalCursor()) {
                    float restoredX;
                    float restoredY;
                    synchronized (parsecLock) {
                        resetRelativeAccumulatorLocked();
                        cursorX = gestureStartCursorX;
                        cursorY = gestureStartCursorY;
                        restoredX = cursorX;
                        restoredY = cursorY;
                        sendAbsoluteMotionMappedLocked(restoredX, restoredY);
                    }
                    notifyCursorAt(restoredX, restoredY, true);
                } else {
                    resetRelativeAccumulator();
                }
                beginTwoFingerScroll(ev);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (twoFingerScroll) {
                    // Stays engaged for the entire gesture even after one
                    // finger has lifted. Without this, the intermediate MOVE
                    // event between ACTION_POINTER_UP and ACTION_UP would
                    // compute dx = currentX - lastX where lastX was set at
                    // ACTION_DOWN before any scroll happened — leaking the
                    // full finger travel as a final cursor jump.
                    if (pointers >= 2) updateTwoFingerScroll(ev);
                    return true;
                }
                moveTrackpad(ev);
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                // Sync lastX/Y to whichever finger remains so if scroll mode
                // somehow ends mid-gesture, a subsequent MOVE doesn't fire a
                // huge cursor jump from stale ACTION_DOWN coordinates.
                int upIdx = ev.getActionIndex();
                int remainingIdx = upIdx == 0 ? 1 : 0;
                if (remainingIdx < ev.getPointerCount()) {
                    lastX = ev.getX(remainingIdx);
                    lastY = ev.getY(remainingIdx);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (twoFingerScroll) {
                    maybeFireTwoFingerTap(ev);
                    twoFingerScroll = false;
                    return true;
                }
                // 抬手事件也可能携带最后一段位移，必须在松键或点击前发送。
                if (!scrollMode) moveTrackpad(ev);
                if (tapTapHoldDragActive) {
                    sendButton(false);
                    tapTapHoldDragActive = false;
                    return true;
                }
                long dt = ev.getEventTime() - downTime;
                float totalDx = ev.getX() - downX;
                float totalDy = ev.getY() - downY;
                boolean moved = (totalDx * totalDx + totalDy * totalDy) > TAP_SLOP_PX * TAP_SLOP_PX;
                // Tap-to-click is suppressed while an external mouse button is held
                // (the user is mid-click-drag) and while in scroll mode.
                if (!moved && dt <= TAP_MAX_MS && !externalButtonHeld && !scrollMode) {
                    sendButton(true);
                    sendButton(false);
                    // Remember this tap so a quick follow-up tap-and-hold can
                    // promote into a click-drag gesture.
                    lastTapUpMs = ev.getEventTime();
                    lastTapUpX = ev.getX();
                    lastTapUpY = ev.getY();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                if (twoFingerScroll) twoFingerScroll = false;
                if (tapTapHoldDragActive) {
                    sendButton(false);
                    tapTapHoldDragActive = false;
                }
                return true;
        }
        return true;
    }

    private void beginTwoFingerScroll(MotionEvent ev) {
        twoFingerScroll = true;
        twoFingerScrollAccum = 0f;
        twoFingerScrollAccumX = 0f;
        twoFingerScrollFired = false;
        twoFingerLastCentroidY = centroidY(ev);
        twoFingerLastCentroidX = centroidX(ev);
        twoFingerDownTime = ev.getEventTime();
        twoFingerDownCentroidY = twoFingerLastCentroidY;
        twoFingerDownCentroidX = twoFingerLastCentroidX;
    }

    private void updateTwoFingerScroll(MotionEvent ev) {
        float cy = centroidY(ev);
        float cx = centroidX(ev);
        float dy = cy - twoFingerLastCentroidY;
        float dx = cx - twoFingerLastCentroidX;
        twoFingerLastCentroidY = cy;
        twoFingerLastCentroidX = cx;
        twoFingerScrollAccum += dy;
        twoFingerScrollAccumX += dx;
        int ticksY = (int) (twoFingerScrollAccum  / SCROLL_PX_PER_TICK);
        int ticksX = (int) (twoFingerScrollAccumX / SCROLL_PX_PER_TICK);
        if (ticksY != 0 || ticksX != 0) {
            twoFingerScrollAccum  -= ticksY * SCROLL_PX_PER_TICK;
            twoFingerScrollAccumX -= ticksX * SCROLL_PX_PER_TICK;
            // Parsec wheel.x: positive = scroll right; wheel.y: positive = down
            sendWheel(scaledTick(ticksX), scaledTick(ticksY));
            twoFingerScrollFired = true;
        }
    }

    /** Emit a right-click if the just-ended two-finger gesture qualifies as a
     *  tap (short duration, minimal centroid drift, no wheel ticks fired).
     *  Matches Windows precision touchpad / macOS secondary-click. */
    private void maybeFireTwoFingerTap(MotionEvent ev) {
        if (twoFingerScrollFired) return;
        long dt = ev.getEventTime() - twoFingerDownTime;
        if (dt > TWO_FINGER_TAP_MAX_MS) return;
        float totalDx = Math.abs(twoFingerLastCentroidX - twoFingerDownCentroidX);
        float totalDy = Math.abs(twoFingerLastCentroidY - twoFingerDownCentroidY);
        if (totalDx + totalDy > TWO_FINGER_TAP_SLOP_PX) return;
        synchronized (parsecLock) {
            if (parsecAlive && parsec != null) {
                sendButtonLocked(3, true);
                sendButtonLocked(3, false);
            }
        }
    }

    private float centroidY(MotionEvent ev) {
        int n = ev.getPointerCount();
        if (n <= 0) return 0f;
        float sum = 0f;
        for (int i = 0; i < n; i++) sum += ev.getY(i);
        return sum / n;
    }

    private float centroidX(MotionEvent ev) {
        int n = ev.getPointerCount();
        if (n <= 0) return 0f;
        float sum = 0f;
        for (int i = 0; i < n; i++) sum += ev.getX(i);
        return sum / n;
    }

    private float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** PollFrame 会消费视频帧，只在需要分区映射时由渲染线程低频取样，首帧留给 GL。 */
    private boolean sampleFrameSizeLocked() {
        if (!viewportSynced || (videoQuarterTurns & 1) == 0 || glViewportWidth >= glViewportHeight
                || relativeMouseMode || (remoteCursorMode && trackpadMode && !lastMousePositionValid)
                || framesRendered < nextFrameSizeProbe) return false;
        long size = parsec.clientPollFrameSize();
        if (size < 0) {
            nextFrameSizeProbe = framesRendered + FRAME_SIZE_REFRESH_FRAMES;
            if (inputDiagnosticEnabled) recordInputDiagnostic("frameSizeStatus=" + size);
            Log.i("ParsecVideo", "帧尺寸采样失败，SDK 状态码 " + size);
            return false;
        }
        // 无新帧时让 GL 继续消费；已知尺寸后仍需识别宽高比不变的分辨率切换。
        nextFrameSizeProbe = framesRendered + (nextFrameSizeProbe == 0 ? 1 : FRAME_SIZE_RETRY_FRAMES);
        if (size == 0) return false;
        int width = (int) (size >>> 32), height = (int) size;
        float scale = Math.min((float) surfaceWidth / width, (float) surfaceHeight / height);
        if (Math.abs(width * scale - glViewportWidth) > 1f
                || Math.abs(height * scale - glViewportHeight) > 1f) return false;
        nextFrameSizeProbe = framesRendered + FRAME_SIZE_REFRESH_FRAMES;
        if (viewportLayout.frameWidth == width && viewportLayout.frameHeight == height) return false;
        viewportLayout.frameWidth = width;
        viewportLayout.frameHeight = height;
        if (inputDiagnosticEnabled) recordInputDiagnostic("frame=" + width + "x" + height);
        boolean reanchor = inRightOverflowZone;
        clearOverflowStateLocked();
        return reanchor;
    }

    /** 在同一帧同步有效画面、光标模式和退出相对模式时的位置。 */
    private int updateViewportAndSyncLocked(int[] viewport, long hostCursor, boolean reanchor, boolean newFrame) {
        boolean valid = isValidViewport(viewport);
        boolean changed = false;
        if (valid) {
            changed = !viewportSynced || viewport[0] != glViewportX || viewport[1] != glViewportY
                    || viewport[2] != glViewportWidth || viewport[3] != glViewportHeight;
            if (changed) invalidateViewportLocked();
            glViewportX = viewport[0];
            glViewportY = viewport[1];
            glViewportWidth = viewport[2];
            glViewportHeight = viewport[3];
            viewportSynced = true;
            // 首帧前 EGL 就可能有全屏视口，但 SDK 此时还不能用坐标判断按键是否在画面内。
            if (newFrame && mouseSync == MouseSync.WAITING_FOR_VIDEO) mouseSync = MouseSync.NEEDS_POSITION;
        }
        int modeNotice = updateHostCursorModeLocked(hostCursor);
        if (changed) sampleFrameSizeLocked();
        if (mouseSync == MouseSync.NEEDS_POSITION && valid && remoteCursorMode && trackpadMode && !relativeMouseMode) {
            sendAbsoluteMotionMappedLocked(cursorX, cursorY);
        }
        if (modeNotice != CURSOR_NOTICE_NONE) return modeNotice;
        if (changed) return syncCursorForViewportLocked();
        // 尺寸迟到时重发上一次实际输入位置，而非可能仍停在旧位置的触控板箭头。
        if (reanchor) sendAbsoluteMotionMappedLocked(lastOverflowViewX, lastOverflowViewY);
        return CURSOR_NOTICE_NONE;
    }

    private boolean isValidViewport(int[] viewport) {
        return viewport[2] > 0 && viewport[3] > 0
                && viewport[0] >= 0 && viewport[1] >= 0
                && viewport[0] + viewport[2] <= surfaceWidth
                && viewport[1] + viewport[3] <= surfaceHeight;
    }

    private int syncCursorForViewportLocked() {
        int viewWidth = getWidth();
        int viewHeight = getHeight();
        if (!parsecAlive || parsec == null || surfaceWidth <= 0 || surfaceHeight <= 0
                || viewWidth <= 0 || viewHeight <= 0) {
            return CURSOR_NOTICE_NONE;
        }
        if (relativeMouseMode || remoteCursorMode) return CURSOR_NOTICE_HIDE;
        if (trackpadMode) {
            fillViewportLayoutLocked(viewWidth, viewHeight);
            mappedInput[0] = cursorX;
            mappedInput[1] = cursorY;
            VideoRotation.clampViewPointToVideo(mappedInput, viewportLayout);
            cursorX = mappedInput[0];
            cursorY = mappedInput[1];
            sendAbsoluteMotionMappedLocked(cursorX, cursorY);
            return CURSOR_NOTICE_SHOW;
        }
        return CURSOR_NOTICE_NONE;
    }

    private void fillViewportLayoutLocked(int viewWidth, int viewHeight) {
        viewportLayout.viewWidth = viewWidth;
        viewportLayout.viewHeight = viewHeight;
        viewportLayout.bufferWidth = surfaceWidth;
        viewportLayout.bufferHeight = surfaceHeight;
        viewportLayout.glViewportX = glViewportX;
        viewportLayout.glViewportY = glViewportY;
        viewportLayout.glViewportWidth = glViewportWidth;
        viewportLayout.glViewportHeight = glViewportHeight;
        viewportLayout.quarterTurns = videoQuarterTurns;
    }

    /** SDK 只保证退出相对模式时的位置有效，普通桌面事件不回拉本地光标。 */
    private int updateHostCursorModeLocked(long packedPos) {
        boolean nextRelative = parsec.clientGetCursorRelative();
        if (nextRelative == relativeMouseMode) return CURSOR_NOTICE_NONE;
        relativeMouseMode = nextRelative;
        resetRelativeAccumulatorLocked();
        clearOverflowStateLocked();
        lastMousePositionValid = false;
        if (nextRelative) return CURSOR_NOTICE_HIDE;
        int viewWidth = getWidth();
        int viewHeight = getHeight();
        if (packedPos != -1L && viewWidth > 0 && viewHeight > 0
                && surfaceWidth > 0 && surfaceHeight > 0) {
            fillViewportLayoutLocked(viewWidth, viewHeight);
            VideoRotation.mapHostCursorToView(mappedInput, (int) (packedPos >>> 32),
                    (int) packedPos, viewportLayout);
            cursorX = mappedInput[0];
            cursorY = mappedInput[1];
            if (inputDiagnosticEnabled) {
                recordInputDiagnostic("cursorMode absolute local=" + cursorX + "," + cursorY);
            }
        }
        return shouldShowLocalCursor() ? CURSOR_NOTICE_SHOW : CURSOR_NOTICE_HIDE;
    }

    /** View 缩放/平移由 Android 逆变换；视频旋转仅转正纹理，此处按实际可见视口正向映射到 SDK。 */
    private void sendAbsoluteMotionMapped(float clientX, float clientY) {
        synchronized (parsecLock) {
            sendAbsoluteMotionMappedLocked(clientX, clientY);
        }
    }

    private void sendAbsoluteMotionMappedLocked(float clientX, float clientY) {
        int viewWidth = getWidth();
        int viewHeight = getHeight();
        if (!parsecAlive || parsec == null || (renderer != null && renderer.resizePending)
                || surfaceWidth <= 0 || surfaceHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return;
        fillViewportLayoutLocked(viewWidth, viewHeight);
        mappedInput[0] = clientX;
        mappedInput[1] = clientY;
        VideoRotation.mapViewPointToSdk(mappedInput, viewportLayout);
        if (viewportLayout.overflowRight) {
            sendOverflowRightMotionLocked(clientX, clientY);
            return;
        }
        clearOverflowStateLocked();
        resetRelativeAccumulatorLocked();
        int ix = (int) mappedInput[0];
        int iy = (int) mappedInput[1];
        if (inputDiagnosticEnabled && inputDiagnosticSample) {
            recordInputDiagnostic("absolute local=" + clientX + "," + clientY + " sdk=" + ix + "," + iy);
        }
        sendSdkPositionLocked(ix, iy);
    }

    private boolean sendSdkPositionLocked(int x, int y) {
        int status = parsec.clientSendMouseMotion(false, x, y);
        if (mouseSync == MouseSync.NEEDS_POSITION && viewportSynced) {
            if (status == 0) mouseSync = MouseSync.READY;
            if (inputDiagnosticEnabled) {
                recordInputDiagnostic("mouseInit sdk=" + x + "," + y + " sdkStatus=" + status);
            }
        }
        return status == 0;
    }

    /** 首次进入时锚定接缝，后续只对主机目标像素作差；抬手不会丢掉本地光标的小数位移。 */
    private void sendOverflowRightMotionLocked(float clientX, float clientY) {
        if (!inRightOverflowZone) {
            int anchorX = (int) mappedInput[0];
            int anchorY = (int) mappedInput[1];
            if (!sendSdkPositionLocked(anchorX, anchorY)) return;
            VideoRotation.mapAnchorToDesktop(mappedInput, viewportLayout);
            lastOverflowHostX = (int) mappedInput[0];
            lastOverflowHostY = (int) mappedInput[1];
            resetRelativeAccumulatorLocked();
            inRightOverflowZone = true;
            if (inputDiagnosticEnabled && inputDiagnosticSample) {
                recordInputDiagnostic("overflowEnter local=" + clientX + "," + clientY
                        + " anchor=" + anchorX + "," + anchorY
                        + " host=" + lastOverflowHostX + "," + lastOverflowHostY);
            }
        }
        int dx = viewportLayout.targetX - lastOverflowHostX;
        int dy = viewportLayout.targetY - lastOverflowHostY;
        if (!emitRelativeMotionLocked(dx, dy, 1f)) {
            clearOverflowStateLocked();
            return;
        }
        lastOverflowViewX = clientX;
        lastOverflowViewY = clientY;
        lastOverflowHostX = viewportLayout.targetX;
        lastOverflowHostY = viewportLayout.targetY;
    }

    private void sendButton(boolean pressed) {
        synchronized (parsecLock) {
            if (parsecAlive && parsec != null) sendButtonLocked(parsec.MOUSE_L, pressed);
        }
    }

    private void sendButtonLocked(int button, boolean pressed) {
        int status = parsec.clientSendMouseButton(button, pressed);
        if (inputDiagnosticEnabled) {
            recordInputDiagnostic("button=" + button + " pressed=" + pressed + " sdkStatus=" + status
                    + " mouseSync=" + mouseSync);
        }
    }

    private void sendWheel(int x, int y) {
        synchronized (parsecLock) {
            if (parsecAlive && parsec != null) parsec.clientSendMouseWheel(x, y);
        }
    }

    private void notifyCursor(final boolean visible) {
        notifyCursorAt(cursorX, cursorY, visible);
    }

    private void notifyCursorAt(final float x, final float y, final boolean visible) {
        if (trackpadListener == null) return;
        if (inputDiagnosticEnabled && inputDiagnosticSample) {
            recordInputDiagnostic("overlay local=" + x + "," + y + " visible=" + visible);
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatchCursorNotice();
        } else if (cursorNoticePosted.compareAndSet(false, true)) {
            post(cursorNotice);
        }
    }
}
