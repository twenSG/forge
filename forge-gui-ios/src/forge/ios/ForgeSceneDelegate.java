package forge.ios;

import org.robovm.apple.uikit.UIApplication;
import org.robovm.apple.uikit.UIScene;
import org.robovm.apple.uikit.UISceneConnectionOptions;
import org.robovm.apple.uikit.UISceneSession;
import org.robovm.apple.uikit.UIWindow;
import org.robovm.apple.uikit.UIWindowScene;
import org.robovm.apple.uikit.UIWindowSceneDelegateAdapter;
import org.robovm.objc.annotation.CustomClass;

/**
 * Scene life cycle for libGDX 1.14.2, whose backend only knows the app delegate. iOS 27 does not launch an app built
 * with its SDK without one, and only apps built with the 27.1 SDK fill the iPhone Duo displays.
 * <p>
 * UIKit creates this object by the name in Info.plist.xml (the constructor never runs), so it keeps no state: everything
 * is forwarded to {@link Main}. Delete it when libGDX is updated to 1.14.3, which has its own scene delegate.
 */
@CustomClass("ForgeSceneDelegate")
public class ForgeSceneDelegate extends UIWindowSceneDelegateAdapter {
    private static Main main() {
        return (Main) UIApplication.getSharedApplication().getDelegate();
    }

    @Override
    public UIWindow getWindow() {
        return ForgeIOSApplication.getWindow();
    }

    @Override
    public void setWindow(UIWindow window) {
        // the window belongs to libGDX
    }

    @Override
    public void willConnect(UIScene scene, UISceneSession session, UISceneConnectionOptions options) {
        if (scene instanceof UIWindowScene) {
            main().connectScene((UIWindowScene) scene);
        }
    }

    @Override
    public void sceneDidBecomeActive(UIScene scene) {
        main().didBecomeActive(UIApplication.getSharedApplication());
        ForgeIOSApplication.resumeDrawing();
    }

    @Override
    public void sceneWillResignActive(UIScene scene) {
        main().willResignActive(UIApplication.getSharedApplication());
    }

    @Override
    public void sceneWillEnterForeground(UIScene scene) {
        main().willEnterForeground(UIApplication.getSharedApplication());
    }
}
