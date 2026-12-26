package forge;

import java.util.List;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Preferences;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.math.Rectangle;

import forge.assets.FImage;
import forge.card.CardZoom;
import forge.gui.error.BugReporter;
import forge.input.ControllerSupport;
import forge.screens.match.MatchScreen;
import forge.screens.match.views.VPlayerPanel;
import forge.screens.match.views.VPrompt;
import forge.screens.match.views.VUnifiedPhase;
import forge.toolbox.FContainer;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FOverlay;

/**
 * A match on a device with two screens, such as the AYN Thor: one player on each of them.
 * The match is laid out as one tall picture: the first screen shows the upper part of it, and the second screen
 * the part below that. So the rest of Forge needs to know nothing about the second screen. All other screens
 * use only the first one.
 */
public final class DualScreen {
    /** The second screen. All of it is used on the thread that draws. */
    public interface Display {
        int getWidth();
        int getHeight();
        /** What is drawn from now on goes to the second screen; false if that is not possible now. */
        boolean begin();
        void end();
    }

    private static final String SWAPPED = "opponentAbove";
    private static Display display;
    private static OrthographicCamera camera;
    private static Boolean opponentAbove;
    private static boolean blank;
    private static final Rectangle upper = new Rectangle(), lower = new Rectangle();

    private DualScreen() {
    }

    /** Null if the second screen is gone. */
    public static void setDisplay(final Display display0) {
        display = display0;
        blank = false;
    }

    private static Preferences getPreferences() {
        return Gdx.app.getPreferences("forge-dual-screen");
    }

    /** The player is on the first, larger screen, if this is false. */
    public static boolean isOpponentAbove() {
        if (opponentAbove == null) {
            opponentAbove = getPreferences().getBoolean(SWAPPED, false);
        }
        return opponentAbove;
    }

    public static void swap() {
        opponentAbove = !isOpponentAbove();
        getPreferences().putBoolean(SWAPPED, opponentAbove).flush();
        if (Forge.getCurrentScreen() instanceof MatchScreen match) {
            match.revalidate(true);
            ControllerSupport.resetCursor();
        }
    }

    public static boolean isAvailable() {
        return display != null;
    }

    /** Only for a match of two players, with one of them at the device. */
    public static boolean isActive(final FContainer screen) {
        return display != null && !Forge.isMobileAdventureMode && Forge.isLandscapeMode()
                && screen instanceof MatchScreen match && MatchScreen.getPlayerPanels().size() == 2
                && match.getPlayerPanelsList().size() == 2 && match.getPrompt(match.getTopPlayerPanel().getPlayer()) == match.getActivePrompt()
                && !match.isTopHumanPlayerActive();
    }

    public static Rectangle getUpper() {
        return upper.set(0, 0, Forge.getScreenWidth(), Forge.getScreenHeight());
    }

    public static Rectangle getLower() {
        return display == null ? lower.set(0, 0, 0, 0) : lower.set(0, Forge.getScreenHeight(), display.getWidth(), display.getHeight());
    }

    //---- the layout of the match

    /** The menu, the messages and the buttons go to the lower screen, near the thumbs. */
    public static void layout(final FDisplayObject header, final FDisplayObject scroller, final VPrompt prompt, final VUnifiedPhase phase) {
        final Rectangle r = getLower();
        final float bar = header.getHeight();
        final float phaseWidth = phase.isVisible() ? Math.min(phase.getWidth(), r.width * 0.4f) : 0;
        header.setBounds(r.x, r.y, r.width - phaseWidth, bar);
        if (phaseWidth > 0) {
            phase.setBounds(r.x + r.width - phaseWidth, r.y, phaseWidth, bar);
            phase.getMenu().layoutFor(r.width, r.y + bar, r.height - VPrompt.HEIGHT - bar);
        }
        scroller.setBounds(0, 0, getUpper().width, r.y + r.height);
        prompt.setBounds(r.x, r.y + r.height - VPrompt.HEIGHT, r.width, VPrompt.HEIGHT);
    }

    /** The first panel is that of the opponent. */
    public static void layoutPanels(final List<VPlayerPanel> panels, final float bar) {
        final VPlayerPanel first = panels.get(isOpponentAbove() ? 0 : 1), second = panels.get(isOpponentAbove() ? 1 : 0);
        final Rectangle u = getUpper();
        first.setBounds(u.x, u.y, u.width, u.height);
        final Rectangle l = getLower();
        second.setBounds(l.x, l.y + bar, l.width, l.height - bar - VPrompt.HEIGHT);
    }

    public static Rectangle getDropDownBoundary() {
        final Rectangle r = getLower();
        return new Rectangle(r.x, r.y, r.width, r.height - VPrompt.HEIGHT); //not over the buttons
    }

    public static void drawBackground(final Graphics g, final FImage image) {
        for (int i = 0; i < 2; i++) {
            final Rectangle r = i == 0 ? getUpper() : getLower();
            final float scale = Math.max(r.width / image.getWidth(), r.height / image.getHeight());
            final float w = image.getWidth() * scale, h = image.getHeight() * scale;
            if (g.startClip(r.x, r.y, r.width, r.height)) {
                g.drawImage(image, r.x + (r.width - w) / 2, r.y + (r.height - h) / 2, w, h);
            }
            g.endClip();
        }
    }

    //---- drawing

    /** Draws a frame on both screens, or returns false if this is one for the first screen alone. */
    static boolean render(final FContainer screen) {
        if (!isActive(screen)) {
            leave(screen);
            return false;
        }
        final Rectangle u = getUpper();
        final Rectangle l = getLower();
        final float height = l.y + l.height;
        if (screen.getHeight() != height || screen.getWidth() != u.width) {
            screen.setSize(u.width, height);
        }
        screen.screenPos.set(0, 0, u.width, height);
        for (final FOverlay overlay : FOverlay.getOverlays()) {
            final Rectangle r = overlay instanceof CardZoom ? u : l; //a card is shown on the larger screen
            if (overlay.getLeft() != r.x || overlay.getTop() != r.y || overlay.getWidth() != r.width || overlay.getHeight() != r.height) {
                overlay.setBounds(r.x, r.y, r.width, r.height);
            }
        }
        ControllerSupport.update();

        draw(screen, u, Forge.camera.combined);
        if (display.begin()) {
            try {
                if (camera == null || camera.viewportWidth != l.width || camera.viewportHeight != l.height) {
                    camera = new OrthographicCamera(l.width, l.height);
                    camera.position.set(l.width / 2f, l.height / 2f, 0);
                    camera.update();
                }
                Gdx.gl.glViewport(0, 0, (int) l.width, (int) l.height);
                Gdx.gl.glClearColor(0, 0, 0, 1);
                Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                draw(screen, l, camera.combined);
            } finally {
                display.end();
                Gdx.gl.glViewport(0, 0, Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
            }
            blank = false;
        }
        if (Forge.needsUpdate && Forge.getAssets().manager().update(16)) {
            Forge.needsUpdate = false;
        }
        return true;
    }

    private static void draw(final FContainer screen, final Rectangle part, final com.badlogic.gdx.math.Matrix4 projection) {
        final Graphics g = Forge.getGraphics();
        try {
            g.setProjectionMatrix(projection);
            //the lower edge of the part is the lower edge of the screen
            g.begin(getUpper().width, part.y + part.height);
            g.setVisibleBounds(part);
            screen.draw(g);
            for (final FOverlay overlay : FOverlay.getOverlays()) {
                if (overlay.isVisibleOnScreen(Forge.getCurrentScreen())) {
                    g.draw(overlay);
                }
            }
            ControllerSupport.draw(g);
        } catch (Exception e) {
            if (BugReporter.isSentryEnabled()) {
                BugReporter.reportException(e);
            } else {
                e.printStackTrace();
            }
        } finally {
            g.end();
        }
    }

    /** Back to one screen. */
    private static void leave(final FContainer screen) {
        if (screen instanceof MatchScreen && screen.getHeight() > Forge.getScreenHeight()) {
            screen.setSize(Forge.getScreenWidth(), Forge.getScreenHeight());
        }
        for (final FOverlay overlay : FOverlay.getOverlays()) {
            if (overlay.getTop() != 0) {
                overlay.setPosition(0, 0);
                overlay.screenPos.setPosition(0, 0);
            }
        }
        if (display != null && !blank && display.begin()) {
            Gdx.gl.glClearColor(0, 0, 0, 1);
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
            display.end();
            blank = true;
        }
    }
}
