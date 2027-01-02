import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;

import forge.Forge;
import forge.deck.Deck;
import forge.deck.DeckType;
import forge.deck.FDeckChooser;
import forge.game.Game;
import forge.game.GameType;
import forge.game.player.Player;
import forge.gamemodes.tournament.MetaTournament;
import forge.input.ControllerSupport;
import forge.localinstance.properties.ForgeConstants;
import forge.model.FModel;
import forge.screens.home.HomeScreen;
import forge.screens.home.NewGameMenu.NewGameScreen;
import forge.screens.match.MatchController;
import forge.screens.match.MatchScreen;
import forge.screens.match.winlose.ViewWinLose;
import forge.screens.tournament.MetaTournamentScreen;
import forge.screens.tournament.MetaTrophyScreen;
import forge.toolbox.FButton;
import forge.toolbox.FChoiceList;
import forge.toolbox.FContainer;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FOverlay;

/** Goes through the tournament mode and the meta decks in the real app, takes pictures, and ends with an error if a step fails. */
public class UiSmokeTest {
    private static int shot;
    private static File dir;

    public static void main(final String[] args) throws Exception {
        dir = new File(args[0]);
        if (Boolean.getBoolean("restart")) {
            System.setProperty("java.specification.version", "0.9"); //as on the iPhone, for XStream
        }
        dir.mkdirs();
        final Thread t = new Thread(() -> {
            int code = 0;
            try {
                System.setProperty("results.turns", "0"); //also matches that are left at once
                profileStart();
                saver();
                if (Boolean.getBoolean("thor")) {
                    thor();
                } else if (Boolean.getBoolean("restart")) {
                    shot = 90;
                    restart();
                } else {
                    run();
                }
                System.out.println("SMOKE TEST PASSED");
            } catch (Throwable e) {
                System.out.println("SMOKE TEST FAILED");
                e.printStackTrace();
                try { picture("failed"); } catch (Throwable ignored) { }
                code = 1;
            }
            Runtime.getRuntime().halt(code);
        }, "Game smoke test");
        t.setDaemon(true);
        t.start();
        forge.app.Main.main(java.util.Arrays.copyOfRange(args, 1, args.length));
    }

    /** As on the iPhone: 10 frames a second while nothing moves, plus those that something asks for. */
    private static void saver() throws Exception {
        while (Gdx.app == null || Gdx.graphics == null || Gdx.gl == null) {
            Thread.sleep(50);
        }
        ui(() -> {
            forge.RenderSaver.enable(idle -> Gdx.graphics.setContinuousRendering(!idle));
            return null;
        });
        final Thread pulse = new Thread(() -> {
            while (true) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                if (forge.RenderSaver.isIdle()) { Gdx.graphics.requestRendering(); }
            }
        });
        pulse.setDaemon(true);
        pulse.start();
    }

    private static void measure(final String what) throws Exception {
        Thread.sleep(2500);
        final long before = Gdx.graphics.getFrameId();
        Thread.sleep(4000);
        final long frames = (Gdx.graphics.getFrameId() - before) / 4;
        if (frames < 5) { //what keeps the drawing thread?
            for (final java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                if (e.getKey().getName().equals("main") || e.getKey().getName().startsWith("Game")) {
                    System.out.println("STUCK " + e.getKey().getName() + " " + e.getKey().getState());
                    for (int i = 0; i < Math.min(25, e.getValue().length); i++) { System.out.println("STUCK   " + e.getValue()[i]); }
                }
            }
        }
        System.out.println("FRAMES " + what + ": " + (Gdx.graphics.getFrameId() - before) / 4 + " per second, resting " + forge.RenderSaver.isIdle());
        if (frames < 5) {
            throw new AssertionError("The picture is frozen: " + what);
        }
    }

    /** Where the time goes while the app starts: the calls that the loading thread and the drawing thread are in. */
    private static void profileStart() {
        final long start = System.currentTimeMillis();
        final java.util.Map<String, Integer> calls = new java.util.TreeMap<>();
        final Thread sampler = new Thread(() -> {
            try {
                while (FModelLoaded == 0) {
                    for (final java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                        final StackTraceElement[] at = e.getValue();
                        for (int i = 1; i < at.length; i++) {
                            final String name = at[i].getClassName() + "." + at[i].getMethodName();
                            if (name.equals("forge.model.FModel.initialize") || name.startsWith("forge.Forge.lambda$create") || name.contains("Forge.lambda$afterDbLoaded")
                                    || name.equals("forge.model.FModel.loadDynamicGamedata") || name.equals("forge.StaticData.<init>")) {
                                calls.merge((name.substring(name.lastIndexOf('.', name.lastIndexOf('.') - 1) + 1)) + ":" + at[i].getLineNumber() + " > " + at[i - 1].getMethodName(), 1, Integer::sum);
                                break;
                            }
                        }
                    }
                    Thread.sleep(20);
                }
                System.out.println("TURN start took " + (System.currentTimeMillis() - start) + " ms");
                calls.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(25).forEach(c -> System.out.println("TURN start " + c.getValue() * 20 + " ms " + c.getKey()));
            } catch (InterruptedException e) { }
        });
        sampler.setDaemon(true);
        sampler.start();
    }

    private static volatile int FModelLoaded;

    private interface Step { Object run() throws Exception; }

    @SuppressWarnings("unchecked")
    private static <T> T ui(final Step step) throws Exception {
        final FutureTask<Object> task = new FutureTask<>(step::run);
        Gdx.app.postRunnable(task);
        return (T) task.get();
    }

    private static boolean started() {
        return Forge.getCurrentScreen() != null;
    }

    private static void waitFor(final String what, final int seconds, final BooleanSupplier condition) throws Exception {
        final long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            try {
                //on the UI thread, and not before the app has made its first screen
                if (Gdx.app != null && Gdx.graphics != null && Gdx.gl != null && started()
                        && UiSmokeTest.<Boolean>ui(condition::getAsBoolean)) {
                    if (what.equals("home screen")) {
                        System.out.println("TURN home screen " + java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime() + " ms after the start");
                        FModelLoaded = 1;
                    }
                    Thread.sleep(1200); //let animations end
                    System.out.println("STEP " + what);
                    return;
                }
            } catch (java.util.concurrent.ExecutionException e) {
                //not ready
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Timeout: " + what + ", screen " + Forge.getCurrentScreen() + ", overlay " + FOverlay.getTopOverlay());
    }


    private static void picture(final String name) throws Exception {
        FModelLoaded = 1;
        if (!name.equals("failed") && String.valueOf(Forge.getCurrentScreen()).contains("Bug")) {
            throw new AssertionError("The app reports a crash");
        }
        final FileHandle file = new FileHandle(new File(dir, String.format("%02d-%s.png", ++shot, name)));
        ui(() -> {
            final Pixmap p = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
            PixmapIO.writePNG(file, p, 6, true);
            p.dispose();
            return null;
        });
    }

    private static <T extends FDisplayObject> T find(final FDisplayObject in, final Class<T> type, final String text) {
        if (type.isInstance(in) && (text == null || in instanceof FButton b && text.equals(b.getText()))) {
            return type.cast(in);
        }
        if (in instanceof FContainer c) {
            for (final FDisplayObject child : c.getChildren()) {
                final T found = find(child, type, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void press(final String text) throws Exception {
        ui(() -> {
            final FButton b = find(FOverlay.getTopOverlay(), FButton.class, text);
            if (b == null || !b.isEnabled()) {
                throw new AssertionError("No button " + text + " in " + FOverlay.getTopOverlay());
            }
            b.trigger();
            return null;
        });
        Thread.sleep(1500);
    }

    /** Such as the cards that the AI cannot play well. The coin closes itself. */
    private static void closeMessages() throws Exception {
        for (int i = 0; i < 40; i++) {
            final boolean open = ui(() -> FOverlay.getTopOverlay() != null), coin = ui(() -> FOverlay.getTopOverlay() instanceof forge.screens.match.CoinFlipOverlay);
            if (!open) { return; }
            if (coin) {
                Thread.sleep(500);
            } else {
                press("OK");
            }
        }
    }

    private static void choose(final String what, final int index) throws Exception {
        waitFor("choice of " + what, 60, () -> FOverlay.getTopOverlay() != null && find(FOverlay.getTopOverlay(), FChoiceList.class, null) != null);
        ui(() -> {
            find(FOverlay.getTopOverlay(), FChoiceList.class, null).setSelectedIndex(index);
            return null;
        });
        picture("choose-" + what);
        press("OK");
    }

    private static void start() throws Exception {
        ui(() -> {
            final java.lang.reflect.Method m = MetaTournamentScreen.class.getDeclaredMethod("startMatch");
            m.setAccessible(true);
            m.invoke(Forge.getCurrentScreen());
            return null;
        });
    }

    private static boolean isPlaying() {
        return Forge.getCurrentScreen() instanceof MatchScreen && !hasResult(false) && MatchController.getHostedMatch() != null
                && MatchController.getHostedMatch().getGame() != null && !MatchController.getHostedMatch().getGame().isGameOver()
                && MatchController.instance.getGameController() != null;
    }

    private static boolean hasResult(final boolean withDialog) {
        for (final FOverlay o : FOverlay.getOverlays()) {
            if (o instanceof ViewWinLose) { return !withDialog || FOverlay.getTopOverlay() != o; }
        }
        return false;
    }

    private static void enter(final int event, final int length) throws Exception {
        start();
        choose("event", event);
        choose("format", 2);
        choose("length", length);
        waitFor("deck chooser", 60, () -> FOverlay.getTopOverlay() != null);
        press("OK");
        waitFor("tournament", 30, () -> MetaTournament.get() != null);
    }

    private static void readTournamentAgain() throws Exception {
        ui(() -> { //read the saved file again
            final java.lang.reflect.Field current = MetaTournament.class.getDeclaredField("current");
            current.setAccessible(true);
            current.set(null, null);
            final java.lang.reflect.Field loaded = MetaTournament.class.getDeclaredField("loaded");
            loaded.setAccessible(true);
            loaded.set(null, false);
            Forge.getCurrentScreen().onActivate();
            return null;
        });
    }

    private static void pressOnScreen(final String text) throws Exception {
        ui(() -> {
            find(Forge.getCurrentScreen(), FButton.class, text).trigger();
            return null;
        });
        Thread.sleep(1500);
    }

    private static void run() throws Exception {
        waitFor("home screen", 420, () -> Forge.getCurrentScreen() instanceof HomeScreen || FOverlay.getTopOverlay() != null);
        Thread.sleep(3000);
        while (FOverlay.getTopOverlay() != null) {
            picture("first-run");
            press("Not Now");
        }
        new File(ForgeConstants.TOURNAMENT_DIR.userPrefLoc).mkdirs();
        Files.writeString(new File(ForgeConstants.TOURNAMENT_DIR.userPrefLoc, "meta-trophies.txt").toPath(), String.join("\n",
                "2026-12-25|CHAMPION|Weekly|Modern|3-0|My Deck", "2026-12-25|UNDEFEATED|Weekly|Modern|3-0|My Deck",
                "2026-12-24|FINALIST|Regional Championship|Standard|4-1|A deck with a very long name to see if it fits",
                "2026-12-23|SEMIFINALIST|Grand Open|Pauper|7-1|Elves", "2026-12-22|TOP_CUT|Store Championship|Legacy|3-1|Storm"));
        ui(() -> {
            final Deck deck = new Deck("Smoke Test Deck");
            deck.getMain().add("Mountain", 24);
            deck.getMain().add("Lightning Bolt", 4);
            deck.getMain().add("Mountain", 32);
            FModel.getDecks().getConstructed().add(deck);
            return null;
        });

        ui(() -> { FModel.getPreferences().setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_CURRENT_AI_PROFILE, "Rival"); return null; });
        //the tournament
        ui(() -> { NewGameScreen.Tournament.open(); return null; });
        waitFor("tournament screen", 20, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen);
        picture("tournament");
        start();
        choose("event", 0);
        choose("format", 2);
        choose("length", 0);
        waitFor("deck chooser", 60, () -> FOverlay.getTopOverlay() != null);
        picture("choose-deck");
        press("OK");
        waitFor("tournament", 30, () -> MetaTournament.get() != null);
        for (int round = 1; round <= 3; round++) {
            waitFor("round " + round, 60, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen && FOverlay.getTopOverlay() == null);
            picture("round-" + round);
            start();
            waitFor("match", 120, () -> Forge.getCurrentScreen() instanceof MatchScreen && MatchController.instance.getGameView() != null
                    && MatchController.instance.getGameController() != null);
            Thread.sleep(6000);
            measure("match " + round);
            picture("match-" + round);
            closeMessages();
            ui(() -> { MatchController.instance.getGameController().concede(); return null; });
            waitFor("result", 60, () -> {
                for (final FOverlay o : FOverlay.getOverlays()) {
                    if (o instanceof ViewWinLose) { return FOverlay.getTopOverlay() != o; }
                }
                return false;
            });
            picture("result-" + round);
            press("OK");
            picture("win-lose-" + round);
            press("Back to tournament");
        }
        waitFor("end", 60, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen && MetaTournament.get() == null);
        picture("after");
        ui(() -> { Forge.openScreen(new MetaTrophyScreen()); return null; });
        Thread.sleep(1500);
        picture("trophies");

        //win a larger event, best of 3, with a restart of the app between the rounds
        ui(() -> { Forge.openScreen(new MetaTournamentScreen()); return null; });
        enter(1, 1);
        for (int round = 1; round <= 6; round++) {
            waitFor("larger event, round " + round, 60, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen && FOverlay.getTopOverlay() == null);
            readTournamentAgain();
            Thread.sleep(500);
            picture("larger-round-" + round);
            pressOnScreen("Standings");
            picture("standings-" + round);
            press("OK");
            start();
            for (int game = 1; game <= 2; game++) {
                waitFor("game " + game, 120, UiSmokeTest::isPlaying);
                Thread.sleep(5000);
                closeMessages();
                ui(() -> {
                    final Game g = MatchController.getHostedMatch().getGame();
                    for (final Player player : g.getPlayers()) {
                        if (player.getController().isAI()) {
                            player.concede();
                        }
                    }
                    g.getAction().checkGameOverCondition();
                    ((forge.player.PlayerControllerHuman) MatchController.instance.getGameController()).getInputQueue().onGameOver(true);
                    return null;
                });
                final boolean last = game == 2;
                waitFor("won", 60, () -> hasResult(last));
                Thread.sleep(2500);
                picture("larger-result-" + round + "-" + game);
                while (!(FOverlay.getTopOverlay() instanceof ViewWinLose)) {
                    press("OK"); //an achievement, or the news of the tournament
                }
                if (!last && round % 2 == 0) {
                    press("Next Game");
                } else if (!last) { //leave the match after the first game, close the app, and go on
                    press("Quit Match");
                    waitFor("tournament after the first game", 60, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen && FOverlay.getTopOverlay() == null);
                    readTournamentAgain();
                    Thread.sleep(500);
                    if (!"1-0".equals(MetaTournament.get().getMatchScore())) {
                        throw new AssertionError("The match does not go on: " + MetaTournament.get().getMatchScore());
                    }
                    picture("left-match-" + round);
                    start();
                    waitFor("second game", 120, () -> isPlaying() && MatchController.getHostedMatch().getMatch().getOutcomes().size() == 1);
                }
            }
            press("Back to tournament");
        }
        waitFor("end of the larger event", 60, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen && MetaTournament.get() == null);
        if (MetaTournament.getTrophies().size() < 6) {
            throw new AssertionError("No cup: " + MetaTournament.getTrophies());
        }
        pressOnScreen("Trophies");
        picture("trophies-won");

        //leave an event
        ui(() -> { Forge.back(); return null; });
        waitFor("tournament screen again", 20, () -> Forge.getCurrentScreen() instanceof MetaTournamentScreen);
        enter(0, 0);
        pressOnScreen("Drop out");
        picture("drop-out");
        ui(() -> { find(FOverlay.getTopOverlay(), FButton.class, null).trigger(); return null; });
        waitFor("no tournament", 30, () -> MetaTournament.get() == null);
        picture("dropped");

        //a custom event
        start();
        choose("event", 4);
        choose("rounds", 1);
        choose("cut", 2);
        choose("format", 0);
        choose("length", 0);
        waitFor("deck chooser", 60, () -> FOverlay.getTopOverlay() != null);
        press("OK");
        if (MetaTournament.get() == null) {
            press("Yes"); //the deck is not legal in Standard
        }
        waitFor("custom event", 30, () -> MetaTournament.get() != null && FOverlay.getTopOverlay() == null);
        picture("custom");

        //the update of the meta decks, and all formats
        final FDeckChooser chooser = ui(() -> new FDeckChooser(GameType.DeckManager, false, null));
        ui(() -> { Forge.openScreen(chooser); return null; });
        Thread.sleep(1500);
        ui(() -> { chooser.getDecksComboBox().setSelectedItem(DeckType.META_DECK); return null; });
        choose("meta-update", 7);
        waitFor("download window", 60, () -> isEnabled("Start"));
        picture("download");
        press("Start");
        waitFor("downloaded", 180, () -> isEnabled("OK"));
        picture("downloaded");
        press("OK");
        if (!new File(ForgeConstants.CACHE_DIR, "meta-decks.zip").exists()) {
            throw new AssertionError("Not downloaded");
        }
        for (int format = 0; format < 7; format++) {
            if (format > 0) {
                ui(() -> { chooser.getDecksComboBox().setSelectedItem(DeckType.CONSTRUCTED_DECK); return null; });
                ui(() -> { chooser.getDecksComboBox().setSelectedItem(DeckType.META_DECK); return null; });
            }
            choose("meta-format", format);
            choose("meta-event", 0);
            waitFor("meta decks", 60, () -> FOverlay.getTopOverlay() == null);
            Thread.sleep(1500);
            picture("meta-decks");
            final Deck deck = ui(chooser::getDeck);
            if (deck == null || deck.getMain().countAll() < 40) {
                throw new AssertionError("No meta deck: " + deck);
            }
            System.out.println("DECK " + deck.getName());
        }
        //cancel
        ui(() -> { chooser.getDecksComboBox().setSelectedItem(DeckType.CONSTRUCTED_DECK); return null; });
        ui(() -> { chooser.getDecksComboBox().setSelectedItem(DeckType.META_DECK); return null; });
        waitFor("formats", 30, () -> isEnabled("Cancel"));
        press("Cancel");
        waitFor("canceled", 30, () -> FOverlay.getTopOverlay() == null);

        //random meta decks, as an opponent in a gauntlet
        final FDeckChooser gauntlet = ui(() -> new FDeckChooser(GameType.Gauntlet, true, null));
        ui(() -> { Forge.openScreen(gauntlet); return null; });
        Thread.sleep(1500);
        ui(() -> { gauntlet.setSelectedDeckType(DeckType.RANDOM_DECK); return null; });
        for (final String format : new String[] {"Standard", "Pioneer", "Modern", "Pauper", "Legacy", "Vintage"}) {
            ui(() -> {
                if (!gauntlet.getLstDecks().setSelectedString("Random Meta Deck - " + format)) {
                    throw new AssertionError("No random deck for " + format);
                }
                return null;
            });
            final Deck deck = gauntlet.getDeck();
            System.out.println("DECK " + format + ": " + deck.getName());
            if (!deck.getName().matches("\\d\\d .+ \\(.+\\)")) {
                throw new AssertionError("Not a meta deck: " + deck.getName());
            }
        }
        ui(() -> { gauntlet.setSelectedDeckType(DeckType.MODERN_CARDGEN_DECK); return null; });
        if (gauntlet.getDeck() == null || gauntlet.getLstDecks().getItemCount() < 5) { throw new AssertionError("No card-based random decks"); }
        ui(() -> { gauntlet.setSelectedDeckType(DeckType.RANDOM_DECK); return null; });
        picture("random");

        //a match with meta decks, which the app must remember after a restart
        ui(() -> { NewGameScreen.Constructed.open(); return null; });
        Thread.sleep(3000);
        final FDeckChooser lobby = lobbyChooser();
        ui(() -> { Forge.openScreen(lobby); return null; });
        Thread.sleep(1500);
        ui(() -> { lobby.getDecksComboBox().setSelectedItem(DeckType.META_DECK); return null; });
        choose("meta-format", 0);
        choose("meta-event", 0);
        waitFor("lobby decks", 60, () -> FOverlay.getTopOverlay() == null);
        Thread.sleep(2000);
        picture("lobby-decks");
        ui(() -> { Forge.back(); return null; });
        Thread.sleep(1500);
        picture("lobby");
        ui(() -> { FModel.getPreferences().save(); return null; });
    }

    private static boolean isEnabled(final String button) {
        final FButton b = FOverlay.getTopOverlay() == null ? null : find(FOverlay.getTopOverlay(), FButton.class, button);
        return b != null && b.isEnabled();
    }

    private static FDeckChooser lobbyChooser() throws Exception {
        final java.lang.reflect.Field panels = forge.screens.constructed.LobbyScreen.class.getDeclaredField("playerPanels");
        panels.setAccessible(true);
        final List<?> list = (List<?>) panels.get(Forge.getCurrentScreen());
        return ((forge.screens.constructed.PlayerPanel) list.get(1)).getDeckChooser();
    }

    /** The second start, with what the first one saved. */
    /** Saves of gauntlets as the iPhone wrote them, which it could not load. */
    private static void gauntlets() throws Exception {
        final Class<?> old = forge.gamemodes.gauntlet.GauntletData.class; //the old file, which is converted now
        final Object data = old.getDeclaredConstructor().newInstance();
        final List<Deck> decks = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) { decks.add(forge.deck.MetaDeckPack.get().getRandomDeck("Modern", true)); }
        for (final Object[] field : new Object[][] {{"decks", decks}, {"userDeck", decks.get(0)}, {"completed", 1}}) {
            final java.lang.reflect.Field f = old.getDeclaredField((String) field[0]);
            f.setAccessible(true);
            f.set(data, field[1]);
        }
        final java.lang.reflect.Method serializer = old.getDeclaredMethod("getSerializer");
        serializer.setAccessible(true);
        final com.thoughtworks.xstream.XStream writer = (com.thoughtworks.xstream.XStream) serializer.invoke(null);
        writer.registerConverter(new com.thoughtworks.xstream.converters.Converter() { //Forge only reads the old file now
            @Override public boolean canConvert(final Class c) { return c == forge.deck.CardPool.class; }
            @Override public void marshal(final Object pool, final com.thoughtworks.xstream.io.HierarchicalStreamWriter out, final com.thoughtworks.xstream.converters.MarshallingContext context) {
                for (final java.util.Map.Entry<forge.item.PaperCard, Integer> e : (forge.deck.CardPool) pool) {
                    out.startNode("card");
                    out.addAttribute("c", e.getKey().getName());
                    out.addAttribute("s", e.getKey().getEdition());
                    out.addAttribute("i", String.valueOf(e.getKey().getArtIndex()));
                    if (e.getKey().isFoil()) { out.addAttribute("foil", "1"); }
                    out.addAttribute("n", String.valueOf(e.getValue()));
                    out.endNode();
                }
            }
            @Override public Object unmarshal(final com.thoughtworks.xstream.io.HierarchicalStreamReader in, final com.thoughtworks.xstream.converters.UnmarshallingContext context) { return null; }
        }, com.thoughtworks.xstream.XStream.PRIORITY_VERY_HIGH);
        final String good = writer.toXML(data);
        final java.lang.reflect.Field label = forge.deck.DeckSection.class.getDeclaredField("nameLbl");
        label.setAccessible(true);

        for (int i = 0; i < 4; i++) { //as saved now, then in the forms that the iPhone can have written
            String phone = good;
            if (i > 0) {
                for (final forge.deck.DeckSection s : forge.deck.DeckSection.values()) {
                    final String lambda = "<fnValidator class=\"forge.deck.DeckSection$Validators$$Lambda$1\"/>", text = "<nameLbl>" + label.get(s) + "</nameLbl>";
                    final String name = "<name>" + s.name() + "</name><ordinal>" + s.ordinal() + "</ordinal>", tag = "forge.deck.DeckSection";
                    final String inside = i == 1 ? "<" + tag + ">" + name + lambda + text
                            : "<" + tag + " serialization=\"custom\"><java.lang.Enum><default>" + (i == 2 ? name : "") + "</default></java.lang.Enum><" + tag + "><default>" + lambda + text + "</default></" + tag + ">";
                    phone = phone.replace("<" + tag + ">" + s.name() + "</" + tag + ">", inside + "</" + tag + ">");
                }
                if (!phone.contains("Lambda")) { throw new AssertionError("Not like the saves of the iPhone: " + good.substring(0, 900)); }
            }
            final File dir = Files.createTempDirectory("gauntlets").toFile();
            try (java.io.OutputStream out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(new File(dir, "Quick_1.dat").toPath()))) { out.write(phone.getBytes("UTF-8")); }
            forge.gamemodes.gauntlet.GauntletData.convertOld(dir);
            final forge.gamemodes.gauntlet.Gauntlet loaded = forge.gamemodes.gauntlet.GauntletIO.read(new File(dir, "Quick_1"));
            if (loaded == null || loaded.getDecks().size() != 4) { throw new AssertionError("Gauntlet not loaded, time " + i); }
            for (int d = 0; d < 4; d++) {
                for (final forge.deck.DeckSection s : forge.deck.DeckSection.values()) {
                    final forge.deck.CardPool a = decks.get(d).get(s), b = loaded.getDecks().get(d).get(s);
                    if (a == null || a.isEmpty() ? b != null && !b.isEmpty() : !a.equals(b)) { throw new AssertionError("Deck " + d + " " + s + ": " + a + " / " + b); }
                }
            }
            if (loaded.getWins() != 1) { throw new AssertionError("Wins: " + loaded.getWins()); }
        }
        ui(() -> { Forge.openScreen(new forge.screens.gauntlet.LoadGauntletScreen()); return null; });
        Thread.sleep(2500);
        picture("restart-gauntlets");
        if (ui(() -> FOverlay.getTopOverlay() != null)) { throw new AssertionError("A message is open"); }
    }

    private static void restart() throws Exception {
        waitFor("home screen", 420, () -> Forge.getCurrentScreen() instanceof HomeScreen || Forge.getCurrentScreen() instanceof forge.screens.LaunchScreen);
        Thread.sleep(3000);
        while (FOverlay.getTopOverlay() != null) {
            press("Not Now");
        }
        ui(() -> { FModel.getPreferences().setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_CURRENT_AI_PROFILE, "Rival"); return null; });
        ui(() -> { NewGameScreen.Tournament.open(); return null; });
        Thread.sleep(2000);
        picture("restart-tournament");
        if (MetaTournament.get() == null) {
            throw new AssertionError("The tournament was lost");
        }
        ui(() -> { NewGameScreen.Constructed.open(); return null; });
        Thread.sleep(3000);
        picture("restart-lobby");
        final FDeckChooser lobby = lobbyChooser();
        ui(() -> { Forge.openScreen(lobby); return null; });
        Thread.sleep(2000);
        picture("restart-decks");
        System.out.println("TURN Rival: player " + forge.ai.rival.Lessons.getPlayerWins() + ", Rival " + forge.ai.rival.Lessons.getRivalWins() + ", " + forge.ai.rival.Lessons.describe(20));
        ui(() -> { forge.screens.settings.SettingsScreen.show(true); return null; });
        Thread.sleep(1500);
        picture("restart-settings");
        ui(() -> { forge.assets.AppUpdate.check(); return null; });
        Thread.sleep(1500);
        picture("restart-update");
        press("OK");
        ui(() -> { forge.screens.tournament.SaveCodePage.show(); return null; });
        Thread.sleep(1500);
        picture("restart-savecode");
        press("Copy save code");
        picture("restart-savecode-copied");
        final String code = ui(() -> Forge.getClipboard().getContents());
        System.out.println("TURN save code: " + code);
        if (code == null || !code.startsWith("Rival1(") || !code.endsWith(")")) { throw new AssertionError("No save code: " + code); }
        press("OK");
        ui(() -> { forge.ai.rival.Lessons.reset(); return null; });
        ui(() -> { forge.screens.tournament.SaveCodePage.show(); return null; });
        Thread.sleep(1500);
        press("Paste save code");
        picture("restart-savecode-pasted");
        System.out.println("TURN after the save code: player " + forge.ai.rival.Lessons.getPlayerWins() + ", Rival " + forge.ai.rival.Lessons.getRivalWins() + ", " + forge.ai.rival.Lessons.describe(20));
        press("OK");
        ui(() -> { forge.screens.tournament.RivalPage.show(); return null; });
        Thread.sleep(1500);
        picture("restart-rival");
        final java.nio.file.Path results = java.nio.file.Paths.get(forge.localinstance.properties.ForgeConstants.USER_DIR, "results.txt");
        System.out.println("TURN results " + (Files.exists(results) ? Files.readAllLines(results) : "none"));
        if (!Files.exists(results)) { throw new AssertionError("The matches of the first start have no results"); }
        final List<String> made = new java.util.ArrayList<>(List.of("damaged", "a|b", "2026-12-26|Izzet Delver|Dimir Tempo|W|9", "2026-12-26|Izzet Delver|Dimir Tempo|L|12"));
        for (int i = 0; i < 9; i++) { made.add("2026-12-26|Azorius Control|Deck " + i + "|" + (i % 3 == 0 ? "L" : "W") + "|14"); }
        Files.write(results, made);
        press("My results");
        picture("restart-results");
        final List<forge.gamemodes.match.MyResults.Score> own = forge.gamemodes.match.MyResults.read(true);
        if (own.size() != 2 || !own.get(0).toString().equals("Azorius Control: 6 - 3") || !own.get(1).toString().equals("Izzet Delver: 1 - 1")) { throw new AssertionError("Results: " + own); }
        press("OK");
        gauntlets();
    }

    //---- the AYN Thor: a controller and a second screen

    private static void pad(final ControllerSupport.Button... buttons) throws Exception {
        for (final ControllerSupport.Button button : buttons) {
            ui(() -> { ControllerSupport.run(button, true); return null; });
            Thread.sleep(80);
            ui(() -> { ControllerSupport.run(button, false); return null; });
            Thread.sleep(500);
        }
    }

    private static com.badlogic.gdx.graphics.glutils.FrameBuffer second;

    private static void picture2(final String name) throws Exception {
        picture(name + "-1");
        final FileHandle file = new FileHandle(new File(dir, String.format("%02d-%s-2.png", ++shot, name)));
        ui(() -> {
            second.begin();
            final Pixmap p = Pixmap.createFromFrameBuffer(0, 0, second.getWidth(), second.getHeight());
            second.end();
            PixmapIO.writePNG(file, p, 6, true);
            p.dispose();
            return null;
        });
    }

    private static String button() throws Exception {
        return ui(() -> MatchController.getView().getActivePrompt().getBtnOk().getText() + "/" + MatchController.getView().getActivePrompt().getBtnCancel().getText());
    }

    private static void thor() throws Exception {
        waitFor("home screen", 420, () -> Forge.getCurrentScreen() instanceof HomeScreen || Forge.getCurrentScreen() instanceof forge.screens.LaunchScreen
                || FOverlay.getTopOverlay() != null);
        Thread.sleep(3000);
        while (ui(() -> FOverlay.getTopOverlay() != null)) {
            press("Not Now");
        }
        ui(() -> {
            final Deck deck = new Deck("Thor Deck");
            deck.getMain().add("Mountain", 24);
            deck.getMain().add("Goblin Guide", 4);
            deck.getMain().add("Monastery Swiftspear", 4);
            deck.getMain().add("Lightning Bolt", 4);
            for (final String name : new String[] {"Raging Goblin", "Mogg Fanatic", "Goblin Piker", "Goblin Arsonist", "Goblin Bushwhacker", "Legion Loyalist"}) {
                deck.getMain().add(name, 4);
            }
            FModel.getDecks().getConstructed().add(deck);
            return null;
        });
        measure("home");
        pad(ControllerSupport.Button.DOWN);
        picture("pad-home");
        pad(ControllerSupport.Button.DOWN, ControllerSupport.Button.DOWN, ControllerSupport.Button.RIGHT, ControllerSupport.Button.UP);
        picture("pad-moved");
        ui(() -> { NewGameScreen.Tournament.open(); return null; });
        Thread.sleep(2000);
        pad(ControllerSupport.Button.X); //start
        waitFor("event", 30, () -> FOverlay.getTopOverlay() != null);
        pad(ControllerSupport.Button.DOWN, ControllerSupport.Button.UP);
        picture("pad-event");
        pad(ControllerSupport.Button.A);
        Thread.sleep(1500);
        waitFor("format", 30, () -> FOverlay.getTopOverlay() != null);
        pad(ControllerSupport.Button.DOWN, ControllerSupport.Button.DOWN);
        picture("pad-format");
        pad(ControllerSupport.Button.A);
        Thread.sleep(1500);
        pad(ControllerSupport.Button.X); //length
        waitFor("deck chooser", 60, () -> FOverlay.getTopOverlay() != null);
        pad(ControllerSupport.Button.DOWN);
        picture("pad-deck");
        pad(ControllerSupport.Button.X);
        waitFor("tournament", 30, () -> MetaTournament.get() != null && FOverlay.getTopOverlay() == null);
        pad(ControllerSupport.Button.X);
        waitFor("match", 120, UiSmokeTest::isPlaying);
        Thread.sleep(6000);
        while (ui(() -> FOverlay.getTopOverlay() != null)) {
            picture("pad-overlay");
            pad(ControllerSupport.Button.X);
            Thread.sleep(1000);
        }
        pad(ControllerSupport.Button.DOWN);
        picture("pad-mulligan");
        System.out.println("BUTTONS " + button());
        pad(ControllerSupport.Button.X); //keep
        Thread.sleep(4000);
        measure("hand");
        play("one", 1);
        measure("match");
        pad(ControllerSupport.Button.SELECT);
        picture("pad-help");
        pad(ControllerSupport.Button.B);
        pad(ControllerSupport.Button.START);
        picture("pad-menu");
        pad(ControllerSupport.Button.B);
        pad(ControllerSupport.Button.Y);
        Thread.sleep(1000);
        picture("pad-zoom");
        pad(ControllerSupport.Button.B);
        pad(ControllerSupport.Button.R1);
        picture("pad-zone");
        pad(ControllerSupport.Button.R1, ControllerSupport.Button.L1);
        picture("pad-side");

        //the second screen
        ui(() -> {
            second = new com.badlogic.gdx.graphics.glutils.FrameBuffer(Pixmap.Format.RGBA8888, 1240, 1080, true);
            forge.DualScreen.setDisplay(new forge.DualScreen.Display() {
                @Override public int getWidth() { return 1240; }
                @Override public int getHeight() { return 1080; }
                @Override public boolean begin() { second.begin(); return true; }
                @Override public void end() { second.end(); }
            });
            return null;
        });
        Thread.sleep(2000);
        picture2("dual");
        play("two", 3);
        picture2("dual-later");
        pad(ControllerSupport.Button.L1);
        picture2("dual-side");
        pad(ControllerSupport.Button.Y);
        Thread.sleep(1000);
        picture2("dual-zoom");
        pad(ControllerSupport.Button.B);
        pad(ControllerSupport.Button.SELECT);
        picture2("dual-help");
        pad(ControllerSupport.Button.RIGHT, ControllerSupport.Button.A);
        Thread.sleep(1500);
        picture2("dual-swapped");
        if (UiSmokeTest.<Boolean>ui(UiSmokeTest::isPlaying)) {
            ui(() -> { MatchController.instance.getGameController().concede(); return null; });
            waitFor("result", 60, () -> hasResult(true));
        }
        Thread.sleep(1500);
        picture2("dual-result");
        pad(ControllerSupport.Button.X);
        picture2("dual-result-closed");
        if (Forge.getCurrentScreen() instanceof MatchScreen) {
            press("Back to tournament");
        }
        Thread.sleep(2000);
        picture2("dual-over");
    }

    /** Some turns, with the controller alone. */
    private static void play(final String name, final int turns) throws Exception {
        int turn = -1, mine = 0, tries = 0;
        for (int i = 0; i < 200 && mine < turns; i++) {
            if (!UiSmokeTest.<Boolean>ui(UiSmokeTest::isPlaying)) {
                System.out.println("NOT PLAYING");
                return;
            }
            final FOverlay overlay = ui(FOverlay::getTopOverlay);
            if (overlay != null) {
                System.out.println("OVERLAY " + overlay.getClass().getSimpleName());
                if (!(overlay instanceof forge.card.CardZoom) && i % 4 == 0) { picture(name + "-overlay"); }
                pad(overlay instanceof forge.card.CardZoom ? ControllerSupport.Button.B : ControllerSupport.Button.X);
                continue;
            }
            final forge.game.GameView game = MatchController.instance.getGameView();
            final boolean my = game.getPlayerTurn() == MatchController.instance.getCurrentPlayer();
            if (my && game.getTurn() != turn && game.getPhase() == forge.game.phase.PhaseType.MAIN1) {
                tries++;
                pad(ControllerSupport.Button.A); //a card of the hand
                Thread.sleep(600);
                System.out.println("TURN " + game.getTurn() + " " + button());
                if (ui(() -> FOverlay.getTopOverlay() == null)) {
                    pad(ControllerSupport.Button.X); //pays for it, if it is a spell
                    pad(ControllerSupport.Button.RIGHT);
                }
                if (tries % 6 == 0) {
                    if (second == null) { picture(name + "-turn-" + game.getTurn()); } else { picture2(name + "-turn-" + game.getTurn()); }
                    turn = game.getTurn();
                    mine++;
                }
                continue;
            }
            pad(ControllerSupport.Button.X);
        }
    }
}
// 2026-12-27 with the newest changes of the original
