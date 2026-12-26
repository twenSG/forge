package forge;

import com.badlogic.gdx.Gdx;

/**
 * Draws less while nothing moves, most of all in a match while the player thinks. It never stops the drawing, so a
 * change that nobody reported still appears a moment later. It does nothing on a platform that did not enable it.
 */
public final class RenderSaver {
    public interface Control {
        /** Called on the thread that draws. */
        void setIdle(boolean idle);
    }

    private static final long STAY_AWAKE_NANOS = 1_000_000_000L;

    private static Control control;
    private static Thread drawThread;
    private static volatile long lastActivity = System.nanoTime();
    private static boolean idle;

    private RenderSaver() {
    }

    public static void enable(final Control control0) {
        control = control0;
    }

    public static boolean isEnabled() {
        return control != null;
    }

    public static boolean isIdle() {
        return idle;
    }

    /** Something happens: a touch, a change in the game, a loaded picture. From any thread. */
    public static void wake() {
        lastActivity = System.nanoTime();
        if (idle && Thread.currentThread() == drawThread) {
            setIdle(false); //from another thread it takes effect in the next frame
        }
    }

    /** Each frame. */
    static void frame(final boolean busy) {
        if (control == null) {
            return;
        }
        drawThread = Thread.currentThread();
        if (busy || Gdx.input.isTouched()) {
            lastActivity = System.nanoTime();
        }
        final boolean rest = System.nanoTime() - lastActivity > STAY_AWAKE_NANOS;
        if (rest != idle) {
            setIdle(rest);
        }
    }

    private static void setIdle(final boolean idle0) {
        idle = idle0;
        control.setIdle(idle0);
    }
}
