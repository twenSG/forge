package forge.ios;

/**
 * Works out which part of the window the game draws on, in UIKit points.
 * Plain arithmetic with no iOS types, so it can be checked on any JVM.
 */
final class PlayArea {
    /** Phones are at most 0.57 (3:5.3) wide for their height. Both iPhone Duo displays are about 0.7. */
    private static final double FOLDABLE_ASPECT = 0.6;
    /** Width / height used when the screens were built for the other orientation. */
    private static final double LOCKED_ASPECT = 0.6;

    final int x, y, width, height;

    private PlayArea(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    /** iPhone Duo reports the phone idiom on both displays, so tell it apart by the shape of the display. */
    static boolean isFoldable(boolean isPhone, double screenWidth, double screenHeight) {
        double longSide = Math.max(screenWidth, screenHeight);
        return isPhone && longSide > 0 && Math.min(screenWidth, screenHeight) / longSide > FOLDABLE_ASPECT;
    }

    /**
     * @param lockedPortrait the only orientation the current screens support, or null if they support both
     */
    static PlayArea compute(double windowWidth, double windowHeight, double top, double left, double bottom, double right,
            boolean useInsets, Boolean lockedPortrait) {
        int x = useInsets ? (int) Math.ceil(left) : 0;
        int y = useInsets ? (int) Math.ceil(top) : 0;
        int w = (int) Math.floor(windowWidth - (useInsets ? x + right : 0));
        int h = (int) Math.floor(windowHeight - (useInsets ? y + bottom : 0));

        if (lockedPortrait != null && w > 0 && h > 0 && lockedPortrait != h > w) {
            double aspect = lockedPortrait ? LOCKED_ASPECT : 1 / LOCKED_ASPECT;
            int fitW = (int) Math.min(w, h * aspect);
            int fitH = (int) Math.min(h, w / aspect);
            x += (w - fitW) / 2;
            y += (h - fitH) / 2;
            w = fitW;
            h = fitH;
        }
        return new PlayArea(x, y, Math.max(1, w), Math.max(1, h));
    }
}
