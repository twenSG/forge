package forge.ios;

import org.robovm.apple.coregraphics.CGRect;
import org.robovm.apple.foundation.Foundation;
import org.robovm.apple.glkit.GLKViewController;
import org.robovm.apple.uikit.UIDevice;
import org.robovm.apple.uikit.UIEdgeInsets;
import org.robovm.apple.uikit.UIScreen;
import org.robovm.apple.uikit.UIUserInterfaceIdiom;
import org.robovm.apple.uikit.UIWindow;
import org.robovm.apple.uikit.UIWindowScene;

import com.badlogic.gdx.ApplicationListener;
import com.badlogic.gdx.backends.iosrobovm.IOSApplication;
import com.badlogic.gdx.backends.iosrobovm.IOSApplicationConfiguration;
import com.badlogic.gdx.backends.iosrobovm.IOSGraphics;
import com.badlogic.gdx.backends.iosrobovm.IOSInput;
import com.badlogic.gdx.backends.iosrobovm.IOSScreenBounds;
import com.badlogic.gdx.backends.iosrobovm.IOSUIViewController;

import forge.RenderSaver;

/** libGDX application that lives in a window scene and draws on a {@link PlayArea} instead of the whole window. */
final class ForgeIOSApplication extends IOSApplication {
    /** Points per inch on iPhone Duo: 460 ppi at 3x outside, 430 ppi at 2.8x inside. */
    private static final double DUO_POINTS_PER_INCH = 153.3;

    private static UIWindowScene scene;
    private static UIWindow window;
    private static Boolean lockedPortrait;
    private static ForgeViewController container;

    /**
     * Pixels per point, fixed at launch like in libGDX: it also converts touches with the launch value, while the two
     * iPhone Duo displays differ (3x and 2.8x).
     */
    private double scale;

    private static final int IDLE_FRAMES = 10;
    private final IOSApplicationConfiguration gameConfig;
    private IOSInput gameInput;

    ForgeIOSApplication(ApplicationListener listener, IOSApplicationConfiguration config) {
        super(listener, config);
        gameConfig = config;
    }

    static UIWindow getWindow() {
        return window;
    }

    static Boolean getLockedPortrait() {
        return lockedPortrait;
    }

    /** iOS can drop the scene of a suspended app and connect a new one: the running game then moves to it. */
    static void setScene(UIWindowScene newScene) {
        scene = newScene;
        if (window == null) {
            window = new UIWindow(scene);
            container = new ForgeViewController();
            window.setRootViewController(container);
        } else {
            window.setWindowScene(scene);
        }
        window.makeKeyAndVisible();
        window.layoutIfNeeded(); // the safe area is known after this
    }

    static void resumeDrawing() {
        if (container != null) {
            container.resumeDrawing();
        }
    }

    static void setLockedPortrait(Boolean portrait) {
        lockedPortrait = portrait;
        if (container != null) {
            container.orientationLockChanged();
        }
    }

    /** Puts the game view inside a black view that keeps it clear of the camera, the status area and the corners. */
    void showGame() {
        getUIWindow().setRootViewController(null);
        container.attachGame((GLKViewController) getUIViewController(), scale);
    }

    static PlayArea computePlayArea() {
        CGRect screen = scene.getScreen().getBounds();
        boolean isPhone = UIDevice.getCurrentDevice().getUserInterfaceIdiom() == UIUserInterfaceIdiom.Phone;
        CGRect bounds = window.getBounds();
        UIEdgeInsets insets = window.getSafeAreaInsets();
        return PlayArea.compute(bounds.getWidth(), bounds.getHeight(),
                insets.getTop(), insets.getLeft(), insets.getBottom(), insets.getRight(),
                PlayArea.isFoldable(isPhone, screen.getWidth(), screen.getHeight()), lockedPortrait);
    }

    // The first hook after libGDX has made its own window, which belongs to no scene. It stays hidden: a game view that
    // appears in one visible window and then moves to another one is left with its drawing loop stopped.
    @Override
    protected IOSInput createInput() {
        scale = UIScreen.getMainScreen().getNativeScale();
        getUIWindow().setHidden(true);
        window.makeKeyAndVisible();
        gameInput = super.createInput();
        return gameInput;
    }

    /** Draws less while nothing moves. The loop is not paused: only its speed changes, and that on the main thread. */
    @Override
    protected IOSGraphics createGraphics() {
        final IOSGraphics graphics = new IOSGraphics(this, gameConfig, gameInput, gameConfig.useGL30) {
            @Override
            public void requestRendering() {
                super.requestRendering();
                RenderSaver.wake();
            }

            // otherwise libGDX pauses the loop, and the picture can stay frozen until the next touch
            @Override
            public void setContinuousRendering(boolean continuous) {
                RenderSaver.wake();
            }
        };
        RenderSaver.enable(idle -> {
            if (getUIViewController() instanceof GLKViewController view) {
                view.setPreferredFramesPerSecond(idle ? IDLE_FRAMES : gameConfig.preferredFramesPerSecond);
            }
        });
        return graphics;
    }

    @Override
    protected IOSUIViewController createUIViewController(IOSGraphics graphics) {
        return new GameViewController(this, graphics, scale);
    }

    @Override
    protected IOSScreenBounds computeBounds() {
        PlayArea area = computePlayArea();
        return new IOSScreenBounds(0, 0, area.width, area.height,
                (int) Math.round(area.width * scale), (int) Math.round(area.height * scale));
    }

    // touches are measured from here; libGDX would cache the bounds of the whole window
    @Override
    public IOSScreenBounds getScreenBounds() {
        return computeBounds();
    }

    @Override
    protected int guessUnknownPpi() {
        CGRect screen = scene.getScreen().getBounds();
        if (PlayArea.isFoldable(true, screen.getWidth(), screen.getHeight())
                && UIDevice.getCurrentDevice().getUserInterfaceIdiom() == UIUserInterfaceIdiom.Phone) {
            return (int) Math.round(DUO_POINTS_PER_INCH * scale);
        }
        return super.guessUnknownPpi();
    }

    /** Keeps the launch scale: libGDX sets the scale of the current display each time the view appears. */
    private static final class GameViewController extends IOSUIViewController {
        private final double scale;

        GameViewController(IOSApplication app, IOSGraphics graphics, double scale) {
            super(app, graphics);
            this.scale = scale;
        }

        @Override
        public void viewDidAppear(boolean animated) {
            super.viewDidAppear(animated);
            getView().setContentScaleFactor(scale);
        }
    }

    static boolean canUpdateOrientations() {
        return Foundation.getMajorSystemVersion() >= 16;
    }
}
