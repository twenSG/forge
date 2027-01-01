import java.io.File;
import java.util.*;
import java.util.concurrent.*;

import forge.GuiDesktop;
import forge.ai.rival.Lessons;
import forge.ai.rival.RivalLearning;
import forge.ai.rival.RivalLog;
import forge.deck.Deck;
import forge.deck.MetaDeckPack;
import forge.game.*;
import forge.game.player.RegisteredPlayer;
import forge.gui.GuiBase;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.util.MyRandom;

/**
 * AI against AI, to see if a change makes the AI stronger. Each pair of decks is played twice, the second time with the
 * AIs changed, so that a better deck does not count.
 * usage: RivalDuel [seed] [minutes] [profile] [other profile] [on|off: look ahead] [format...]
 */
public class RivalDuel {
    /** Counterspells and removal. */
    private static int answers(final Deck deck) {
        int n = 0;
        for (final Map.Entry<forge.item.PaperCard, Integer> e : deck.getMain()) {
            final String text = e.getKey().getRules().getOracleText();
            if (!e.getKey().getRules().getType().isLand() && (text.contains("ounter target") || text.contains("estroy target") || text.contains("xile target")
                    || text.contains("damage to any target") || text.contains("damage to target creature") || text.contains("discards that card"))) {
                n += e.getValue();
            }
        }
        return n;
    }

    private static boolean tempo(final Deck deck) {
        int counters = 0, cheap = 0;
        for (final Map.Entry<forge.item.PaperCard, Integer> e : deck.getMain()) {
            final forge.card.CardRules r = e.getKey().getRules();
            if (r.getOracleText().contains("ounter target")) { counters += e.getValue(); }
            if (r.getType().isCreature() && r.getManaCost().getCMC() <= 2) { cheap += e.getValue(); }
        }
        return counters >= 3 && (cheap >= 7 || counters >= 6);
    }

    /** Damaged files must not stop anything. */
    private static void checkLessons(final File file) throws Exception {
        final Random random = new Random(5);
        for (int i = 0; i < 300; i++) {
            final StringBuilder text = new StringBuilder(i % 3 == 0 ? "" : "rival 1\n");
            for (int j = 0; j < 40; j++) {
                switch (random.nextInt(6)) {
                    case 0: text.append("Brainstorm|3|-99999999|2|50\n"); break;
                    case 1: text.append("Murktide Regent|9|2700|9|9\n"); break;
                    case 2: text.append("|99999999999|x\n"); break;
                    case 3: for (int k = random.nextInt(60); k > 0; k--) { text.append((char) random.nextInt(65536)); } break;
                    case 4: text.append("Island|||\n|||||\n"); break;
                    default: text.append("A|-5|NaN|1|1\nB|1|1|1|-1\n"); break;
                }
            }
            java.nio.file.Files.write(file.toPath(), text.toString().getBytes("UTF-8"));
            Lessons.keepIn(file);
            for (final String s : Lessons.describe(50)) {
                final int value = Integer.parseInt(s.substring(s.lastIndexOf(' ') + 1).replace("+", ""));
                if (value < -8 || value > 15) { throw new AssertionError(s); }
            }
        }
        Lessons.reset();
        if (!Lessons.describe(5).isEmpty() || Lessons.getRivalWins() != 0) { throw new AssertionError("reset"); }
        System.out.println("PAIR lessons file check passed");
    }

    public static void main(final String[] args) throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { //an error must not leave the machine waiting
            System.out.println("ERROR in " + t.getName() + " " + e);
            for (final StackTraceElement at : e.getStackTrace()) { System.out.println("ERROR   " + at); }
            if ("main".equals(t.getName())) { System.exit(1); }
        });
        final long seed = Long.parseLong(args[0]);
        final long end = System.currentTimeMillis() + Long.parseLong(args[1]) * 60000;
        final String[] profiles = {args[2], args[3]};
        final boolean lookAhead = System.getProperty("look", args[4]).equals("on");
        final List<String> formats = Arrays.asList(args).subList(5, args.length);
        GuiBase.setInterface(new GuiDesktop());
        FModel.initialize(null, null);
        final String brain = System.getProperty("brain");
        if (brain != null && !forge.ai.rival.Brain.use(forge.util.FileUtil.readFile(new File("../.github/brain-tests/" + brain + ".txt")))) { throw new AssertionError("brain"); }
        if (Boolean.getBoolean("five")) { FiveDuel.run(seed, end); }
        final boolean fail = Boolean.getBoolean("fail"), learn = Boolean.getBoolean("learn");
        final File lessons = File.createTempFile("rival", ".txt");
        checkLessons(lessons);
        Lessons.keepIn(learn ? lessons : null);
        RivalLearning.fromAi = learn;
        final Random random = new Random(seed);
        MyRandom.setRandom(new Random(seed));
        final int[] lines = {0};
        final Map<String, Integer> counts = new TreeMap<>();
        RivalLog.to(s -> {
            if (fail && random.nextInt(4) == 0) { throw new IllegalStateException("on purpose"); }
            counts.merge(s.substring(0, 7).trim(), 1, Integer::sum);
            if (lines[0]++ < 60) { System.out.println("LOG " + s); }
        });
        final ExecutorService one = Executors.newCachedThreadPool(r -> { final Thread t = new Thread(null, r, "Game", 1 << 26); t.setDaemon(true); return t; });
        int win = 0, loss = 0, none = 0;
        for (int pair = 0; System.currentTimeMillis() < end; pair++) {
            final String format = formats.get(random.nextInt(formats.size()));
            MyRandom.setRandom(new Random(random.nextLong())); //the same decks for each version
            final Deck a = MetaDeckPack.get().getRandomDeck(format, true), b = MetaDeckPack.get().getRandomDeck(format, true);
            if (a == null || b == null || Boolean.getBoolean("answers") && (answers(a) < 8 || answers(b) < 8)) { continue; }
            final String need = System.getProperty("need");
            if (need != null && a.getMain().toFlatList().stream().noneMatch(c -> c.getName().replace("'", "").contains(need.replace('_', ' ')))) { continue; }
            if (Boolean.getBoolean("tempo") && (!tempo(a) || answers(b) < 6)) { continue; }
            final long games = random.nextLong();
            final StringBuilder text = new StringBuilder();
            for (int side = 0; side < (Boolean.getBoolean("first") ? 1 : 2); side++) {
                final int side0 = side;
                final GameRules rules = new GameRules(GameType.Constructed);
                final List<RegisteredPlayer> players = new ArrayList<>();
                players.add(new RegisteredPlayer(a).setPlayer(GamePlayerUtil.createAiPlayer("A", 0, 0, null, profiles[side])));
                players.add(new RegisteredPlayer(b).setPlayer(GamePlayerUtil.createAiPlayer("B", 1, 0, null, profiles[1 - side])));
                MyRandom.setRandom(new Random(games));
                final Match match = new Match(rules, players, "Duel");
                final Game game = match.createGame();
                game.setNoGUIUser();
                RivalLearning.watch(game);
                game.AI_FLAT_MONTE_CARLO = lookAhead;
                game.AI_FLAT_MONTE_CARLO_LITE = lookAhead;
                final long start = System.currentTimeMillis();
                final Future<?> run = one.submit(() -> match.startGame(game));
                String result = "none";
                try {
                    run.get(240, TimeUnit.SECONDS);
                    if (game.getOutcome() != null && !game.getOutcome().isDraw()) {
                        final boolean first = game.getOutcome().getWinningLobbyPlayer().getName().equals("A");
                        result = first == (side0 == 0) ? "win" : "loss";
                    }
                } catch (TimeoutException e) {
                    game.setGameOver(GameEndReason.Draw);
                    run.cancel(true);
                } catch (ExecutionException e) {
                    System.out.println("ERROR " + e.getCause());
                    int i = 0;
                    for (final StackTraceElement at : e.getCause().getStackTrace()) { if (i++ < 14) { System.out.println("ERROR   " + at); } }
                }
                if (side == 0) {
                    for (final forge.game.player.Player p : game.getRegisteredPlayers()) {
                        if (!forge.ai.rival.Rival.plays(p)) { continue; }
                        System.out.println("LOG PLAN " + format + " " + MetaDeckPack.getArchetype(p.getName().equals("A") ? a : b) + " = "
                                + forge.ai.simulation.DeckPlan.forSetting("auto", p).archetype + " > " + forge.ai.simulation.DeckPlan.forSetting(forge.ai.rival.Rival.deckPlan(p, "auto"), p).archetype + (forge.ai.rival.Rival.isTempo(p) ? " tempo" : ""));
                    }
                }
                if (result.equals("win")) { win++; } else if (result.equals("loss")) { loss++; } else { none++; }
                text.append(' ').append(result).append(' ').append((System.currentTimeMillis() - start) / 1000).append('s');
            }
            System.out.println("PAIR " + format + " #" + seed + "." + pair + " | " + MetaDeckPack.getArchetype(a) + " | " + MetaDeckPack.getArchetype(b) + " |" + text);
            System.out.println("SUM " + win + " " + loss + " " + none);
        }
        System.out.println("COUNTS " + counts);
        if (Boolean.getBoolean("raw")) {
            for (final String line : java.nio.file.Files.readAllLines(lessons.toPath())) { System.out.println("RAW " + line); }
        } else if (learn) { System.out.println("LESSONS " + Lessons.describe(40)); }
        System.out.println("TOTAL " + win + " " + loss + " " + none);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
