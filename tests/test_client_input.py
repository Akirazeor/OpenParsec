"""无 Android SDK 的输入回归：编译真实视频 View 和旋转数学，记录鼠标消息。

运行：python tests/test_client_input.py
验证四个旋转方向、纹理矩阵和 Java 事件；不模拟 Android 合成器或原生 SDK 渲染。
"""

import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap


ROOT = Path(__file__).resolve().parents[1]
SURFACE = ROOT / "app/src/main/java/com/example/parsecdemo/ClientGLSurface.java"
ACTIVITY = ROOT / "app/src/main/java/com/example/parsecdemo/ParsecActivity.java"

FIXTURES = {
    "android/content/Context.java": "package android.content; public class Context {}",
    "android/os/Looper.java": """
        package android.os;
        public class Looper {
            private static final Thread UI_THREAD=Thread.currentThread();
            private static final Looper MAIN=new Looper();
            public static Looper getMainLooper() { return MAIN; }
            public static Looper myLooper() { return Thread.currentThread()==UI_THREAD?MAIN:null; }
        }
    """,
    "android/view/InputDevice.java": """
        package android.view;
        public class InputDevice {
            public static final int SOURCE_MOUSE = 0x2002;
            public static final int SOURCE_MOUSE_RELATIVE = 0x20004;
        }
    """,
    "android/view/PointerIcon.java": """
        package android.view;
        import android.content.Context;
        public class PointerIcon {
            public static final int TYPE_NULL=0;
            private final int type;
            private PointerIcon(int type) { this.type=type; }
            public static PointerIcon getSystemIcon(Context context,int type) { return new PointerIcon(type); }
            public int getType() { return type; }
        }
    """,
    "android/view/MotionEvent.java": """
        package android.view;
        public class MotionEvent {
            public static final int ACTION_DOWN=0, ACTION_UP=1, ACTION_MOVE=2,
                ACTION_CANCEL=3, ACTION_POINTER_DOWN=5, ACTION_POINTER_UP=6,
                ACTION_HOVER_MOVE=7, ACTION_SCROLL=8, ACTION_HOVER_ENTER=9,
                ACTION_HOVER_EXIT=10, BUTTON_PRIMARY=1, BUTTON_SECONDARY=2,
                BUTTON_TERTIARY=4, AXIS_VSCROLL=9, AXIS_HSCROLL=10;
            public int action, source, buttons, index;
            public long time=10000;
            public float verticalScroll, horizontalScroll;
            public float[] xs, ys;
            public MotionEvent(int action, float[] xs, float[] ys) {
                this.action=action; this.xs=xs; this.ys=ys;
            }
            public int getActionMasked() { return action; }
            public int getActionIndex() { return index; }
            public int getPointerCount() { return xs.length; }
            public int getSource() { return source; }
            public int getButtonState() { return buttons; }
            public long getEventTime() { return time; }
            public float getX() { return getX(0); }
            public float getY() { return getY(0); }
            public float getRawX() { return getX(); }
            public float getRawY() { return getY(); }
            public float getX(int i) { return xs[i]; }
            public float getY(int i) { return ys[i]; }
            public float getAxisValue(int axis) {
                return axis == AXIS_VSCROLL ? verticalScroll : horizontalScroll;
            }
        }
    """,
    "android/view/ScaleGestureDetector.java": """
        package android.view;
        import android.content.Context;
        public class ScaleGestureDetector {
            public static class SimpleOnScaleGestureListener {
                public boolean onScaleBegin(ScaleGestureDetector d) { return true; }
                public boolean onScale(ScaleGestureDetector d) { return true; }
                public void onScaleEnd(ScaleGestureDetector d) {}
            }
            public ScaleGestureDetector(Context c, SimpleOnScaleGestureListener l) {}
            public boolean onTouchEvent(MotionEvent e) { return false; }
            public float getScaleFactor() { return 1; }
            public float getFocusX() { return 0; }
            public float getFocusY() { return 0; }
        }
    """,
    "android/graphics/Matrix.java": """
        package android.graphics;
        public class Matrix {
            public final float[] values=new float[9];
            public void setValues(float[] v) { System.arraycopy(v,0,values,0,9); }
        }
    """,
    "android/graphics/SurfaceTexture.java": """
        package android.graphics;
        public class SurfaceTexture {
            public int width,height;
            public void setDefaultBufferSize(int w,int h) { width=w; height=h; }
            public void getTransformMatrix(float[] matrix) {
                matrix[0]=matrix[5]=matrix[10]=matrix[15]=1;
            }
            public void release() {}
        }
    """,
    "android/util/Log.java": """
        package android.util;
        public class Log {
            public static int e(String t,String m,Throwable e) { return 0; }
            public static int i(String t,String m) { return 0; }
        }
    """,
    "android/widget/Toast.java": """
        package android.widget;
        import android.content.Context;
        public class Toast {
            public static final int LENGTH_LONG=1;
            public static Toast makeText(Context c,String s,int n) { return new Toast(); }
            public void show() {}
        }
    """,
    "android/opengl/EGL14.java": """
        package android.opengl;
        public class EGL14 {
            public static final int EGL_DEFAULT_DISPLAY=0,EGL_RENDERABLE_TYPE=1,
                EGL_OPENGL_ES2_BIT=4,EGL_SURFACE_TYPE=2,EGL_WINDOW_BIT=4,EGL_RED_SIZE=3,
                EGL_GREEN_SIZE=4,EGL_BLUE_SIZE=5,EGL_ALPHA_SIZE=6,EGL_NONE=12344,
                EGL_CONTEXT_CLIENT_VERSION=7;
            public static final int EGL_WIDTH=12375,EGL_HEIGHT=12374;
            public static final ThreadLocal<EGLSurface> current=new ThreadLocal<>();
            public static final java.util.concurrent.BlockingQueue<EGLSurface> frames=
                new java.util.concurrent.LinkedBlockingQueue<>();
            public static final java.util.concurrent.Semaphore nextFrame=new java.util.concurrent.Semaphore(0);
            public static int widthAdjustment,heightAdjustment;
            public static final EGLDisplay EGL_NO_DISPLAY=new EGLDisplay();
            public static final EGLContext EGL_NO_CONTEXT=new EGLContext();
            public static final EGLSurface EGL_NO_SURFACE=new EGLSurface();
            public static EGLDisplay eglGetDisplay(int d) { return new EGLDisplay(); }
            public static boolean eglInitialize(EGLDisplay d,int[] a,int b,int[] c,int e) { return true; }
            public static boolean eglChooseConfig(EGLDisplay d,int[] a,int b,EGLConfig[] c,
                    int e,int f,int[] n,int g) { c[0]=new EGLConfig(); n[0]=1; return true; }
            public static EGLContext eglCreateContext(EGLDisplay d,EGLConfig c,EGLContext s,
                    int[] a,int o) { return new EGLContext(); }
            public static EGLSurface eglCreateWindowSurface(EGLDisplay d,EGLConfig c,Object t,
                    int[] a,int o) {
                android.graphics.SurfaceTexture texture=(android.graphics.SurfaceTexture)t;
                EGLSurface surface=new EGLSurface();
                surface.width=texture.width+widthAdjustment;
                surface.height=texture.height+heightAdjustment;
                return surface;
            }
            public static boolean eglMakeCurrent(EGLDisplay d,EGLSurface a,EGLSurface b,EGLContext c) {
                current.set(a); return true;
            }
            public static boolean eglSwapInterval(EGLDisplay d,int n) { return true; }
            public static boolean eglQuerySurface(EGLDisplay d,EGLSurface s,int attribute,int[] out,int offset) {
                out[offset]=attribute==EGL_WIDTH?s.width:s.height; return true;
            }
            public static boolean eglSwapBuffers(EGLDisplay d,EGLSurface s) {
                frames.add(s);
                nextFrame.acquireUninterruptibly();
                return true;
            }
            public static boolean eglDestroySurface(EGLDisplay d,EGLSurface s) { s.destroyed=true; return true; }
            public static boolean eglDestroyContext(EGLDisplay d,EGLContext c) { return true; }
            public static boolean eglTerminate(EGLDisplay d) { return true; }
            public static boolean eglReleaseThread() { return true; }
            public static int eglGetError() { return 0; }
        }
    """,
    "android/opengl/EGLSurface.java": """
        package android.opengl;
        public class EGLSurface { public int width,height; public boolean destroyed; }
    """,
    "android/opengl/GLES20.java": """
        package android.opengl;
        public class GLES20 {
            public static final int GL_COLOR_BUFFER_BIT=16384;
            public static final int GL_VIEWPORT=2978;
            public static int[] viewportOverride;
            public static void glGetIntegerv(int name,int[] values,int offset) {
                if (viewportOverride!=null) {
                    System.arraycopy(viewportOverride,0,values,offset,4);
                    return;
                }
                EGLSurface surface=EGL14.current.get();
                values[offset]=0; values[offset+1]=0;
                values[offset+2]=surface.width; values[offset+3]=surface.height;
            }
            public static void glClearColor(float r,float g,float b,float a) {}
            public static void glClear(int bits) {}
        }
    """,
    "android/view/TextureView.java": """
        package android.view;
        import android.content.Context;
        import android.graphics.Matrix;
        import android.graphics.SurfaceTexture;
        import java.util.ArrayList;
        import java.util.List;
        public class TextureView {
            public interface SurfaceTextureListener {
                void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h);
                void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h);
                boolean onSurfaceTextureDestroyed(SurfaceTexture t);
                void onSurfaceTextureUpdated(SurfaceTexture t);
            }
            private int width,height;
            private final Context context;
            private final SurfaceTexture texture=new SurfaceTexture();
            private SurfaceTextureListener listener;
            private Matrix matrix;
            private final List<Runnable> delayed = new ArrayList<>();
            public boolean available;
            public boolean queuePosts;
            private final java.util.concurrent.ConcurrentLinkedQueue<Runnable> posted =
                new java.util.concurrent.ConcurrentLinkedQueue<>();
            public int pendingPostsForTest() { return posted.size(); }
            public void flushPostsForTest() {
                Runnable next;
                while ((next=posted.poll())!=null) next.run();
            }
            public TextureView(Context c) { context=c; }
            public Context getContext() { return context; }
            public int getWidth() { return width; }
            public int getHeight() { return height; }
            public void layoutForTest(int w,int h) { width=w; height=h; }
            public void resizeForTest(int w,int h) { listener.onSurfaceTextureSizeChanged(texture,w,h); }
            public float[] textureMatrixForTest() { return matrix.values.clone(); }
            public void flushDelayedForTest() {
                List<Runnable> copy = new ArrayList<>(delayed);
                delayed.clear();
                for (Runnable r : copy) r.run();
            }
            public boolean post(Runnable r) {
                if (queuePosts) posted.add(r); else r.run();
                return true;
            }
            public boolean postDelayed(Runnable r,long ms) { delayed.add(r); return true; }
            public boolean removeCallbacks(Runnable r) { return delayed.remove(r); }
            public boolean onTouchEvent(MotionEvent e) { return false; }
            public boolean onGenericMotionEvent(MotionEvent e) { return false; }
            public void setSurfaceTextureListener(SurfaceTextureListener l) { listener=l; }
            public SurfaceTexture getSurfaceTexture() { return texture; }
            public boolean isAvailable() { return available; }
            public void setTransform(Matrix m) { matrix=m; }
            public void setPivotX(float v) {}
            public void setPivotY(float v) {}
            public void setScaleX(float v) {}
            public void setScaleY(float v) {}
            public void setTranslationX(float v) {}
            public void setTranslationY(float v) {}
            private android.view.PointerIcon pointerIcon;
            public void setPointerIcon(android.view.PointerIcon icon) { pointerIcon=icon; }
            public android.view.PointerIcon getPointerIcon() { return pointerIcon; }
        }
    """,
    "parsec/bindings/Parsec.java": """
        package parsec.bindings;
        import java.util.ArrayList;
        import java.util.List;
        public class Parsec {
            public final int MOUSE_L=1;
            public final List<String> events=new ArrayList<>();
            public final List<String> wireEvents=new ArrayList<>();
            public int width, height;
            public int frameWidth, frameHeight;
            public int hostX, hostY;
            public boolean sizeUnavailable;
            public long clientPollFrameSize() {
                if (awaitingFirstFrame || sizeUnavailable) return 0L;
                return ((long)frameWidth << 32) | frameHeight;
            }
            public float vpX, vpY, vpW, vpH;
            public boolean inBounds=false;
            public boolean awaitingFirstFrame=false;
            public long pendingCursorPos=-1L;
            public volatile boolean cursorRelative;
            public boolean clientGetCursorRelative() { return cursorRelative; }
            public void setHostFrame(int fw,int fh) {
                awaitingFirstFrame=false;
                frameWidth=fw; frameHeight=fh; updateViewport();
            }
            public void emitHostCursor(int sdkX,int sdkY) {
                pendingCursorPos=(((long)(sdkX & 0xFFFFFFFFL))<<32) | (sdkY & 0xFFFFFFFFL);
            }
            public long clientPollCursorPosition() {
                long out=pendingCursorPos; pendingCursorPos=-1L; return out;
            }
            private void updateViewport() {
                if (frameWidth<=0 || frameHeight<=0 || width<=0 || height<=0) {
                    vpX=0; vpY=0; vpW=width; vpH=height; return;
                }
                float scale=Math.min((float)width/frameWidth,(float)height/frameHeight);
                vpW=frameWidth*scale; vpH=frameHeight*scale;
                vpX=(width-vpW)*0.5f; vpY=(height-vpH)*0.5f;
            }
            public void clientSetDimensions(int w,int h) { width=w; height=h; updateViewport(); }
            public final java.util.concurrent.CountDownLatch audioEntered=new java.util.concurrent.CountDownLatch(1);
            public final java.util.concurrent.Semaphore audioRelease=new java.util.concurrent.Semaphore(0);
            public volatile boolean blockAudio;
            public void clientPollAudio() {
                if (blockAudio) {
                    audioEntered.countDown();
                    audioRelease.acquireUninterruptibly();
                }
            }
            public void clientPollEvents() {}
            public boolean clientGLRenderFrame() {
                android.opengl.EGLSurface surface=android.opengl.EGL14.current.get();
                if (surface.width!=width || surface.height!=height)
                    throw new IllegalStateException("SDK viewport and EGL surface differ");
                if (awaitingFirstFrame) {
                    android.opengl.GLES20.viewportOverride=new int[]{0,0,0,0};
                } else if (frameWidth>0 && frameHeight>0) {
                    android.opengl.GLES20.viewportOverride=new int[]{
                        (int)Math.rint(vpX),(int)Math.rint(vpY),
                        (int)Math.rint(vpW),(int)Math.rint(vpH)};
                } else {
                    android.opengl.GLES20.viewportOverride=null;
                }
                return !awaitingFirstFrame && frameWidth>0 && frameHeight>0;
            }
            public void clientGLDestroy() {}
            public int clientSendMouseMotion(boolean relative,int x,int y) {
                events.add((relative ? "relative:" : "absolute:")+x+","+y);
                if (relative) {
                    wireEvents.add("relative:"+x+","+y);
                    // 记录未裁剪的落点，既能检测少走，也能检测越过桌面边缘。
                    hostX+=x; hostY+=y;
                } else if (frameWidth>0 && frameHeight>0) {
                    inBounds = x>=vpX && y>=vpY && x<vpX+vpW && y<vpY+vpH;
                    int wx=(int)Math.rint((x-Math.abs(vpX))*(frameWidth/vpW));
                    if (wx==frameWidth-1) wx=frameWidth;
                    wx=Math.max(0,Math.min(frameWidth,wx));
                    int wy=(int)Math.rint((y-Math.abs(vpY))*(frameHeight/vpH));
                    if (wy==frameHeight-1) wy=frameHeight;
                    wy=Math.max(0,Math.min(frameHeight,wy));
                    if (inBounds) { hostX=wx; hostY=wy; }
                    wireEvents.add("wire:"+wx+","+wy+",in="+inBounds);
                }
                return 0;
            }
            public int clientSendMouseButton(int b,boolean down) {
                events.add("button:"+b+","+down);
                if (inBounds) wireEvents.add("button:"+b+","+down);
                return 0;
            }
            public int clientSendMouseWheel(int x,int y) {
                events.add("wheel:"+x+","+y);
                wireEvents.add("wheel:"+x+","+y);
                return 0;
            }
        }
    """,
    "InputRegression.java": """
        import android.content.Context;
        import android.view.InputDevice;
        import android.view.MotionEvent;
        import com.example.parsecdemo.ClientGLSurface;
        import parsec.bindings.Parsec;
        import java.util.List;
        import android.opengl.EGL14;
        import android.opengl.EGLSurface;
        import java.util.concurrent.TimeUnit;

        public class InputRegression {
            static int passed, failed;
            static MotionEvent event(int action, float x, float y) {
                return new MotionEvent(action,new float[]{x},new float[]{y});
            }
            static MotionEvent mouse(int action,float x,float y,int buttons) {
                MotionEvent e=event(action,x,y);
                e.source=InputDevice.SOURCE_MOUSE; e.buttons=buttons; return e;
            }
            static MotionEvent fingers(int action,float x,float y) {
                return new MotionEvent(action,new float[]{x,x+40},new float[]{y,y});
            }
            static void touchAt(Session t,MotionEvent event,long time) {
                event.source=4098; event.time=time; t.s.onTouchEvent(event);
            }
            static class Session {
                final Parsec p=new Parsec();
                final ClientGLSurface s=new ClientGLSurface(new Context());
                Session(int vw,int vh,int sw,int sh) {
                    s.layoutForTest(vw,vh); s.setParsec(p); s.renderInit();
                    s.resizeForTest(sw,sh); s.setTrackpadMode(false); p.events.clear();
                }
                Session() { this(1080,2400,1080,2400); }
            }
            static void equal(Object expected,Object actual) {
                if (!expected.equals(actual)) throw new AssertionError("expected "+expected+", got "+actual);
            }
            static void near(float expected,float actual) {
                if (Math.abs(expected-actual)>0.001f) throw new AssertionError("expected "+expected+", got "+actual);
            }
            static void sleepMs(long ms) {
                try { Thread.sleep(ms); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            }
            static void check(String name,Runnable test) {
                try { test.run(); passed++; System.out.println("PASS "+name); }
                catch (AssertionError e) { failed++; System.out.println("FAIL "+name+": "+e.getMessage()); }
            }
            static void hover(Session t,float x,float y) {
                t.s.onGenericMotionEvent(mouse(MotionEvent.ACTION_HOVER_MOVE,x,y,0));
            }
            static EGLSurface frame(Parsec p) {
                try {
                    EGLSurface surface=EGL14.frames.poll(2,TimeUnit.SECONDS);
                    if (surface==null) throw new AssertionError("renderer did not produce a frame");
                    equal(surface.width,p.width); equal(surface.height,p.height);
                    return surface;
                } catch (InterruptedException e) { throw new AssertionError(e); }
            }
            static EGLSurface frame(Session t) { return frame(t.p); }
            static Thread startRenderer(Session t) {
                EGL14.frames.clear(); EGL14.nextFrame.drainPermits();
                t.s.available=true; t.s.renderInit();
                try {
                    var field=ClientGLSurface.class.getDeclaredField("renderer"); field.setAccessible(true);
                    return (Thread)field.get(t.s);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
            static void stopRenderer(Session t,Thread thread) {
                t.s.shutdown(); EGL14.nextFrame.release();
                try { thread.join(2000); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                if (thread.isAlive()) throw new AssertionError("renderer did not stop");
                EGL14.frames.clear(); EGL14.nextFrame.drainPermits();
                EGL14.widthAdjustment=EGL14.heightAdjustment=0;
                android.opengl.GLES20.viewportOverride=null;
            }
            public static void main(String[] args) {
                check("cancel pending direct click",()->{
                    Session t=new Session();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_CANCEL,100,900));
                    t.s.flushDelayedForTest(); equal(List.of(),t.p.events);
                });
                check("reset cancels delayed click and ignores old gesture",()->{
                    Session t=new Session();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.resetTouchState(); t.p.events.clear(); t.s.flushDelayedForTest();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,200,1000));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,200,1000));
                    equal(List.of(),t.p.events);
                });
                check("normal direct tap sends position and click",()->{
                    Session t=new Session();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,900));
                    equal(List.of("absolute:100,900","button:1,true","button:1,false"),t.p.events);
                });
                check("cancel active direct drag releases without another press",()->{
                    Session t=new Session();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.flushDelayedForTest(); t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_CANCEL,110,910));
                    equal(List.of("button:1,false"),t.p.events);
                });
                check("trackpad sends the lift endpoint before releasing drag",()->{
                    Session t=new Session(1024,512,1024,512);
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,140,120));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,155,125));
                    equal(List.of("absolute:552,276","absolute:567,281","button:1,false"),t.p.events);
                });
                check("direct drag sends the lift endpoint before button release",()->{
                    Session t=new Session();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.flushDelayedForTest(); t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,140,920));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,155,925));
                    equal(List.of("absolute:140,920","absolute:155,925","button:1,false"),t.p.events);
                });
                check("audio backpressure cannot stall mouse input or video",()->{
                    Session t=new Session(1600,900,1600,900);
                    t.p.blockAudio=true;
                    Thread renderer=startRenderer(t);
                    Thread input=null;
                    try {
                        if (!t.p.audioEntered.await(1,TimeUnit.SECONDS))
                            throw new AssertionError("audio pump did not start");
                        var sent=new java.util.concurrent.CountDownLatch(1);
                        input=new Thread(()->{ hover(t,700,400); sent.countDown(); });
                        input.start();
                        if (!sent.await(200,TimeUnit.MILLISECONDS))
                            throw new AssertionError("mouse send waits for blocked audio playback");
                        frame(t);
                        EGL14.nextFrame.release();
                        if (EGL14.frames.poll(200,TimeUnit.MILLISECONDS)==null)
                            throw new AssertionError("video waits for blocked audio playback");
                    } catch (InterruptedException e) { throw new AssertionError(e); }
                    finally {
                        t.p.blockAudio=false; t.p.audioRelease.release();
                        if (input!=null) {
                            try { input.join(1000); }
                            catch (InterruptedException e) { throw new AssertionError(e); }
                        }
                        stopRenderer(t,renderer);
                    }
                });
                check("detaching waits for active audio before SDK disposal",()->{
                    Session t=new Session(1600,900,1600,900);
                    t.p.blockAudio=true;
                    Thread renderer=startRenderer(t);
                    Thread detach=null;
                    try {
                        if (!t.p.audioEntered.await(1,TimeUnit.SECONDS))
                            throw new AssertionError("audio pump did not start");
                        var started=new java.util.concurrent.CountDownLatch(1);
                        var detached=new java.util.concurrent.CountDownLatch(1);
                        detach=new Thread(()->{
                            started.countDown(); t.s.setParsec(null); detached.countDown();
                        });
                        detach.start();
                        if (!started.await(1,TimeUnit.SECONDS))
                            throw new AssertionError("detachment did not start");
                        if (detached.await(50,TimeUnit.MILLISECONDS))
                            throw new AssertionError("SDK detached while audio still uses it");
                        t.p.blockAudio=false; t.p.audioRelease.release();
                        if (!detached.await(1,TimeUnit.SECONDS))
                            throw new AssertionError("detachment did not finish");
                    } catch (InterruptedException e) { throw new AssertionError(e); }
                    finally {
                        t.p.blockAudio=false; t.p.audioRelease.release();
                        if (detach!=null) {
                            try { detach.join(1000); }
                            catch (InterruptedException e) { throw new AssertionError(e); }
                        }
                        stopRenderer(t,renderer);
                    }
                });
                check("queued cursor notice keeps the latest position and visibility",()->{
                    Session t=new Session(1024,512,1024,512);
                    List<String> cursorEvents=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,visible)->cursorEvents.add(x+","+y+","+visible));
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1); t.s.queuePosts=true;
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t);
                        equal(1,t.s.pendingPostsForTest());
                        cursorEvents.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,140,120));
                        equal("552.0,276.0,true",cursorEvents.get(cursorEvents.size()-1));
                        equal(1,t.s.pendingPostsForTest());
                        t.s.setRelativeMouseMode(true);
                        t.s.flushPostsForTest();
                        equal("552.0,276.0,false",cursorEvents.get(cursorEvents.size()-1));
                    } finally {
                        t.s.queuePosts=false;
                        stopRenderer(t,renderer);
                    }
                });
                check("host cursor touchpad sends relative lift endpoint before releasing drag",()->{
                    Session t=new Session(1024,512,1024,512);
                    List<Boolean> visible=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,on)->visible.add(on));
                    t.s.setRemoteCursorMode(true);
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    equal(android.view.PointerIcon.TYPE_NULL,t.s.getPointerIcon().getType());
                    t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,100));
                    equal(List.of("button:1,true","button:1,false"),t.p.events);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,140,120));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,155,125));
                    equal(List.of("relative:40,20","relative:15,5","button:1,false"),t.p.events);
                    if (visible.contains(true)) throw new AssertionError("local cursor visible: "+visible);
                });
                check("remote touchpad delivers clicks at the moved position on a rotated stream",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.s.setRemoteCursorMode(true); t.s.setVideoQuarterTurns(1);
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    Thread renderer=startRenderer(t);
                    try {
                        // 首帧前 EGL 已有全屏视口，但 SDK 还没有视频坐标系。
                        frame(t);
                        for (String e:t.p.events) {
                            if (e.startsWith("absolute:")) throw new AssertionError("before video: "+e);
                        }
                        t.p.setHostFrame(1080,1920);
                        EGL14.nextFrame.release(); frame(t);
                        t.p.wireEvents.clear(); t.s.startInputDiagnostics("PLZ110");
                        touchAt(t,event(MotionEvent.ACTION_DOWN,1650.2334f,628.2051f),450873904);
                        touchAt(t,event(MotionEvent.ACTION_MOVE,1598.9219f,664.0752f),450874127);
                        touchAt(t,event(MotionEvent.ACTION_UP,1594.0752f,657.84766f),450874451);
                        touchAt(t,event(MotionEvent.ACTION_DOWN,1220.667f,715.02246f),450876137);
                        touchAt(t,fingers(MotionEvent.ACTION_POINTER_DOWN,1220.667f,715.02246f),450876150);
                        touchAt(t,fingers(MotionEvent.ACTION_MOVE,1220.667f,715.02246f),450876265);
                        touchAt(t,fingers(MotionEvent.ACTION_POINTER_UP,1220.6113f,715.0781f),450876299);
                        touchAt(t,event(MotionEvent.ACTION_UP,1220.6113f,715.0781f),450876315);
                        touchAt(t,event(MotionEvent.ACTION_DOWN,1246.3047f,716.5215f),450876498);
                        touchAt(t,fingers(MotionEvent.ACTION_POINTER_DOWN,1246.3047f,716.5215f),450876506);
                        touchAt(t,fingers(MotionEvent.ACTION_POINTER_UP,1246.3047f,716.5215f),450876589);
                        touchAt(t,event(MotionEvent.ACTION_UP,1246.3047f,716.5215f),450876597);
                        touchAt(t,event(MotionEvent.ACTION_DOWN,1050,500),450877100);
                        touchAt(t,event(MotionEvent.ACTION_UP,1050,500),450877210);
                        equal(List.of("relative:-51,36","relative:-5,-6",
                                "button:3,true","button:3,false","button:3,true","button:3,false",
                                "button:1,true","button:1,false"),t.p.wireEvents);
                        equal(904,t.p.hostX); equal(570,t.p.hostY);
                        t.p.wireEvents.clear();
                        touchAt(t,event(MotionEvent.ACTION_DOWN,1050,500),450877300);
                        touchAt(t,event(MotionEvent.ACTION_MOVE,1080,510),450877500);
                        touchAt(t,event(MotionEvent.ACTION_UP,1085,510),450877600);
                        t.s.sendButtonExternal(2,true); t.s.sendButtonExternal(2,false);
                        equal(List.of("button:1,true","relative:30,10","relative:5,0","button:1,false",
                                "button:2,true","button:2,false"),t.p.wireEvents);
                        String trace=t.s.stopInputDiagnostics();
                        for (int button:new int[]{1,2,3}) for (boolean down:new boolean[]{true,false}) {
                            String edge="button="+button+" pressed="+down+" sdkStatus=0";
                            if (!trace.contains(edge)) throw new AssertionError("missing "+edge);
                        }
                    } finally { stopRenderer(t,renderer); }
                });
                check("remote touchpad waits for pointer unlock and uses the reported exit position",()->{
                    Session t=new Session(1600,900,1600,900);
                    t.s.setRemoteCursorMode(true); t.s.setTrackpadMode(true);
                    t.p.setHostFrame(1600,900); t.p.cursorRelative=true;
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t); equal(List.of(),t.p.wireEvents);
                        t.p.cursorRelative=false; t.p.emitHostCursor(600,300);
                        EGL14.nextFrame.release(); frame(t);
                        t.s.sendButtonExternal(1,true); t.s.sendButtonExternal(1,false);
                        equal(List.of("wire:600,300,in=true","button:1,true","button:1,false"),t.p.wireEvents);
                    } finally { stopRenderer(t,renderer); }
                });
                check("host cursor initializes once per connection without warps on resize or mode changes",()->{
                    for (int q=0;q<4;q++) {
                        for (boolean portrait:List.of(false,true)) {
                            Session t=new Session(portrait?1080:2344,portrait?2344:1080,
                                    portrait?1080:2344,portrait?2344:1080);
                            t.p.setHostFrame(q%2==0?1920:1080,q%2==0?1080:1920);
                            List<Boolean> visible=new java.util.ArrayList<>();
                            t.s.setTrackpadListener((x,y,on)->visible.add(on));
                            t.s.setRemoteCursorMode(true); t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                            t.s.setVideoQuarterTurns(q); t.p.wireEvents.clear();
                            Thread renderer=startRenderer(t);
                            try {
                                frame(t);
                                equal(true,t.p.inBounds); equal(1,t.p.wireEvents.size());
                                t.p.wireEvents.clear();
                                t.s.resetZoom(); t.s.setTrackpadMode(true);
                                t.s.resetTouchState();
                                t.s.layoutForTest(portrait?2344:1080,portrait?1080:2344);
                                t.s.resizeForTest(t.s.getWidth(),t.s.getHeight());
                                EGL14.nextFrame.release(); frame(t);
                                t.p.cursorRelative=true;
                                EGL14.nextFrame.release(); frame(t);
                                t.p.cursorRelative=false; t.p.emitHostCursor(700,300);
                                EGL14.nextFrame.release(); frame(t);
                                for (String e:t.p.wireEvents) {
                                    if (e.startsWith("wire:") || e.startsWith("relative:"))
                                        throw new AssertionError("unexpected pointer warp: "+e);
                                }
                                t.p.wireEvents.clear();
                                t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,10100,10100));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,10099,10099));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_UP,10099,10099));
                                equal(List.of("relative:10000,10000","relative:-1,-1"),t.p.wireEvents);
                                t.s.setParsec(null);
                                Parsec next=new Parsec();
                                t.s.setParsec(next); t.s.setTrackpadMode(true);
                                EGL14.nextFrame.release(); frame(next);
                                // 新连接首帧前的硬件鼠标事件不能代替画面内的定位。
                                hover(t,100,100);
                                next.setHostFrame(t.p.frameWidth,t.p.frameHeight);
                                EGL14.nextFrame.release(); frame(next);
                                equal(true,next.inBounds); equal(1,next.wireEvents.size());
                                next.wireEvents.clear();
                                t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,80,105));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_UP,80,105));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,100));
                                equal(List.of("relative:-20,5","button:1,true","button:1,false"),next.wireEvents);
                                if (visible.contains(true))
                                    throw new AssertionError("local cursor revived: "+visible);
                            } finally { stopRenderer(t,renderer); }
                        }
                    }
                });
                check("host cursor two finger scroll never restores an estimated absolute position",()->{
                    Session t=new Session(1024,512,1024,512);
                    t.s.setRemoteCursorMode(true); t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,104,100));
                    t.s.onTouchEvent(fingers(MotionEvent.ACTION_POINTER_DOWN,104,100));
                    t.s.onTouchEvent(fingers(MotionEvent.ACTION_MOVE,104,116));
                    t.s.onTouchEvent(fingers(MotionEvent.ACTION_POINTER_UP,104,116));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,104,116));
                    equal(List.of("relative:4,0","wheel:0,4"),t.p.events);
                });
                check("switching cursor display cancels held drag and restores local pointer",()->{
                    Session t=new Session(1024,512,1024,512);
                    List<Boolean> visible=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,on)->visible.add(on));
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.p.events.clear(); visible.clear();
                    t.s.setRemoteCursorMode(true);
                    equal(List.of("button:1,false","button:2,false","button:3,false"),t.p.events);
                    t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,100));
                    t.s.setRemoteCursorMode(true);
                    equal(List.of(),t.p.events);
                    if (visible.contains(true)) throw new AssertionError("local cursor visible: "+visible);
                    t.s.setRemoteCursorMode(false);
                    equal(List.of("button:1,false","button:2,false","button:3,false","absolute:512,256"),t.p.events);
                    equal(null==t.s.getPointerIcon(),true);
                    equal(true,visible.get(visible.size()-1));
                });
                check("host cursor display preserves direct touch targeting without local arrow",()->{
                    Session t=new Session();
                    List<Boolean> visible=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,on)->visible.add(on));
                    t.s.setRemoteCursorMode(true); t.p.events.clear();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,900));
                    equal(List.of("absolute:100,900","button:1,true","button:1,false"),t.p.events);
                    if (visible.contains(true)) throw new AssertionError("local cursor visible: "+visible);
                });
                check("local view maps to actual EGL surface pixels",()->{
                    Session t=new Session(1200,800,600,400);
                    hover(t,600,400); equal(List.of("absolute:300,200"),t.p.events);
                });
                check("portrait and landscape view coordinates preserve local axes",()->{
                    for (int[] size : new int[][]{{1080,2400},{2400,1080}}) {
                        int w=size[0], h=size[1];
                        Session t=new Session(w,h,w,h);
                        hover(t,0,0); hover(t,w-1,0); hover(t,0,h-1);
                        hover(t,w-1,h-1); hover(t,w/2f,h/2f);
                        equal(List.of("absolute:0,0","absolute:"+(w-1)+",0",
                            "absolute:0,"+(h-1),"absolute:"+(w-1)+","+(h-1),
                            "absolute:"+(w/2)+","+(h/2)),t.p.events);
                    }
                });
                check("SDK receives letterbox coordinates without double mapping",()->{
                    Session t=new Session();
                    hover(t,0,896); hover(t,1080,1504); hover(t,540,1200);
                    equal(List.of("absolute:0,896","absolute:1079,1504","absolute:540,1200"),t.p.events);
                });
                check("out of bounds mouse positions clamp to surface",()->{
                    Session t=new Session(1200,800,600,400);
                    hover(t,-20,-30); hover(t,1300,900);
                    equal(List.of("absolute:0,0","absolute:599,399"),t.p.events);
                });
                check("trackpad cursor uses local view bounds",()->{
                    Session t=new Session(1200,800,600,400);
                    final float[] cursor={0,0};
                    t.s.setTrackpadListener((x,y,visible)->{ cursor[0]=x; cursor[1]=y; });
                    t.s.setSensitivity(1); t.s.setTrackpadMode(true);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,10,10));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,2010,2010));
                    equal(1199f,cursor[0]); equal(799f,cursor[1]);
                });
                check("surface resize recenters cursor in current view",()->{
                    Session t=new Session(1080,2400,1080,2400);
                    final float[] cursor={0,0};
                    t.s.setTrackpadListener((x,y,visible)->{ cursor[0]=x; cursor[1]=y; });
                    t.s.setTrackpadMode(true); t.s.layoutForTest(2400,1080);
                    t.s.resizeForTest(2400,1080);
                    equal(1200f,cursor[0]); equal(540f,cursor[1]);
                });
                check("reconnect restores surface dimensions including IME shrink",()->{
                    Session t=new Session(1080,1400,1080,1400);
                    Parsec next=new Parsec(); t.s.setParsec(null); t.s.setParsec(next);
                    equal(1080,next.width); equal(1400,next.height);
                });
                check("hardware button can press again after reset",()->{
                    Session t=new Session();
                    t.s.onTouchEvent(mouse(MotionEvent.ACTION_DOWN,100,900,1));
                    t.s.resetTouchState(); t.p.events.clear();
                    t.s.onTouchEvent(mouse(MotionEvent.ACTION_DOWN,100,900,1));
                    equal(List.of("absolute:100,900","button:1,true"),t.p.events);
                });
                check("pointer lock seeds hardware position after resize",()->{
                    Session t=new Session(); t.s.setRelativeMouseMode(true);
                    hover(t,800,1000); hover(t,810,980);
                    equal(List.of("relative:10,-20"),t.p.events);
                    t.s.resetTouchState(); t.p.events.clear();
                    hover(t,300,400); hover(t,290,420);
                    equal(List.of("relative:-10,20"),t.p.events);
                });
                check("relative source preserves signed deltas",()->{
                    Session t=new Session(); t.s.setRelativeMouseMode(true);
                    MotionEvent e=mouse(MotionEvent.ACTION_HOVER_MOVE,5,-3,0);
                    e.source=InputDevice.SOURCE_MOUSE_RELATIVE;
                    t.s.onGenericMotionEvent(e); equal(List.of("relative:5,-3"),t.p.events);
                });
                check("relative trackpad preserves local axes",()->{
                    Session t=new Session(); t.s.setRelativeMouseMode(true); t.s.setSensitivity(1);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,110,80));
                    equal(List.of("relative:10,-20"),t.p.events);
                });
                check("hardware wheel signs match SDK",()->{
                    Session t=new Session();
                    MotionEvent e=mouse(MotionEvent.ACTION_SCROLL,100,900,0);
                    e.verticalScroll=2; e.horizontalScroll=-3;
                    t.s.onGenericMotionEvent(e); equal(List.of("wheel:-6,-4"),t.p.events);
                });
                check("two finger scroll keeps both axes",()->{
                    Session t=new Session(); t.s.setTrackpadMode(true);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,900));
                    t.s.onTouchEvent(fingers(MotionEvent.ACTION_POINTER_DOWN,100,900));
                    t.p.events.clear();
                    t.s.onTouchEvent(fingers(MotionEvent.ACTION_MOVE,116,876));
                    equal(List.of("wheel:4,-6"),t.p.events);
                });
                check("middle button wheel keeps signed ticks",()->{
                    Session t=new Session(); t.s.sendScrollDelta(-2,3);
                    equal(List.of("wheel:-4,6"),t.p.events);
                });
                List<List<String>> corners=List.of(
                    List.of("absolute:0,0","absolute:1599,0","absolute:0,899","absolute:1599,899","absolute:800,450"),
                    List.of("absolute:0,0","absolute:899,0","absolute:0,1599","absolute:899,1599","absolute:450,800"),
                    List.of("absolute:0,0","absolute:1599,0","absolute:0,899","absolute:1599,899","absolute:800,450"),
                    List.of("absolute:0,0","absolute:899,0","absolute:0,1599","absolute:899,1599","absolute:450,800"));
                int[][] drawnCorners={{0,0,1600,0,0,900,1600,900},{1600,0,1600,900,0,0,0,900},
                    {1600,900,0,900,1600,0,0,0},{0,900,0,0,1600,900,1600,0}};
                String[] clicks={"absolute:400,225","absolute:225,400","absolute:400,225","absolute:225,400"};
                String[] moves={"absolute:920,370","absolute:517,657","absolute:920,370","absolute:517,657"};
                for (int turn=0;turn<4;turn++) {
                    final int q=turn;
                    check("rotation "+q*90+" absolute corners and bounds",()->{
                        Session t=new Session(1600,900,1600,900); t.s.setVideoQuarterTurns(q); t.p.events.clear();
                        equal(q%2==0?1600:900,t.p.width); equal(q%2==0?900:1600,t.p.height);
                        hover(t,0,0); hover(t,1600,0); hover(t,0,900); hover(t,1600,900); hover(t,800,450);
                        equal(corners.get(q),t.p.events); t.p.events.clear();
                        hover(t,-20,-30); hover(t,2000,1200);
                        equal(List.of(corners.get(q).get(0),corners.get(q).get(3)),t.p.events);
                    });
                    check("rotation "+q*90+" forward texture corners",()->{
                        Session t=new Session(1600,900,1600,900); t.s.setVideoQuarterTurns(q);
                        float[] m=t.s.textureMatrixForTest();
                        int[][] points={{0,0},{1600,0},{0,900},{1600,900}};
                        for (int i=0;i<4;i++) {
                            near(drawnCorners[q][i*2],m[0]*points[i][0]+m[1]*points[i][1]+m[2]);
                            near(drawnCorners[q][i*2+1],m[3]*points[i][0]+m[4]*points[i][1]+m[5]);
                        }
                    });
                    check("rotation "+q*90+" hardware and touch relative vectors stay upright",()->{
                        Session t=new Session(1600,900,1600,900); t.s.setVideoQuarterTurns(q);
                        t.s.setRelativeMouseMode(true); t.s.setSensitivity(1); t.p.events.clear();
                        MotionEvent e=mouse(MotionEvent.ACTION_HOVER_MOVE,12,-8,0);
                        e.source=InputDevice.SOURCE_MOUSE_RELATIVE; t.s.onGenericMotionEvent(e);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,112,92));
                        equal(List.of("relative:12,-8","relative:12,-8"),t.p.events);
                    });
                    check("rotation "+q*90+" direct tap and trackpad motion stay upright",()->{
                        Session t=new Session(1600,900,1600,900); t.s.setVideoQuarterTurns(q); t.p.events.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,400,225));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,400,225));
                        equal(List.of(clicks[q],"button:1,true","button:1,false"),t.p.events);
                        final boolean[] visible={false};
                        t.s.setTrackpadListener((x,y,vis)->visible[0]=vis);
                        t.s.setTrackpadMode(true); t.s.setSensitivity(1); t.p.events.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,220,20));
                        equal(List.of(moves[q]),t.p.events);
                        equal(true,visible[0]);
                    });
                    check("rotation "+q*90+" hardware two finger and middle wheel vectors stay upright",()->{
                        Session t=new Session(1600,900,1600,900); t.s.setVideoQuarterTurns(q); t.p.events.clear();
                        MotionEvent e=mouse(MotionEvent.ACTION_SCROLL,100,100,0);
                        e.horizontalScroll=2; e.verticalScroll=3; t.s.onGenericMotionEvent(e);
                        t.s.sendScrollDelta(2,-3); equal(List.of("wheel:4,-6","wheel:4,-6"),t.p.events);
                        t.s.setTrackpadMode(true);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                        t.s.onTouchEvent(fingers(MotionEvent.ACTION_POINTER_DOWN,100,100));
                        t.p.events.clear(); t.s.onTouchEvent(fingers(MotionEvent.ACTION_MOVE,116,76));
                        equal(List.of("wheel:4,-6"),t.p.events);
                    });
                }
                check("rotated portrait stream preserves input axes across the SDK boundary",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.p.awaitingFirstFrame=true;
                    t.s.setVideoQuarterTurns(1);
                    List<String> cursorEvents=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,visible)->cursorEvents.add(x+","+y+","+visible));
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    Thread renderer=startRenderer(t);
                    try {
                        // Frame 1: before first decoded video frame, GL_VIEWPORT is [0,0,0,0].
                        EGLSurface rotated=frame(t);
                        equal(1080,rotated.width); equal(2344,rotated.height);
                        equal(false,t.p.inBounds);
                        equal(List.of(),t.p.wireEvents);
                        // Frame 2: first decoded 1080x1920 frame arrives -> syncs EXACT desktop center (960, 540)!
                        t.p.setHostFrame(1080,1920);
                        cursorEvents.clear();
                        EGL14.nextFrame.release();
                        frame(t);
                        equal(true,t.p.inBounds);
                        equal(List.of("wire:960,540,in=true"),t.p.wireEvents);
                        equal(List.of("1172.0,540.0,true"),cursorEvents);
                        // Frame 3: steady viewport must not re-send duplicate center sync.
                        t.p.wireEvents.clear();
                        EGL14.nextFrame.release();
                        frame(t);
                        equal(List.of(),t.p.wireEvents);
                        // Touchpad moves inside left 56% -> pure 1:1 absolute pixel coordinates on 1920x1080 host:
                        // Center (1172,540)->Left -192 -> (980,540) -> wire (768, 540)
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,308,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,308,500));
                        // Up -270 -> (980,270) -> wire (768, 270)
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,500,230));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,500,230));
                        // Down +809 -> (980,1079) -> wire (768, 1079)
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,500,1309));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,500,1309));
                        equal(List.of(
                            "wire:768,540,in=true",
                            "wire:768,270,in=true",
                            "wire:768,1079,in=true"),t.p.wireEvents);
                        // 黑边不累计进触控板位置，终点限制在可见画面的最后一个像素。
                        t.p.wireEvents.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,1349,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,1349,-567));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,1820,-567));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,1820,-567));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,1820,-567));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,500,500));
                        // 锚点 (1080,1079) 加相对位移到右边缘 (1919,12)。
                        equal(List.of(
                            "wire:1080,1079,in=true",
                            "relative:537,0",
                            "relative:0,-1067",
                            "relative:302,0",
                            "button:1,true",
                            "button:1,false"),t.p.wireEvents);
                        equal("2131.0,12.0,true",cursorEvents.get(cursorEvents.size()-1));
                        // 桌面下的模式事件不是持续位置反馈，不得将本地光标回拉。
                        cursorEvents.clear();
                        t.p.emitHostCursor(1300,223);
                        EGL14.nextFrame.release();
                        frame(t);
                        t.p.emitHostCursor(1618,223);
                        EGL14.nextFrame.release();
                        frame(t);
                        equal(List.of(),cursorEvents);
                        // Returning across seam to left half re-locks pure absolute immediately (zero drift).
                        t.p.wireEvents.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,1000,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,100,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,100,500));
                        equal(List.of("wire:1019,12,in=true"),t.p.wireEvents);
                        // Hardware mouse hover & direct taps across both halves work seamlessly:
                        t.p.wireEvents.clear();
                        hover(t,212,0);     // desktop top-left -> wire (0, 1)
                        hover(t,1172,540);  // desktop center -> wire (960, 540)
                        hover(t,2131,1079); // desktop bottom-right -> anchor (1080, 1079) + relative (+839, 0)
                        equal(List.of(
                            "wire:0,1,in=true",
                            "wire:960,540,in=true",
                            "wire:1080,1079,in=true",
                            "relative:839,0"),t.p.wireEvents);
                        t.p.wireEvents.clear();
                        t.s.setTrackpadMode(false);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,1172,0));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,1172,0));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,1172,1079));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,1172,1079));
                        equal(List.of(
                            "wire:960,1,in=true","button:1,true","button:1,false",
                            "wire:960,1079,in=true","button:1,true","button:1,false"),t.p.wireEvents);
                        // Reconnect with a fresh Parsec instance re-syncs exact center (960, 540).
                        t.s.setTrackpadMode(true);
                        Parsec next=new Parsec();
                        next.setHostFrame(1080,1920);
                        t.s.setParsec(null);
                        t.s.setParsec(next);
                        EGL14.nextFrame.release();
                        frame(next);
                        equal(true,next.inBounds);
                        equal(List.of("wire:960,540,in=true"),next.wireEvents);
                        next.wireEvents.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,500,500));
                        equal(List.of("button:1,true","button:1,false"),next.wireEvents);
                    } finally { stopRenderer(t,renderer); }
                });
                check("host cursor modes restore the exit position without desktop echoes",()->{
                    for (int q=0;q<4;q++) {
                        Session t=new Session(2344,1080,2344,1080);
                        t.p.setHostFrame(q%2==0?1920:1080,q%2==0?1080:1920);
                        t.s.setVideoQuarterTurns(q);
                        List<String> cursorEvents=new java.util.ArrayList<>();
                        final float[] cursor={0,0};
                        t.s.setTrackpadListener((x,y,visible)->{
                            cursor[0]=x; cursor[1]=y;
                            cursorEvents.add(x+","+y+","+visible);
                        });
                        t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                        Thread renderer=startRenderer(t);
                        try {
                            frame(t); t.p.wireEvents.clear(); cursorEvents.clear();
                            t.p.cursorRelative=true;
                            EGL14.nextFrame.release(); frame(t);
                            equal(true,t.s.isRelativeMouseMode());
                            equal(false,cursorEvents.get(cursorEvents.size()-1).endsWith(",true"));
                            MotionEvent delta=mouse(MotionEvent.ACTION_HOVER_MOVE,7,-4,0);
                            delta.source=InputDevice.SOURCE_MOUSE_RELATIVE;
                            t.s.onGenericMotionEvent(delta);
                            equal(List.of("relative:7,-4"),t.p.wireEvents);
                            t.p.cursorRelative=false;
                            t.p.emitHostCursor(q%2==0?1830:1618,q%2==0?11:223);
                            EGL14.nextFrame.release(); frame(t);
                            equal(false,t.s.isRelativeMouseMode());
                            near(1830f,cursor[0]); near(11f,cursor[1]);
                            equal(true,cursorEvents.get(cursorEvents.size()-1).endsWith(",true"));
                            cursorEvents.clear();
                            t.p.emitHostCursor(0,0);
                            EGL14.nextFrame.release(); frame(t);
                            equal(List.of(),cursorEvents);
                            t.p.cursorRelative=true;
                            EGL14.nextFrame.release(); frame(t);
                            t.p.cursorRelative=false;
                            t.p.emitHostCursor(q%2==0?212:0,q%2==0?0:212);
                            EGL14.nextFrame.release(); frame(t);
                            near(212f,cursor[0]); near(0f,cursor[1]);
                            equal(true,cursorEvents.get(cursorEvents.size()-1).endsWith(",true"));
                        } finally { stopRenderer(t,renderer); }
                    }
                });
                check("touchpad clamps to video edges and reverses without black-bar travel",()->{
                    for (int q=0;q<4;q++) {
                        for (boolean portrait:List.of(false,true)) {
                            Session t=new Session(portrait?1080:2344,portrait?2344:1080,
                                    portrait?1080:2344,portrait?2344:1080);
                            t.p.setHostFrame(q%2==0?1920:1080,q%2==0?1080:1920);
                            t.s.setVideoQuarterTurns(q);
                            final float[] cursor={0,0};
                            t.s.setTrackpadListener((x,y,visible)->{ cursor[0]=x; cursor[1]=y; });
                            t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                            Thread renderer=startRenderer(t);
                            try {
                                frame(t);
                                t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,10100,10100));
                                near(portrait?1079:2131,cursor[0]);
                                near(portrait?1475:1079,cursor[1]);
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,10099,10099));
                                near(portrait?1078:2130,cursor[0]);
                                near(portrait?1474:1078,cursor[1]);
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,-10099,-10099));
                                near(portrait?0:212,cursor[0]);
                                near(portrait?868:0,cursor[1]);
                            } finally { stopRenderer(t,renderer); }
                        }
                    }
                });
                check("scaled rotated desktop reaches the same host pixels across the seam and back",()->{
                    for (int q:new int[]{1,3}) {
                        Session t=new Session(2344,1080,2344,1080);
                        t.p.setHostFrame(1600,2560);
                        t.s.setVideoQuarterTurns(q);
                        t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                        Thread renderer=startRenderer(t);
                        try {
                            frame(t);
                            // 1728×1080 的可见画面映射到 2560×1600，起点为画面中心。
                            equal(1280,t.p.hostX); equal(800,t.p.hostY);
                            t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,0,0));
                            for (int[] p:new int[][]{{216,0,1600,800},{432,0,1920,800},
                                    {648,-270,2240,400},{863,539,2559,1599},{432,270,1920,1200},
                                    {0,0,1280,800},{863,0,2559,800}}) {
                                t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,p[0],p[1]));
                                equal(p[2],t.p.hostX); equal(p[3],t.p.hostY);
                            }
                            t.s.onTouchEvent(event(MotionEvent.ACTION_UP,863,0));
                            t.s.setTrackpadMode(false);
                            hover(t,308,0); equal(0,t.p.hostX); equal(1,t.p.hostY);
                            hover(t,1172,540); equal(1280,t.p.hostX); equal(800,t.p.hostY);
                            hover(t,2035,1079); equal(2559,t.p.hostX); equal(1599,t.p.hostY);
                            t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,1604,270));
                            t.s.onTouchEvent(event(MotionEvent.ACTION_UP,1604,270));
                            equal(1920,t.p.hostX); equal(400,t.p.hostY);
                        } finally { stopRenderer(t,renderer); }
                    }
                });
                check("right side retains fractional movement across finger lifts",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.p.setHostFrame(1080,1920); t.s.setVideoQuarterTurns(1);
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1.6f);
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t); EGL14.nextFrame.release(); frame(t);
                        for (int count:new int[]{1,5}) {
                            t.s.setTrackpadMode(true);
                            for (int i=-1;i<count;i++) {
                                t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,0,0));
                                t.s.onTouchEvent(event(MotionEvent.ACTION_UP,i<0?205:80/count,0));
                            }
                            equal(1416,t.p.hostX); equal(540,t.p.hostY);
                        }
                    } finally { stopRenderer(t,renderer); }
                });
                check("late frame dimensions and same-aspect resolution changes realign the right side",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.p.setHostFrame(2160,3840); t.p.sizeUnavailable=true;
                    t.s.setVideoQuarterTurns(1); t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t); EGL14.nextFrame.release(); frame(t);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,0,0));
                        // 画面中心到最后一列是 959 像素；不能把越界后被截断的一像素算入回程。
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,959,0));
                        t.p.sizeUnavailable=false;
                        for (int i=0;i<30;i++) { EGL14.nextFrame.release(); frame(t); }
                        equal(3839,t.p.hostX); equal(1080,t.p.hostY);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,0,0));
                        equal(1920,t.p.hostX); equal(1080,t.p.hostY);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,120,0));
                        equal(2160,t.p.hostX);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,480,270));
                        equal(2880,t.p.hostX); equal(1620,t.p.hostY);
                        t.p.setHostFrame(1080,1920);
                        for (int i=0;i<300;i++) { EGL14.nextFrame.release(); frame(t); }
                        equal(1440,t.p.hostX); equal(810,t.p.hostY);
                    } finally { stopRenderer(t,renderer); }
                });
                check("pointer lock relative mode accumulates sub-pixel drags without dropping slow motion",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.s.setRelativeMouseMode(true);
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1); t.p.events.clear();
                    MotionEvent down1=event(MotionEvent.ACTION_DOWN,500f,500f); down1.time=10000;
                    t.s.onTouchEvent(down1);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,500.4f,500f));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,500.8f,500f));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,501.2f,500f));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,501.6f,500f));
                    MotionEvent up1=event(MotionEvent.ACTION_UP,501.6f,500f); up1.time=10300;
                    t.s.onTouchEvent(up1);
                    MotionEvent down2=event(MotionEvent.ACTION_DOWN,500f,500f); down2.time=10700;
                    t.s.onTouchEvent(down2);
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,499.6f,500f));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,499.2f,500f));
                    MotionEvent up2=event(MotionEvent.ACTION_UP,499.2f,500f); up2.time=11000;
                    t.s.onTouchEvent(up2);
                    equal(List.of("relative:1,0","relative:1,0","relative:-1,0"),t.p.events);
                });
                check("unrotated touchpad syncs center cursor on first decoded frame",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.p.awaitingFirstFrame=true;
                    List<String> cursorEvents=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,visible)->cursorEvents.add(x+","+y+","+visible));
                    t.s.setTrackpadMode(true);
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t);
                        equal(false,t.p.inBounds);
                        equal(List.of(),t.p.wireEvents);
                        cursorEvents.clear();
                        t.p.setHostFrame(1920,1080);
                        EGL14.nextFrame.release();
                        frame(t);
                        equal(true,t.p.inBounds);
                        equal(List.of("wire:960,540,in=true"),t.p.wireEvents);
                        equal(List.of("1172.0,540.0,true"),cursorEvents);
                        t.p.wireEvents.clear();
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,500,500));
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,500,500));
                        equal(List.of("button:1,true","button:1,false"),t.p.wireEvents);
                    } finally { stopRenderer(t,renderer); }
                });
                check("pointer lock cursor stays hidden across zoom reset and settings reapply",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.p.setHostFrame(1080,1920);
                    t.s.setVideoQuarterTurns(1);
                    t.s.setTrackpadMode(true);
                    t.p.cursorRelative=true;
                    t.s.setRelativeMouseMode(true);
                    List<Boolean> vis=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,visible)->vis.add(visible));
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t);
                        t.p.wireEvents.clear(); vis.clear();
                        t.s.resetZoom();
                        t.s.setTrackpadMode(true);
                        EGL14.nextFrame.release();
                        frame(t);
                        if (vis.contains(true)) throw new AssertionError("local cursor revived: "+vis);
                        equal(List.of(),t.p.wireEvents);
                    } finally { stopRenderer(t,renderer); }
                });
                check("portrait view with 90-rotated 1080x1920 stream maps letterbox cleanly",()->{
                    Session t=new Session(1080,2344,1080,2344);
                    t.p.setHostFrame(1080,1920);
                    t.s.setVideoQuarterTurns(1);
                    Thread renderer=startRenderer(t);
                    try {
                        EGLSurface rotated=frame(t);
                        equal(2344,rotated.width); equal(1080,rotated.height);
                        // GLViewport inside 2344x1080 for 1080x1920 is [868, 0, 608, 1080]
                        // Rotated 90 CW into 1080x2344 -> visible desktop is [0..1080] x [868..1476]
                        t.p.wireEvents.clear();
                        hover(t,0,868);
                        hover(t,540,1172);
                        hover(t,1079,1475);
                        equal(1919,t.p.hostX); equal(1079,t.p.hostY);
                        equal(List.of("wire:1,0,in=true","wire:960,540,in=true"),t.p.wireEvents.subList(0,2));
                    } finally { stopRenderer(t,renderer); }
                });
                check("odd EGL letterbox margin stays inBounds on top and bottom edges",()->{
                    Session t=new Session(2345,1080,2345,1080);
                    t.p.setHostFrame(1080,1920);
                    t.s.setVideoQuarterTurns(1);
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t);
                        t.p.wireEvents.clear();
                        hover(t,1172,0);
                        hover(t,1172,1079);
                        equal(List.of("wire:960,0,in=true","wire:960,1080,in=true"),t.p.wireEvents);
                    } finally { stopRenderer(t,renderer); }
                });
                check("relative mode does not revive local cursor or send absolute jumps",()->{
                    Session t=new Session(1600,900,1600,900);
                    List<Boolean> vis=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,visible)->vis.add(visible));
                    t.s.setTrackpadMode(true);
                    t.s.setRelativeMouseMode(true);
                    t.p.events.clear(); vis.clear();
                    t.s.resetTouchState();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,400,400));
                    t.s.onTouchEvent(fingers(MotionEvent.ACTION_POINTER_DOWN,400,400));
                    equal(List.of(),vis);
                    for (String ev : t.p.events) {
                        if (ev.startsWith("absolute:")) throw new AssertionError("unexpected "+ev);
                    }
                });
                check("rotation cancels pending click and invalidates old gesture",()->{
                    Session t=new Session(); t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,100,100));
                    t.s.setVideoQuarterTurns(1); t.p.events.clear(); t.s.flushDelayedForTest();
                    t.s.onTouchEvent(event(MotionEvent.ACTION_MOVE,120,120));
                    t.s.onTouchEvent(event(MotionEvent.ACTION_UP,120,120)); equal(List.of(),t.p.events);
                });
                check("rotated reconnect restores buffer size and resize keeps rotation",()->{
                    Session t=new Session(); t.s.setVideoQuarterTurns(3);
                    Parsec next=new Parsec(); t.s.setParsec(null); t.s.setParsec(next);
                    equal(2400,next.width); equal(1080,next.height);
                    t.s.layoutForTest(2400,1080); t.s.resizeForTest(2400,1080);
                    equal(1080,next.width); equal(2400,next.height); next.events.clear();
                    hover(t,600,270); equal(List.of("absolute:270,600"),next.events);
                });
                check("rotation waits for EGL resize before accepting input",()->{
                    Session t=new Session(1600,900,1600,900); Thread renderer=startRenderer(t);
                    try {
                        EGLSurface previous=frame(t);
                        t.s.setVideoQuarterTurns(1); t.p.events.clear();
                        hover(t,400,225); equal(List.of(),t.p.events);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_DOWN,400,225));
                        t.s.flushDelayedForTest(); equal(List.of(),t.p.events);
                        t.s.setParsec(null); t.s.setParsec(t.p);
                        equal(1600,t.p.width); equal(900,t.p.height); t.p.events.clear();
                        EGL14.nextFrame.release(); EGLSurface rotated=frame(t);
                        equal(true,previous.destroyed); equal(900,rotated.width); equal(1600,rotated.height);
                        t.s.onTouchEvent(event(MotionEvent.ACTION_UP,400,225)); equal(List.of(),t.p.events);
                        hover(t,400,225); equal(List.of("absolute:400,225"),t.p.events);
                    } finally { stopRenderer(t,renderer); }
                });
                check("live EGL surface follows every rotation and portrait landscape resize",()->{
                    Session t=new Session(1600,900,1600,900); Thread renderer=startRenderer(t);
                    try {
                        frame(t);
                        String[] liveClicks={"absolute:400,225","absolute:400,225","absolute:400,225","absolute:400,225"};
                        for (int q:new int[]{1,2,3,0}) {
                            t.s.setVideoQuarterTurns(q); EGL14.nextFrame.release();
                            EGLSurface surface=frame(t);
                            equal(q%2==0?1600:900,surface.width); equal(q%2==0?900:1600,surface.height);
                            t.p.events.clear(); hover(t,400,225); equal(List.of(liveClicks[q]),t.p.events);
                        }
                        t.s.layoutForTest(900,1600); t.s.resizeForTest(900,1600);
                        EGL14.nextFrame.release(); EGLSurface portrait=frame(t);
                        equal(900,portrait.width); equal(1600,portrait.height);
                        t.s.layoutForTest(1600,650); t.s.resizeForTest(1600,650);
                        EGL14.nextFrame.release(); EGLSurface keyboard=frame(t);
                        equal(1600,keyboard.width); equal(650,keyboard.height);
                    } finally { stopRenderer(t,renderer); }
                });
                check("SDK and mouse use actual queried EGL dimensions",()->{
                    Session t=new Session(1600,900,1600,900);
                    EGL14.widthAdjustment=-8; EGL14.heightAdjustment=-4;
                    Thread renderer=startRenderer(t);
                    try {
                        frame(t); equal(1592,t.p.width); equal(896,t.p.height);
                        t.p.events.clear(); hover(t,800,450);
                        equal(List.of("absolute:796,448"),t.p.events);
                    } finally { stopRenderer(t,renderer); }
                });
                check("diagnostics record actual gestures SDK outputs and graphics boundaries",()->{
                    Session t=new Session(2344,1080,2344,1080);
                    t.p.setHostFrame(1080,1920);
                    t.s.setVideoQuarterTurns(1);
                    t.s.setTrackpadMode(true); t.s.setSensitivity(1);
                    List<String> overlayPositions=new java.util.ArrayList<>();
                    t.s.setTrackpadListener((x,y,visible)->{
                        if (visible) overlayPositions.add(x+","+y);
                    });
                    t.s.startInputDiagnostics("diagnostic-device"); Thread renderer=startRenderer(t);
                    try {
                        frame(t);
                        t.s.onSurfaceTextureUpdated(t.s.getSurfaceTexture());
                        long time=10000;
                        for (int[] delta:new int[][]{{-192,0},{192,0},{0,-270},{0,270}}) {
                            MotionEvent down=event(MotionEvent.ACTION_DOWN,500,500); down.time=time;
                            t.s.onTouchEvent(down);
                            MotionEvent move=event(MotionEvent.ACTION_MOVE,500+delta[0],500+delta[1]);
                            move.time=time+120; t.s.onTouchEvent(move);
                            MotionEvent up=event(MotionEvent.ACTION_UP,move.getX(),move.getY());
                            up.time=time+140; t.s.onTouchEvent(up); time+=400;
                        }
                        String trace=t.s.stopInputDiagnostics();
                        for (String value:List.of("diagnostic-device", "videoRotation=90", "relative=false",
                                "delta=-192.0,0.0", "delta=192.0,0.0", "delta=0.0,-270.0", "delta=0.0,270.0",
                                "sdk=768,752", "sdk=960,752", "sdk=960,482", "overlay local=980.0,540.0",
                                "GLViewport=[0, 212, 1080, 1920]", "surfaceTextureMatrix=")) {
                            if (!trace.contains(value)) throw new AssertionError("missing trace: "+value);
                        }
                        if (!overlayPositions.contains("980.0,540.0")) {
                            throw new AssertionError("cursor overlay did not follow the left gesture");
                        }
                        equal(false,t.s.isInputDiagnosticsRunning());
                        hover(t,1,1); equal(trace,t.s.stopInputDiagnostics());
                    } finally { stopRenderer(t,renderer); }
                });
                System.out.println(passed+" passed, "+failed+" failed");
                if (failed>0) System.exit(1);
            }
        }
    """,
    "ParseSources.java": """
        import com.sun.source.util.JavacTask;
        import javax.tools.*;
        import java.util.List;
        public class ParseSources {
            public static void main(String[] args) throws Exception {
                JavaCompiler compiler=ToolProvider.getSystemJavaCompiler();
                DiagnosticCollector<JavaFileObject> diagnostics=new DiagnosticCollector<>();
                try (StandardJavaFileManager files=compiler.getStandardFileManager(
                        diagnostics,null,java.nio.charset.StandardCharsets.UTF_8)) {
                    JavacTask task=(JavacTask)compiler.getTask(null,files,diagnostics,
                        List.of("-proc:none"),null,files.getJavaFileObjects(args));
                    task.parse();
                    for (Diagnostic<?> d : diagnostics.getDiagnostics()) {
                        if (d.getKind()==Diagnostic.Kind.ERROR) throw new AssertionError(d.toString());
                    }
                }
                System.out.println("PASS production Java syntax");
            }
        }
    """,
}

for egl_type in ("EGLConfig", "EGLContext", "EGLDisplay"):
    FIXTURES[f"android/opengl/{egl_type}.java"] = (
        f"package android.opengl; public class {egl_type} {{}}"
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--surface-source", type=Path, default=SURFACE)
    args = parser.parse_args()
    for command in ("javac", "java"):
        if not shutil.which(command):
            parser.error(f"{command} is required (JDK 17+)")
    with tempfile.TemporaryDirectory(prefix="openparsec-input-") as directory:
        work = Path(directory)
        files = []
        for name, source in FIXTURES.items():
            path = work / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(textwrap.dedent(source), encoding="utf-8")
            files.append(str(path))
        source = work / "com/example/parsecdemo/ClientGLSurface.java"
        source.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(args.surface_source, source)
        rotation = source.with_name("VideoRotation.java")
        shutil.copyfile(SURFACE.with_name("VideoRotation.java"), rotation)
        files.append(str(rotation))
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-d", str(work),
                        *files, str(source)], check=True, timeout=20)
        subprocess.run(["java", "-cp", str(work), "ParseSources", str(args.surface_source),
                        str(ACTIVITY)], check=True, timeout=10)
        subprocess.run(["java", "-cp", str(work), "InputRegression"], check=True, timeout=10)


if __name__ == "__main__":
    main()
