import java.io.File;
import java.util.*;
import java.util.concurrent.*;

import forge.ai.rival.Lessons;
import forge.ai.rival.RivalLog;
import forge.deck.*;
import forge.deck.io.DeckSerializer;
import forge.game.*;
import forge.game.player.*;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.util.*;

/**
 * How well Rival plays each of the top 20 Legacy decks: a 5-0 deck of the archetype against a random 5-0 deck, Rival on both sides.
 * Each archetype gets the same number of games. fiveDecks.py writes the decks. Started by RivalDuel with -Dfive=true.
 */
final class FiveDuel {
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList("Other", "Oops", "Energy other", "Dredge other", "Storm other"));

    static void run(final long seed, final long end) throws Exception {
        Lessons.keepIn(null);
        final Map<String, List<Deck>> types = new TreeMap<>();
        final List<Deck> field = new ArrayList<>();
        final Map<Deck, String> names = new IdentityHashMap<>();
        final Map<String, Integer> missing = new TreeMap<>();
        String title = null;
        List<String> lines = new ArrayList<>();
        final List<String> file = FileUtil.readFile(new File("../forge-gui/res/lists/five.txt"));
        file.add("=end|-|-");
        for (final String line : file) {
            if (!line.startsWith("=")) { lines.add(line); continue; }
            if (title != null) {
                boolean good = true;
                boolean cards = false;
                for (final String l : lines) {
                    if (l.startsWith("[")) { cards = !l.equals("[metadata]"); continue; }
                    if (!cards || l.isEmpty()) { continue; }
                    final String card = l.substring(l.indexOf(' ') + 1);
                    if (FModel.getMagicDb().getCommonCards().getCard(card) == null) { good = false; missing.merge(card, 1, Integer::sum); }
                }
                final Deck deck = good ? DeckSerializer.fromSections(FileSection.parseSections(lines)) : null;
                if (deck != null) {
                    final String all = String.join("\n", lines);
                    if (all.contains("Urza's Mine") && all.contains("Urza's Power Plant") && !all.contains("4 Mystic Forge")) {
                        title = "Tron" + title.substring(title.indexOf('|'));
                    }
                    if (title.startsWith("Storm other|")) {
                        title = (all.contains("Dark Ritual") ? "Black Storm" : "Echo Storm") + title.substring(title.indexOf('|'));
                    }
                    names.put(deck, title);
                    field.add(deck);
                    final String type = title.substring(0, title.indexOf('|'));
                    if (!SKIP.contains(type) || "Oops".equals(type) && "Oops".equals(System.getProperty("only"))) { types.computeIfAbsent(type, k -> new ArrayList<>()).add(deck); }
                }
            }
            title = line.substring(1);
            lines = new ArrayList<>();
        }
        final StringBuilder sizes = new StringBuilder();
        types.forEach((k, v) -> sizes.append(k).append(' ').append(v.size()).append("; "));
        System.out.println("PAIR decks " + field.size() + ": " + sizes + "missing cards " + missing);
        final String brain = System.getProperty("brain"); //a rules file, as the app gets it from the network
        if (brain != null && !forge.ai.rival.Brain.use(FileUtil.readFile(new File("../.github/brain-tests/" + brain + ".txt")))) {
            throw new IllegalStateException("not a rules file: " + brain);
        }
        final String only = System.getProperty("only");
        if (only != null) { types.keySet().removeIf(k -> !Arrays.asList(only.replace('_', ' ').split("\\+")).contains(k)); }
        if (types.isEmpty()) { throw new IllegalArgumentException("no such deck: " + only); }
        final String with = System.getProperty("with"); //only the decks with this card in the main deck
        if (with != null) {
            types.values().forEach(l -> l.removeIf(d -> d.getMain().countByName(with.replace('_', ' ')) == 0));
            types.values().removeIf(List::isEmpty);
        }
        final String against = System.getProperty("against");
        if (against != null) { field.removeIf(d -> java.util.Arrays.stream(against.replace('_', ' ').split("\\+")).noneMatch(names.get(d)::contains)); }
        final java.util.Set<String> planned = new java.util.HashSet<>();
        final int[] logs = {0};
        int shown = 0;
        RivalLog.to(s -> { if (logs[0]++ < 40) { System.out.println("LOG " + s); } });
        final Random random = new Random(seed);
        final ExecutorService one = Executors.newCachedThreadPool(r -> { final Thread t = new Thread(null, r, "Game", 1 << 26); t.setDaemon(true); return t; });
        final List<String> order = new ArrayList<>();
        final List<String> all = new ArrayList<>(types.keySet());
        final boolean equal = Boolean.getBoolean("all"); //every deck against every deck
        final List<int[]> meetings = new ArrayList<>();
        while (System.currentTimeMillis() < end) {
            if (order.isEmpty()) { order.addAll(types.keySet()); Collections.shuffle(order, random); }
            final List<Deck> own = types.get(order.remove(0));
            Deck a = own.get(random.nextInt(own.size())), b = field.get(random.nextInt(field.size()));
            if (equal) {
                if (meetings.isEmpty()) {
                    for (int i = 0; i < all.size(); i++) { for (int j = i + 1; j < all.size(); j++) { meetings.add(new int[] {i, j}); } }
                    Collections.shuffle(meetings, random);
                }
                final int[] m = meetings.remove(0);
                final boolean turned = random.nextBoolean();
                final List<Deck> x = types.get(all.get(m[turned ? 1 : 0])), y = types.get(all.get(m[turned ? 0 : 1]));
                a = x.get(random.nextInt(x.size()));
                b = y.get(random.nextInt(y.size()));
            }
            final List<RegisteredPlayer> players = new ArrayList<>();
            players.add(new RegisteredPlayer((Deck) a.copyTo(a.getName())).setPlayer(GamePlayerUtil.createAiPlayer("A", 0, 0, null, "Rival")));
            players.add(new RegisteredPlayer((Deck) b.copyTo(b.getName())).setPlayer(GamePlayerUtil.createAiPlayer("B", 1, 0, null, "Rival")));
            MyRandom.setRandom(new Random(random.nextLong()));
            final GameRules rules = new GameRules(GameType.Constructed);
            final boolean bo3 = Boolean.getBoolean("bo3"); //best of three with sideboards
            rules.setGamesPerMatch(bo3 ? 3 : 1);
            rules.setAISideboardingEnabled(bo3);
            final Match match = new Match(rules, players, "Duel");
            int won = 0, lostGames = 0;
            for (int number = 1; number <= (bo3 ? 3 : 1) && won < (bo3 ? 2 : 1) && lostGames < (bo3 ? 2 : 1); number++) {
            final Game game = match.createGame();
            if (System.getProperty("rival.mix") != null) { for (final Player p : game.getRegisteredPlayers()) { forge.ai.rival.Explore.draws(p); } }
            game.setNoGUIUser();
            game.AI_FLAT_MONTE_CARLO = true;
            game.AI_FLAT_MONTE_CARLO_LITE = true;
            final DeathWatch death = new DeathWatch(game);
            game.subscribeToEvents(death);
            final long start = System.currentTimeMillis();
            final Future<?> run = one.submit(() -> match.startGame(game));
            String result = "none";
            try {
                run.get(240, TimeUnit.SECONDS);
                if (game.getOutcome() != null && !game.getOutcome().isDraw()) {
                    result = game.getOutcome().getWinningLobbyPlayer().getName().equals("A") ? "win" : "loss";
                }
            } catch (TimeoutException e) {
                game.setGameOver(GameEndReason.Draw);
                run.cancel(true);
            } catch (ExecutionException e) {
                System.out.println("ERROR " + e.getCause());
                int i = 0;
                for (final StackTraceElement at : e.getCause().getStackTrace()) { if (i++ < 14) { System.out.println("ERROR   " + at); } }
            }
            final StringBuilder life = new StringBuilder();
            for (final Player p : game.getRegisteredPlayers()) { life.append(' ').append(p.getLife()); }
            System.out.println("PAIR FIVE | " + names.get(a) + " | " + names.get(b) + " | " + result + " | turn " + game.getPhaseHandler().getTurn()
                    + " | life" + life + " | " + (System.currentTimeMillis() - start) / 1000 + "s");
            int seat = 0;
            for (final Player p : game.getRegisteredPlayers()) { //what the AI thinks that its deck is for
                final Deck d = seat++ == 0 ? a : b;
                if (planned.add(d.getName() + names.get(d))) {
                    try { final forge.ai.simulation.DeckPlan plan = ((forge.ai.PlayerControllerAi) p.getController()).getAi().deckPlan(p); System.out.println("PAIR PLAN | " + names.get(d) + " | " + plan + " " + plan.combos); } catch (RuntimeException e) { System.out.println("PAIR PLAN | " + e); }
                }
            }
            int side = 0;
            for (final Object[] kill : death.kills) { //a kill that the player did not take
                final boolean first = kill[0] == game.getRegisteredPlayers().get(0);
                System.out.println("PAIR MISS | " + names.get(first ? a : b).split("\\|")[0] + " | " + names.get(first ? b : a).split("\\|")[0] + " | " + (result.equals("win") == first ? "win" : "loss") + " | " + kill[1] + " | turn " + kill[2] + " | " + kill[3]);
            }
            for (final Player p : game.getRegisteredPlayers()) {
                if (!result.equals("none")) { System.out.println("PAIR HAND | " + names.get(side == 0 ? a : b).split("\\|")[0] + " | " + (result.equals("win") == (side == 0) ? "win" : "loss") + " | " + death.hands.get(p)); }
                if (Integer.getInteger("rival.explore", 0) + Integer.getInteger("rival.counters", 0) + Integer.getInteger("rival.removal", 0) + Integer.getInteger("rival.combat", 0) + Integer.getInteger("rival.finds", 0) + Integer.getInteger("rival.sides", 0) > 0 && !result.equals("none")) { System.out.println("PAIR TRY | " + names.get(side == 0 ? a : b).split("\\|")[0] + " | " + names.get(side == 0 ? b : a).split("\\|")[0] + " | " + (result.equals("win") == (side == 0) ? "win" : "loss") + " | " + forge.ai.rival.Explore.report(p)); }
                if (System.getProperty("rival.mix") != null && !result.equals("none")) { System.out.println("PAIR MIX | " + names.get(side == 0 ? a : b).split("\\|")[0] + " | " + names.get(side == 0 ? b : a).split("\\|")[0] + " | " + (result.equals("win") == (side == 0) ? "win" : "loss") + " | " + forge.ai.rival.Explore.mixed(p)); }
                side++;
            }
            if (shown < Integer.getInteger("show", 0) && result.equals("loss")) {
                shown++;
                for (final String had : death.ends) { System.out.println("LOG END " + shown + " " + had); }
                final List<GameLogEntry> log = new ArrayList<>(game.getGameLog().getLogEntries(null));
                Collections.reverse(log);
                for (final GameLogEntry e : log) {
                    if (e.type() == GameLogEntryType.MANA || e.type() == GameLogEntryType.PHASE) { continue; }
                    System.out.println("LOG SHOW " + shown + " " + e.type() + ": " + e.message().replace('\n', ' '));
                }
            }
            if (!result.equals("none")) {
                final String[] sides = {names.get(a), names.get(b)};
                final int loser = result.equals("win") ? 1 : 0;
                if (loser == 1) { won++; } else { lostGames++; }
                if (bo3) {
                    int k = 0;
                    for (final Player p : game.getRegisteredPlayers()) {
                        System.out.println("PAIR HANDB | " + sides[k].split("\\|")[0] + " | " + sides[1 - k].split("\\|")[0] + " | game " + number + " | " + (loser == k ? "loss" : "win") + " | " + death.hands.get(p));
                        k++;
                    }
                    forge.ai.rival.RivalLearning.remembers(game);
                    if (won == 2 || lostGames == 2) { System.out.println("PAIR MATCH | " + sides[0].split("\\|")[0] + " | " + sides[1].split("\\|")[0] + " | " + (won == 2 ? "win" : "loss")); }
                }
                System.out.println("PAIR DEATH | " + sides[loser].split("\\|")[0] + " | " + sides[1 - loser].split("\\|")[0] + " | turn " + game.getPhaseHandler().getTurn() + " | " + death.describe());
            }
            }
        }
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
