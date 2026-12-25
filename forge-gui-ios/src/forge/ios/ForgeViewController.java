package forge.ios;

import org.robovm.apple.coregraphics.CGRect;
import org.robovm.apple.glkit.GLKViewController;
import org.robovm.apple.uikit.UIColor;
import org.robovm.apple.uikit.UIInterfaceOrientation;
import org.robovm.apple.uikit.UIInterfaceOrientationMask;
import org.robovm.apple.uikit.UIViewController;

/** Root view controller: a black background with the game view on the {@link PlayArea}. */
final class ForgeViewController extends UIViewController {
    private GLKViewController game; // null until libGDX has started
    private double scale;

    @Override
    public void viewDidLoad() {
        super.viewDidLoad();
        getView().setBackgroundColor(UIColor.black());
    }

    void attachGame(GLKViewController game, double scale) {
        this.game = game;
        this.scale = scale;
        addChildViewController(game);
        getView().addSubview(game.getView());
        game.didMoveToParentViewController(this);
        getView().setNeedsLayout();
        getView().layoutIfNeeded();
        resumeDrawing();
    }

    /** Harmless while the loop runs, and libGDX stops it again if it draws on request only. */
    void resumeDrawing() {
        if (game != null) {
            game.setPaused(false);
        }
    }

    @Override
    public void viewDidAppear(boolean animated) {
        super.viewDidAppear(animated);
        resumeDrawing();
    }

    void orientationLockChanged() {
        if (ForgeIOSApplication.canUpdateOrientations()) {
            setNeedsUpdateOfSupportedInterfaceOrientations();
        }
        getView().setNeedsLayout();
    }

    @Override
    public void viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews();
        if (game == null) {
            return;
        }
        PlayArea area = ForgeIOSApplication.computePlayArea();
        game.getView().setContentScaleFactor(scale);
        game.getView().setFrame(new CGRect(area.x, area.y, area.width, area.height));
    }

    // the insets can change with the size of the window staying the same
    @Override
    public void viewSafeAreaInsetsDidChange() {
        super.viewSafeAreaInsetsDidChange();
        getView().setNeedsLayout();
    }

    @Override
    public UIInterfaceOrientationMask getSupportedInterfaceOrientations() {
        Boolean portrait = ForgeIOSApplication.getLockedPortrait();
        if (portrait == null) {
            return game == null ? super.getSupportedInterfaceOrientations() : game.getSupportedInterfaceOrientations();
        }
        long mask = portrait
                ? 1L << UIInterfaceOrientation.Portrait.value()
                : 1L << UIInterfaceOrientation.LandscapeLeft.value() | 1L << UIInterfaceOrientation.LandscapeRight.value();
        return new UIInterfaceOrientationMask(mask);
    }

    @Override
    public UIViewController getChildViewControllerForStatusBarHidden() {
        return game;
    }

    @Override
    public UIViewController getChildViewControllerForHomeIndicatorAutoHidden() {
        return game;
    }

    @Override
    public UIViewController getChildViewControllerForScreenEdgesDeferringSystemGestures() {
        return game;
    }
}
