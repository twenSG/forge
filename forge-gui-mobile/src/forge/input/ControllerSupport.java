package forge.input;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.controllers.Controller;
import com.badlogic.gdx.controllers.ControllerMapping;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Align;

import org.tinylog.Logger;

import forge.DualScreen;
import forge.Forge;
import forge.Graphics;
import forge.RenderSaver;
import forge.assets.FSkinFont;
import forge.card.CardZoom;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.YieldController;
import forge.gui.GuiBase;
import forge.menu.FMenuBar;
import forge.menu.FMenuTab;
import forge.screens.FScreen;
import forge.screens.match.MatchController;
import forge.screens.match.MatchScreen;
import forge.screens.match.views.VPhaseIndicator;
import forge.screens.match.views.VPlayerPanel;
import forge.screens.match.views.VPrompt;
import forge.screens.match.views.VReveal;
import forge.screens.match.views.VStack;
import forge.screens.match.views.VUnifiedPhase;
import forge.screens.match.views.VZoneDisplay;
import forge.toolbox.FButton;
import forge.toolbox.FCardPanel;
import forge.toolbox.FChoiceList;
import forge.toolbox.FContainer;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FLabel;
import forge.toolbox.FList;
import forge.toolbox.FOptionPane;
import forge.toolbox.FOverlay;
import forge.toolbox.FScrollPane;
import forge.util.Utils;

/**
 * Plays Forge with a controller, in all screens except Adventure Mode, which has its own controls.
 * A cursor goes to anything that can be tapped, and the buttons do what a finger would do there. The screens do not
 * need to know about it.
 */
public final class ControllerSupport {
    public enum Button { UP, DOWN, LEFT, RIGHT, A, B, X, Y, L1, R1, L2, R2, START, SELECT }

    private static final float STICK = 0.5f, SCROLL = 0.2f;
    private static final float REPEAT_DELAY = 0.4f, REPEAT = 0.11f, HOLD = 0.7f;
    private static final float REFRESH = 0.15f;
    private static final Color CURSOR = new Color(1f, 0.78f, 0.2f, 1f), CURSOR_EDGE = new Color(0f, 0f, 0f, 0.8f);

    /** Something that can be tapped: an object, or a row of a list. */
    private static final class Target {
        final FDisplayObject object;
        final int row; //-1 if it is not a row of a list
        final Rectangle area;
        final float x, y; //a point of it that nothing covers

        Target(final FDisplayObject object, final int row, final Rectangle area, final float x, final float y) {
            this.object = object;
            this.row = row;
            this.area = area;
            this.x = x;
            this.y = y;
        }

        boolean isSame(final Target other) {
            return other != null && object == other.object && row == other.row;
        }
    }

    private static final ZoneType[] ZONES = {ZoneType.Hand, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Flashback};
    private static ZoneType focusZone = ZoneType.Hand; //where the cursor starts

    private static final Map<Class<?>, Boolean> tappable = new HashMap<>();
    private static java.lang.reflect.Field labelCommand;

    private static Target focus;
    private static FContainer focusOwner;
    private static boolean active; //the cursor shows from the first button to the next touch
    private static int taps;
    private static Button held; //a direction, repeated while it is held
    private static float heldTime, nextRepeat, endTurnTime = -1, sinceRefresh;
    private static float scrollX, scrollY;
    private static boolean stickLeft, stickRight, stickUp, stickDown, triggerLeft, triggerRight;

    private ControllerSupport() {
    }

    public static boolean isEnabled() {
        return !Forge.isMobileAdventureMode && !GuiBase.isIOS();
    }

    public static boolean isActive() {
        return active && isEnabled();
    }

    /** The player uses the screen. */
    public static void hideCursor() {
        active = false;
        stop();
    }

    /** Everything has moved. */
    public static void resetCursor() {
        focus = null;
    }

    private static void stop() {
        held = null;
        endTurnTime = -1;
        scrollX = scrollY = 0;
    }

    //---- from the controller

    public static boolean buttonDown(final Controller controller, final int code) {
        return button(controller, code, true);
    }

    public static boolean buttonUp(final Controller controller, final int code) {
        return button(controller, code, false);
    }

    private static boolean button(final Controller controller, final int code, final boolean down) {
        if (!isEnabled()) {
            stop();
            return false;
        }
        final ControllerMapping m = controller.getMapping();
        final Button button;
        if (code == m.buttonDpadUp) { button = Button.UP; }
        else if (code == m.buttonDpadDown) { button = Button.DOWN; }
        else if (code == m.buttonDpadLeft) { button = Button.LEFT; }
        else if (code == m.buttonDpadRight) { button = Button.RIGHT; }
        else if (code == m.buttonA) { button = Button.A; }
        else if (code == m.buttonB) { button = Button.B; }
        else if (code == m.buttonX) { button = Button.X; }
        else if (code == m.buttonY) { button = Button.Y; }
        else if (code == m.buttonL1) { button = Button.L1; }
        else if (code == m.buttonR1) { button = Button.R1; }
        else if (code == m.buttonL2) { button = Button.L2; }
        else if (code == m.buttonR2) { button = Button.R2; }
        else if (code == m.buttonStart) { button = Button.START; }
        else if (code == Keys.BUTTON_SELECT || code == m.buttonBack && !GuiBase.isAndroid()) { button = Button.SELECT; }
        else { return true; }

        if (button == Button.L2 || button == Button.R2) {
            trigger(button, down);
        } else {
            run(button, down);
        }
        return true;
    }

    /** Some controllers report a trigger as a button and as an axis at the same time. */
    private static void trigger(final Button button, final boolean down) {
        final boolean left = button == Button.L2;
        if ((left ? triggerLeft : triggerRight) == down) {
            return;
        }
        if (left) {
            triggerLeft = down;
        } else {
            triggerRight = down;
        }
        run(button, down);
    }

    public static boolean axisMoved(final Controller controller, final int axis, final float value) {
        if (!isEnabled()) {
            stop();
            return false;
        }
        final ControllerMapping m = controller.getMapping();
        final int kind = getAxisKind(controller, axis, m);
        switch (kind) {
            case 0:
                stickLeft = stick(stickLeft, value < -STICK, Button.LEFT);
                stickRight = stick(stickRight, value > STICK, Button.RIGHT);
                break;
            case 1:
                stickUp = stick(stickUp, value < -STICK, Button.UP);
                stickDown = stick(stickDown, value > STICK, Button.DOWN);
                break;
            case 2:
                scrollX = Math.abs(value) > SCROLL ? value : 0;
                break;
            case 3:
                scrollY = Math.abs(value) > SCROLL ? value : 0;
                break;
            case 4:
                trigger(Button.L2, value > STICK);
                break;
            case 5:
                trigger(Button.R2, value > STICK);
                break;
            default:
                break;
        }
        Gdx.graphics.requestRendering();
        return true;
    }

    private static boolean stick(final boolean was, final boolean now, final Button button) {
        if (was != now) {
            run(button, now);
        }
        return now;
    }

    /** 0 and 1 left stick, 2 and 3 right stick, 4 and 5 left and right trigger. The order of the axes is not the same on all Android devices. */
    private static int getAxisKind(final Controller controller, final int axis, final ControllerMapping m) {
        if (GuiBase.isAndroid()) {
            try {
                final java.lang.reflect.Field field = controller.getClass().getDeclaredField("axesIds");
                field.setAccessible(true);
                switch (((int[]) field.get(controller))[axis]) { //the numbers of android.view.MotionEvent
                    case 0: return 0; //AXIS_X
                    case 1: return 1; //AXIS_Y
                    case 11: return 2; //AXIS_Z
                    case 14: return 3; //AXIS_RZ
                    case 17: case 23: return 4; //AXIS_LTRIGGER, AXIS_BRAKE
                    case 18: case 22: return 5; //AXIS_RTRIGGER, AXIS_GAS
                    default: return -1;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                //go on with the usual order
            }
        }
        if (axis == m.axisLeftX) { return 0; }
        if (axis == m.axisLeftY) { return 1; }
        if (axis == m.axisRightX) { return 2; }
        if (axis == m.axisRightY) { return 3; }
        return axis == 4 || axis == 5 ? axis : -1;
    }

    //---- what the buttons do

    public static void run(final Button button, final boolean down) {
        try {
            RenderSaver.wake();
            Gdx.graphics.requestRendering();
            if (!down) {
                if (button == held) {
                    held = null;
                }
                if (button == Button.R2) {
                    endTurnTime = -1;
                }
                return;
            }
            final boolean wasActive = active;
            active = true;
            if (button != Button.A) {
                taps = 0;
            }
            if (getTopOverlay() instanceof CardZoom zoom && useCardZoom(zoom, button)) {
                return;
            }
            switch (button) {
                case UP:
                case DOWN:
                case LEFT:
                case RIGHT:
                    held = button;
                    heldTime = 0;
                    nextRepeat = REPEAT_DELAY;
                    refresh();
                    if (wasActive) { //the first press only shows the cursor
                        move(button);
                    }
                    break;
                case A:
                    refresh();
                    if (focus != null && wasActive) {
                        taps++;
                        //in a list with one choice this also confirms it; in other lists a second press is like a double tap
                        final Target target = focus;
                        if (isSingleChoice(target)) {
                            tap(target, 1);
                        }
                        tap(target, isSingleChoice(target) || target.row >= 0 && taps > 1 ? 2 : 1);
                    }
                    break;
                case B:
                    cancel();
                    break;
                case X:
                    ok();
                    break;
                case Y:
                    refresh();
                    if (focus != null && wasActive) {
                        longPress(focus);
                    }
                    break;
                case L1:
                    switchSide();
                    break;
                case R1:
                    nextZone();
                    break;
                case L2:
                    if (isPlaying()) {
                        MatchController.instance.getGameController().undoLastAction();
                    }
                    break;
                case R2:
                    if (isPlaying()) {
                        endTurnTime = 0;
                    }
                    break;
                case START:
                    openMenu();
                    break;
                case SELECT:
                    showHelp();
                    break;
            }
            sinceRefresh = REFRESH; //look again after this
        } catch (RuntimeException e) {
            Logger.error(e, "Controller"); //not worth a crash report in the middle of a match
        }
    }

    /** The current screen, or the first one with the choice of the mode, which is no real screen. */
    private static FContainer getScreen() {
        return Forge.getCurrentScreen() != null ? Forge.getCurrentScreen() : Forge.getSplashScreen();
    }

    private static MatchScreen getMatch() {
        return Forge.getCurrentScreen() instanceof MatchScreen match ? match : null;
    }

    /** In a match, and nothing is open over it. */
    private static boolean isPlaying() {
        return getMatch() != null && getTopOverlay() == null && MatchController.instance.getGameController() != null;
    }

    private static FOverlay getTopOverlay() {
        final FOverlay overlay = FOverlay.getTopOverlay();
        return overlay != null && overlay.isVisibleOnScreen(Forge.getCurrentScreen()) ? overlay : null;
    }

    private static void ok() {
        final FOverlay overlay = getTopOverlay();
        if (overlay != null) {
            overlay.keyDown(Keys.ENTER);
        } else if (getMatch() != null) {
            getMatch().getActivePrompt().getBtnOk().trigger();
        } else {
            getScreen().keyDown(Keys.ENTER);
        }
    }

    /** The large card: left and right for the next one, up and down for its text. */
    private static boolean useCardZoom(final CardZoom zoom, final Button button) {
        switch (button) {
            case LEFT: return zoom.fling(300, 0);
            case RIGHT: return zoom.fling(-300, 0);
            case UP:
            case DOWN: return zoom.fling(0, 300);
            case A: return zoom.fling(0, -300); //play it
            case B:
            case X:
            case Y:
                CardZoom.hideZoom();
                return true;
            default: return false;
        }
    }

    private static void cancel() {
        if (closeMenus()) {
            return;
        }
        final FOverlay overlay = getTopOverlay();
        if (overlay != null) {
            overlay.keyDown(Keys.ESCAPE);
        } else if (getMatch() != null) {
            final FButton button = getMatch().getActivePrompt().getBtnCancel();
            //the same button ends the turn when there is nothing to cancel; that has its own button here
            if (!Forge.getLocalizer().getMessage("lblEndTurn").equals(button.getText())) {
                button.trigger();
            }
        } else {
            getScreen().keyDown(Keys.ESCAPE);
        }
    }

    private static void endTurn() {
        if (isPlaying()) {
            final FButton button = getMatch().getActivePrompt().getBtnCancel();
            if (Forge.getLocalizer().getMessage("lblEndTurn").equals(button.getText())) {
                button.trigger();
            } else {
                YieldController.endTurn(MatchController.instance.getGameController(), MatchController.instance.getCurrentPlayer());
            }
        }
    }

    /** The stack stays open, it is no menu. */
    private static boolean isMenuOpen(final FMenuBar bar) {
        return bar != null && bar.isShowingMenuExcept(getMatch() == null ? null : getMatch().getStack());
    }

    private static boolean closeMenus() {
        final FMenuBar bar = getMenuBar();
        if (getTopOverlay() == null && isMenuOpen(bar)) {
            for (final FDisplayObject child : getChildren(bar)) {
                if (child instanceof FMenuTab tab && !(tab.getDropDown() instanceof VStack)) {
                    tab.hideDropDown();
                }
            }
            return true;
        }
        //a list that is open under a box
        for (final FDisplayObject child : getChildren(getContainer())) {
            if (child instanceof forge.menu.FDropDown dropDown && dropDown.isVisible() && !(dropDown instanceof VStack)) {
                dropDown.hide();
                return true;
            }
        }
        return false;
    }

    private static FMenuBar getMenuBar() {
        return getScreen() instanceof FScreen screen && screen.getHeader() instanceof FMenuBar bar ? bar : null;
    }

    private static void openMenu() {
        if (getTopOverlay() != null || closeMenus()) {
            return;
        }
        if (!(getScreen() instanceof FScreen screen)) {
            return;
        }
        final FMenuBar bar = getMenuBar();
        if (bar != null) {
            for (final FDisplayObject child : getChildren(bar)) {
                if (child instanceof FMenuTab tab && !(tab.getDropDown() instanceof VReveal)) {
                    tab.showDropDown();
                    focus = null;
                    return;
                }
            }
        }
        screen.showMenu();
        focus = null;
    }

    private static void switchSide() {
        refresh();
        final MatchScreen match = getMatch();
        if (match == null || focus == null || getTopOverlay() != null) {
            return;
        }
        final VPlayerPanel mine = match.getBottomPlayerPanel();
        final boolean toMine = !isIn(focus, mine);
        Target best = null;
        for (final Target t : findTargets()) {
            if (isIn(t, mine) == toMine && t.object instanceof FCardPanel) {
                if (best == null || Math.abs(t.x - focus.x) < Math.abs(best.x - focus.x)) {
                    best = t;
                }
            }
        }
        if (best == null) { //no cards there: the player
            for (final Target t : findTargets()) {
                if (isIn(t, mine) == toMine) {
                    best = t;
                    break;
                }
            }
        }
        if (best != null) {
            focus = best;
        }
    }

    private static boolean isIn(final Target target, final FDisplayObject area) {
        return area.screenPos.contains(target.x, target.y);
    }

    private static void nextZone() {
        if (!isPlaying()) {
            return;
        }
        //the hand, and the other zones of the player that have cards
        final VPlayerPanel mine = getMatch().getBottomPlayerPanel();
        final VPlayerPanel.InfoTab tab = mine.getSelectedTab();
        final ZoneType now = tab != null && tab.getDisplayArea() instanceof VZoneDisplay display ? display.getZoneType() : null;
        final int start = java.util.Arrays.asList(ZONES).indexOf(now);
        for (int i = 1; i <= ZONES.length; i++) {
            final ZoneType zone = ZONES[(start + i) % ZONES.length];
            if (zone == ZoneType.Hand || mine.getPlayer().getZoneSize(zone) > 0) {
                if (zone != now) {
                    mine.setSelectedZone(zone);
                    focus = null;
                    focusZone = zone;
                }
                return;
            }
        }
    }

    private static void showHelp() {
        if (getTopOverlay() == null) {
            final String help = Forge.getLocalizer().getMessageorUseDefault("lblControllerHelp",
                    "D-pad: move\nA: select or play\nB: cancel or back\nX: OK\nY: show the card\nLT: undo\nRT (hold): end turn\nLB: other side\nRB: next zone\nRight stick: scroll\nStart: menu");
            final String title = Forge.getLocalizer().getMessageorUseDefault("lblController", "Controller");
            if (DualScreen.isAvailable()) {
                FOptionPane.showOptionDialog(help, title, null, com.google.common.collect.ImmutableList.of(Forge.getLocalizer().getMessage("lblOK"),
                        Forge.getLocalizer().getMessageorUseDefault("lblSwapScreens", "Swap screens")), 0, result -> {
                            if (result != null && result == 1) {
                                DualScreen.swap();
                            }
                        });
            } else {
                FOptionPane.showMessageDialog(help, title);
            }
        }
    }

    //---- a finger at the cursor

    private static List<FDisplayObject> getListeners(final float x, final float y) {
        final List<FDisplayObject> listeners = new ArrayList<>();
        for (final FOverlay overlay : FOverlay.getOverlaysTopDown()) {
            if (overlay.isVisibleOnScreen(Forge.getCurrentScreen())) {
                overlay.buildTouchListeners(x, y, listeners);
                if (overlay.preventInputBehindOverlay()) {
                    return listeners;
                }
            }
        }
        getScreen().buildTouchListeners(x, y, listeners);
        return listeners;
    }

    private static void tap(final Target target, final int count) {
        final List<FDisplayObject> listeners = getListeners(target.x, target.y);
        for (final FDisplayObject o : listeners) {
            if (o.press(o.screenToLocalX(target.x), o.screenToLocalY(target.y))) {
                break;
            }
        }
        for (final FDisplayObject o : listeners) {
            if (o.release(o.screenToLocalX(target.x), o.screenToLocalY(target.y))) {
                break;
            }
        }
        for (final FDisplayObject o : listeners) {
            if (o.tap(o.screenToLocalX(target.x), o.screenToLocalY(target.y), count)) {
                break;
            }
        }
    }

    private static void longPress(final Target target) {
        for (final FDisplayObject o : getListeners(target.x, target.y)) {
            if (o.longPress(o.screenToLocalX(target.x), o.screenToLocalY(target.y))) {
                return;
            }
        }
    }

    private static boolean pan(final float x, final float y, final float dx, final float dy) {
        final boolean vertical = Math.abs(dy) >= Math.abs(dx);
        for (final FDisplayObject o : getListeners(x, y)) {
            if (o instanceof FScrollPane pane) {
                final float left = pane.getScrollLeft(), top = pane.getScrollTop();
                if (vertical) {
                    pane.setScrollTop(top - dy);
                } else {
                    pane.setScrollLeft(left - dx);
                }
                if (left != pane.getScrollLeft() || top != pane.getScrollTop()) {
                    return true;
                }
            }
        }
        return false;
    }

    //---- the cursor

    private static FContainer getContainer() {
        final FOverlay overlay = getTopOverlay();
        return overlay != null ? overlay : getScreen();
    }

    private static boolean isSingleChoice(final Target target) {
        return target.row >= 0 && target.object instanceof FChoiceList<?> list && list.getMaxChoices() == 1;
    }

    /** Is there something that listens to a tap? */
    private static boolean isTappable(final FDisplayObject o) {
        if (o instanceof FLabel) {
            try {
                if (labelCommand == null) {
                    labelCommand = FLabel.class.getDeclaredField("command");
                    labelCommand.setAccessible(true);
                }
                if (labelCommand.get(o) == null && !(o instanceof forge.toolbox.FCheckBox)) {
                    return false;
                }
            } catch (ReflectiveOperationException e) {
                return true;
            }
        }
        return tappable.computeIfAbsent(o.getClass(), c -> {
            if (c.getName().endsWith("$Backdrop") || c.getName().endsWith("$MessageLabel")) {
                return false;
            }
            try {
                return c.getMethod("tap", float.class, float.class, int.class).getDeclaringClass() != FDisplayObject.class;
            } catch (NoSuchMethodException e) {
                return false;
            }
        });
    }

    private static List<Target> findTargets() {
        final List<Target> targets = new ArrayList<>();
        final FContainer container = getContainer();
        final MatchScreen match = container instanceof MatchScreen m ? m : null;
        final FMenuBar bar = match == null ? null : getMenuBar();
        collect(container, match, isMenuOpen(bar) ? bar : null, targets);
        if (container instanceof FScreen screen && Forge.isLandscapeMode() && screen.getLandscapeBackdropScreen() != null
                && screen.getLandscapeBackdropScreen() != screen) {
            collect(screen.getLandscapeBackdropScreen(), null, null, targets); //the menu at the side
        }
        return targets;
    }

    /** A copy, because the game changes the zones while the player moves the cursor. */
    private static List<FDisplayObject> getChildren(final FContainer in) {
        final List<FDisplayObject> children = new ArrayList<>();
        try {
            for (int i = 0; i < in.getChildCount(); i++) {
                final FDisplayObject child = in.getChildAt(i);
                if (child != null) {
                    children.add(child);
                }
            }
        } catch (IndexOutOfBoundsException e) {
            //one was just removed
        }
        return children;
    }

    private static void collect(final FContainer in, final MatchScreen match, final FMenuBar openBar, final List<Target> targets) {
        for (final FDisplayObject o : getChildren(in)) {
            if (!o.isVisible() || !o.isEnabled() || o.screenPos.width <= 0 || o.screenPos.height <= 0) {
                continue;
            }
            if (match != null && (o instanceof VPrompt || o instanceof VPhaseIndicator || o instanceof FMenuBar && o != openBar
                    || o instanceof VPlayerPanel.InfoTab || o instanceof VUnifiedPhase)) {
                continue; //these have their own buttons
            }
            if (o instanceof FList<?> list) {
                collectRows(list, targets);
            } else if (o instanceof FContainer c) {
                collect(c, match, openBar, targets);
            } else if (isTappable(o)) {
                add(o, -1, new Rectangle(o.screenPos), targets);
            }
        }
    }

    private static void collectRows(final FList<?> list, final List<Target> targets) {
        final float size = list.getListItemRenderer().getItemHeight();
        final boolean horizontal = list.getListItemRenderer().layoutHorizontal();
        final Rectangle all = list.screenPos;
        for (int i = Math.max(0, list.getIndexAtPoint(0, 0)); i < list.getCount(); i++) {
            final float start = list.getItemStartPosition(i);
            if (start >= list.getVisibleSize()) {
                break;
            }
            final Rectangle row = horizontal ? new Rectangle(all.x + start, all.y, size, all.height)
                    : new Rectangle(all.x, all.y + start, all.width, size);
            final float x1 = Math.max(row.x, all.x), x2 = Math.min(row.x + row.width, all.x + all.width);
            final float y1 = Math.max(row.y, all.y), y2 = Math.min(row.y + row.height, all.y + all.height);
            if (horizontal ? x2 - x1 >= size / 2 : y2 - y1 >= size / 2) { //most of the row shows
                add(list, i, new Rectangle(x1, y1, x2 - x1, y2 - y1), targets);
            }
        }
    }

    private static final float[] POINTS = {0.5f, 0.12f, 0.88f};

    private static void add(final FDisplayObject o, final int row, final Rectangle area, final List<Target> targets) {
        for (final float px : POINTS) {
            for (final float py : POINTS) {
                final float x = area.x + area.width * px, y = area.y + area.height * py;
                if (x < 0 || y < 0) {
                    continue;
                }
                for (final FDisplayObject listener : getListeners(x, y)) {
                    if (listener == o) {
                        targets.add(new Target(o, row, area, x, y));
                        return;
                    }
                    if (!(listener instanceof FContainer) && (isTappable(listener) || listener.getClass().getName().endsWith("$Backdrop"))) {
                        break; //covered here
                    }
                }
            }
        }
    }

    /** Finds the target of the cursor again, or the best other one if it is gone. */
    private static void refresh() {
        sinceRefresh = 0;
        final List<Target> targets = findTargets();
        final FContainer owner = getContainer();
        if (owner != focusOwner) {
            focusOwner = owner;
            focus = null;
        }
        final Target old = focus;
        focus = null;
        if (old != null) {
            for (final Target t : targets) {
                if (t.isSame(old)) {
                    focus = t;
                    return;
                }
            }
            taps = 0;
            for (final Target t : targets) {
                if (focus == null || distance(t, old) < distance(focus, old)) {
                    focus = t;
                }
            }
            return;
        }
        if (targets.isEmpty()) {
            return;
        }
        if (owner instanceof MatchScreen match) {
            final forge.menu.FMenuBar bar = getMenuBar();
            final boolean menu = isMenuOpen(bar);
            for (final Target t : targets) { //the first card of the player, or the first line of a menu
                if (menu ? t.object instanceof forge.menu.FMenuItem
                        : t.object instanceof FCardPanel && isIn(t, match.getBottomPlayerPanel())) {
                    focus = t;
                    if (menu || focusZone == ((FCardPanel) t.object).getCard().getZone()) {
                        return;
                    }
                }
            }
        }
        if (owner instanceof FOverlay) { //the choice that is selected, or else the first one
            for (final Target t : targets) {
                if (t.row >= 0 && (focus == null || t.object instanceof FChoiceList<?> list && list.getSelectedIndex() == t.row)) {
                    focus = t;
                }
            }
        }
        if (focus == null) {
            focus = targets.get(0);
        }
    }

    private static float distance(final Target a, final Target b) {
        return Math.abs(a.x - b.x) + Math.abs(a.y - b.y);
    }

    private static void move(final Button direction) {
        if (focus == null) {
            return;
        }
        Target best = findNext(direction);
        if (best == null) { //scroll, and look again
            final float step = Math.min(focus.area.height, Utils.AVG_FINGER_HEIGHT * 2);
            final float stepX = Math.min(focus.area.width, Utils.AVG_FINGER_WIDTH * 2);
            pan(focus.x, focus.y, direction == Button.LEFT ? stepX : direction == Button.RIGHT ? -stepX : 0,
                    direction == Button.UP ? step : direction == Button.DOWN ? -step : 0);
            if (focus.row >= 0) { //the positions of rows are known at once
                final Target old = focus;
                best = findNext(direction);
                if (best == null) {
                    focus = old;
                }
            }
        }
        if (best != null) {
            focus = best;
            if (focus.object instanceof FList<?> list && focus.row >= 0) {
                list.scrollIntoView(focus.row);
                if (isSingleChoice(focus)) {
                    ((FChoiceList<?>) list).setSelectedIndex(focus.row);
                }
            }
        }
    }

    private static Target findNext(final Button direction) {
        final boolean horizontal = direction == Button.LEFT || direction == Button.RIGHT;
        final int sign = direction == Button.LEFT || direction == Button.UP ? -1 : 1;
        final float fx = focus.area.x + focus.area.width / 2, fy = focus.area.y + focus.area.height / 2;
        Target best = null;
        float bestScore = Float.MAX_VALUE;
        for (final Target t : findTargets()) {
            if (t.isSame(focus)) {
                continue;
            }
            final float dx = t.area.x + t.area.width / 2 - fx, dy = t.area.y + t.area.height / 2 - fy;
            final float along = (horizontal ? dx : dy) * sign;
            if (along <= 2) {
                continue;
            }
            //how far it is to the side, if it is not in line with the cursor
            final float aside = horizontal
                    ? gap(t.area.y, t.area.height, focus.area.y, focus.area.height)
                    : gap(t.area.x, t.area.width, focus.area.x, focus.area.width);
            final float middle = Math.abs(horizontal ? dy : dx);
            if (aside > along) {
                continue;
            }
            final float score = along + aside * 3 + middle * 0.3f;
            if (score < bestScore) {
                bestScore = score;
                best = t;
            }
        }
        return best;
    }

    private static float gap(final float a, final float aSize, final float b, final float bSize) {
        return Math.max(0, Math.max(a - (b + bSize), b - (a + aSize)));
    }

    /** Each frame. */
    public static void update() {
        if (!isActive()) {
            return;
        }
        try {
            advance();
        } catch (RuntimeException e) { //the match changes on another thread; look again in the next frame
            Logger.error(e, "Controller");
            sinceRefresh = 0;
        }
    }

    private static void advance() {
        final float dt = Math.min(Gdx.graphics.getDeltaTime(), 0.1f);
        final boolean busy = held != null || endTurnTime >= 0 || scrollX != 0 || scrollY != 0;
        if (held != null) {
            heldTime += dt;
            if (heldTime >= nextRepeat) {
                nextRepeat += REPEAT;
                refresh();
                move(held);
            }
        }
        if (scrollX != 0 || scrollY != 0) {
            final float speed = Utils.AVG_FINGER_HEIGHT * 14 * dt;
            final float x = focus == null ? Forge.getScreenWidth() / 2f : focus.x, y = focus == null ? Forge.getScreenHeight() / 2f : focus.y;
            if (Math.abs(scrollX) > Math.abs(scrollY)) {
                pan(x, y, -scrollX * speed, 0);
            } else {
                pan(x, y, 0, -scrollY * speed);
            }
        }
        sinceRefresh += dt;
        if (sinceRefresh >= REFRESH) {
            refresh();
        }
        if (endTurnTime >= 0) {
            endTurnTime += dt;
            if (endTurnTime >= HOLD) {
                endTurnTime = -1;
                endTurn();
            }
        }
        if (busy) {
            Gdx.graphics.requestRendering();
        }
    }

    /** Above everything else, on each screen of the device. */
    public static void draw(final Graphics g) {
        if (!isActive()) {
            return;
        }
        drawPreview(g);
        if (focus != null) {
            final Rectangle r = new Rectangle(focus.row >= 0 ? focus.area : focus.object.screenPos);
            if (focus.object instanceof FCardPanel panel && !panel.isTapped() && panel.getCard() != null && panel.getCard().getZone() == ZoneType.Battlefield) {
                r.width = r.height / FCardPanel.ASPECT_RATIO; //the rest is room to turn it
            }
            final float line = Math.max(2, Utils.scale(2));
            g.drawRect(line * 2, CURSOR_EDGE, r.x, r.y, r.width, r.height);
            g.drawRect(line, CURSOR, r.x, r.y, r.width, r.height);
        }
        if (endTurnTime >= 0) {
            drawEndTurn(g, Math.min(1, endTurnTime / HOLD));
        }
    }

    /** The card at the cursor, large, on the other side of the screen. */
    private static void drawPreview(final Graphics g) {
        if (focus == null || getMatch() == null || getTopOverlay() != null || !(focus.object instanceof FCardPanel panel) || panel.getCard() == null) {
            return;
        }
        final Rectangle screen = DualScreen.getUpper();
        final boolean dual = DualScreen.isActive(getMatch());
        final float h = screen.height * 0.6f, w = h / FCardPanel.ASPECT_RATIO;
        final float margin = Utils.scale(6);
        final boolean below = focus.y > screen.y + screen.height; //on the other screen of the device
        final float inset = getMatch().getBottomPlayerPanel().getAvatar().getWidth() * 1.6f; //the counts at the sides stay free
        final float x = !below && focus.x > screen.width / 2 ? screen.x + inset + margin : screen.x + screen.width - w - inset - margin;
        final float y = dual ? margin : Math.min(margin + screen.height * 0.08f, screen.height - h);
        forge.card.CardRenderer.drawCard(g, panel.getCard(), x, y, w, h, forge.card.CardRenderer.CardStackPosition.Top, false, false, true);
    }

    private static void drawEndTurn(final Graphics g, final float part) {
        final float w = Utils.scale(180), h = Utils.scale(36);
        final float x = (Forge.getScreenWidth() - w) / 2, y = Forge.getScreenHeight() * 0.4f;
        g.fillRect(CURSOR_EDGE, x, y, w, h);
        g.fillRect(new Color(0.75f, 0.5f, 0.05f, 1f), x, y, w * part, h);
        g.drawText(Forge.getLocalizer().getMessage("lblEndTurn"), FSkinFont.get(16), Color.WHITE, x, y, w, h, false, Align.center, true);
    }
}
