package forge.app;

import android.app.Activity;
import android.app.Application;
import android.app.Presentation;
import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.android.AndroidInput;

import forge.DualScreen;
import forge.Forge;

/** The second screen of a device such as the AYN Thor: a window there, on which the drawing thread of the app can draw. */
final class SecondScreen implements DualScreen.Display, SurfaceHolder.Callback, DisplayManager.DisplayListener, Application.ActivityLifecycleCallbacks {
    private static final String TAG = "ForgeSecondScreen";

    static void start(final Activity activity) {
        try {
            final SecondScreen screen = new SecondScreen(activity);
            screen.displays.registerDisplayListener(screen, null);
            activity.getApplication().registerActivityLifecycleCallbacks(screen);
            screen.show();
        } catch (RuntimeException e) {
            Log.e(TAG, "No second screen", e); //the app works without it
        }
    }

    private final Activity activity;
    private final DisplayManager displays;
    private Presentation window;

    //the surface comes and goes on the main thread, and is drawn on by another one
    private final Object lock = new Object();
    private Surface surface;
    private int width, height;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private Surface eglSurfaceOf;
    private EGLContext eglContext;
    private EGLDisplay eglDisplay;
    private EGLSurface mainDraw, mainRead;

    private SecondScreen(final Activity activity0) {
        activity = activity0;
        displays = (DisplayManager) activity.getSystemService(Context.DISPLAY_SERVICE);
    }

    //---- the window

    private Display findDisplay() {
        final int own = activity.getWindowManager().getDefaultDisplay().getDisplayId();
        for (final Display display : displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (display.getDisplayId() != own && display.isValid()) {
                return display;
            }
        }
        return null;
    }

    private void show() {
        if (window != null) {
            return;
        }
        final Display display = findDisplay();
        if (display == null) {
            return;
        }
        try {
            window = new Presentation(activity, display) {
                @Override
                protected void onCreate(final Bundle state) {
                    super.onCreate(state);
                    //the buttons and the keyboard stay with the main window
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_FULLSCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    final SurfaceView view = new SurfaceView(getContext());
                    view.getHolder().setFormat(PixelFormat.RGBX_8888);
                    view.getHolder().addCallback(SecondScreen.this);
                    view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
                    view.setOnTouchListener((v, event) -> touch(v, event));
                    setContentView(view);
                }
            };
            window.setCancelable(false);
            window.setOnDismissListener(d -> window = null);
            window.show();
            Log.i(TAG, "Window on " + display);
        } catch (RuntimeException e) { //the display is just gone, or does not allow it
            Log.e(TAG, "No window on " + display, e);
            window = null;
        }
    }

    private void hide() {
        if (window != null) {
            window.dismiss();
            window = null;
        }
    }

    /** The lower screen is the part of the picture below the first one. */
    private static boolean touch(final View view, final MotionEvent event) {
        if (!(Gdx.input instanceof AndroidInput) || !DualScreen.isActive(Forge.getCurrentScreen())) {
            return true;
        }
        final MotionEvent moved = MotionEvent.obtain(event);
        moved.offsetLocation(0, Forge.getScreenHeight());
        ((AndroidInput) Gdx.input).onTouch(null, moved); //no view: the keyboard focus stays where it is
        moved.recycle();
        return true;
    }

    @Override
    public void surfaceCreated(final SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(final SurfaceHolder holder, final int format, final int width0, final int height0) {
        synchronized (lock) {
            surface = holder.getSurface();
            width = width0;
            height = height0;
        }
        Log.i(TAG, "Surface " + width0 + " x " + height0);
        DualScreen.setDisplay(this);
        Gdx.graphics.requestRendering();
    }

    @Override
    public void surfaceDestroyed(final SurfaceHolder holder) {
        DualScreen.setDisplay(null);
        synchronized (lock) { //waits until a frame is finished
            surface = null;
        }
        if (Gdx.graphics != null) {
            Gdx.graphics.requestRendering();
        }
    }

    @Override
    public void onDisplayAdded(final int id) {
        show();
    }

    @Override
    public void onDisplayRemoved(final int id) {
        if (window != null && window.getDisplay().getDisplayId() == id) {
            hide();
        }
    }

    @Override
    public void onDisplayChanged(final int id) {
    }

    //---- drawing, on the thread of the app

    @Override
    public int getWidth() {
        return width;
    }

    @Override
    public int getHeight() {
        return height;
    }

    @Override
    public boolean begin() {
        synchronized (lock) {
            if (surface == null || !surface.isValid()) {
                return false;
            }
            final EGLContext context = EGL14.eglGetCurrentContext();
            eglDisplay = EGL14.eglGetCurrentDisplay();
            mainDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW);
            mainRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ);
            if (eglSurfaceOf != surface || !context.equals(eglContext)) {
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface);
                }
                eglSurface = create(context);
                eglSurfaceOf = surface;
                eglContext = context;
                if (eglSurface != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, context)) {
                    EGL14.eglSwapInterval(eglDisplay, 0); //the first screen sets the pace
                }
            }
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                return false;
            }
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, context)) {
                Log.w(TAG, "eglMakeCurrent " + EGL14.eglGetError());
                eglSurfaceOf = null; //try again with a new one
                EGL14.eglMakeCurrent(eglDisplay, mainDraw, mainRead, context);
                return false;
            }
            return true;
        }
    }

    /** With the same settings as the main window, because they share one context. */
    private EGLSurface create(final EGLContext context) {
        final int[] id = new int[1], count = new int[1];
        final EGLConfig[] configs = new EGLConfig[1];
        EGL14.eglQueryContext(eglDisplay, context, EGL14.EGL_CONFIG_ID, id, 0);
        if (!EGL14.eglChooseConfig(eglDisplay, new int[] {EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE}, 0, configs, 0, 1, count, 0) || count[0] < 1) {
            Log.w(TAG, "No configuration " + id[0]);
            return EGL14.EGL_NO_SURFACE;
        }
        try {
            final EGLSurface created = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], surface, new int[] {EGL14.EGL_NONE}, 0);
            return created == null ? EGL14.EGL_NO_SURFACE : created;
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "No surface", e);
            return EGL14.EGL_NO_SURFACE;
        }
    }

    @Override
    public void end() {
        synchronized (lock) {
            if (surface != null) {
                EGL14.eglSwapBuffers(eglDisplay, eglSurface);
            }
            EGL14.eglMakeCurrent(eglDisplay, mainDraw, mainRead, eglContext);
        }
    }

    //---- the app comes and goes

    @Override
    public void onActivityStarted(final Activity a) {
        if (a == activity) {
            show();
        }
    }

    @Override
    public void onActivityStopped(final Activity a) {
        if (a == activity) {
            hide();
        }
    }

    @Override
    public void onActivityDestroyed(final Activity a) {
        if (a == activity) {
            hide();
            displays.unregisterDisplayListener(this);
            activity.getApplication().unregisterActivityLifecycleCallbacks(this);
        }
    }

    @Override
    public void onActivityCreated(final Activity a, final Bundle state) {
    }

    @Override
    public void onActivityResumed(final Activity a) {
    }

    @Override
    public void onActivityPaused(final Activity a) {
    }

    @Override
    public void onActivitySaveInstanceState(final Activity a, final Bundle state) {
    }
}
