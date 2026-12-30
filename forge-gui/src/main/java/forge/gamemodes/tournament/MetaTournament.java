package forge.gamemodes.tournament;

import forge.LobbyPlayer;
import forge.ai.LobbyPlayerAi;
import forge.deck.Deck;
import forge.deck.MetaDeckPack;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameOutcome;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.GameView;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.gamemodes.match.HostedMatch;
import forge.gamemodes.tournament.Tournament.AiMatches;
import forge.gamemodes.tournament.Tournament.BetweenRounds;
import forge.gamemodes.tournament.Tournament.Decided;
import forge.gamemodes.tournament.Tournament.MatchShape;
import forge.gamemodes.tournament.Tournament.Saved;
import forge.gamemodes.tournament.Tournament.Settings;
import forge.gamemodes.tournament.Tournament.Structure;
import forge.gamemodes.tournament.TournamentView.LogKind;
import forge.gamemodes.tournament.TournamentView.LogLine;
import forge.gamemodes.tournament.TournamentView.Standing;
import forge.gamemodes.tournament.system.TournamentPairing;
import forge.gui.GuiBase;
import forge.localinstance.properties.ForgeConstants;
import forge.player.GamePlayerUtil;
import forge.util.FileSection;
import forge.util.FileUtil;
import forge.util.Localizer;
import forge.util.NameGenerator;

import org.apache.commons.lang3.StringUtils;
import org.tinylog.Logger;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * A constructed tournament of the player against the AI with recent meta decks: Swiss rounds, and a top cut after them for the
 * best players. Pairings, results and standings come from {@link Tournament}. The opponent's deck is drawn when they are met.
 * It is saved after each game, as plain text. A match that was left goes on with its next game.
 */
public final class MetaTournament {
    /** The events on offer. cut is the size of the top cut, 0 for none. */
    public enum Preset {
        WEEKLY("lblTourneyWeekly", 3, 0),
        STORE("lblTourneyStore", 4, 4),
        REGIONAL("lblTourneyRegional", 5, 8),
        OPEN("lblTourneyOpen", 8, 8);

        private final String key;
        public final int rounds, cut;

        Preset(final String key0, final int rounds0, final int cut0) {
            key = key0;
            rounds = rounds0;
            cut = cut0;
        }

        public String getEventName() {
            return Localizer.getInstance().getMessage(key);
        }

        @Override
        public String toString() {
            return getEventName() + " - " + describe(rounds, cut);
        }
    }

    public enum Award {
        CHAMPION("lblTourneyAwardChampion"), FINALIST("lblTourneyAwardFinalist"), SEMIFINALIST("lblTourneyAwardSemifinalist"),
        TOP_CUT("lblTourneyAwardTopCut"), UNDEFEATED("lblTourneyAwardUndefeated");

        private final String key;

        Award(final String key0) {
            key = key0;
        }

        @Override
        public String toString() {
            return Localizer.getInstance().getMessage(key);
        }
    }

    public record Trophy(String date, Award award, String event, String format, String record, String deck) { }

    public static final int MIN_ROUNDS = 3, MAX_ROUNDS = 8;
    private static final int HUMAN = 0;
    private static final int MOST_PLAYERS = 64;

    private static MetaTournament current;
    private static boolean loaded;

    private final String event, format;
    private final int games, cut;
    private final Deck userDeck;
    private Tournament swiss;
    /** Null until the top cut starts. */
    private Tournament top;
    /** The Swiss entrant behind each entrant of the top cut. */
    private final List<Integer> topEntrants = new ArrayList<>();
    /** The decks of the opponents met so far, by Swiss entrant. */
    private final Map<Integer, Deck> decks = new TreeMap<>();
    private HostedMatch hostedMatch;
    private TournamentPairing hostedPairing;
    /** The finished games of the match that is not over, in order: W for the player, L for the opponent. */
    private String played = "";

    private MetaTournament(final String event0, final String format0, final int games0, final int cut0, final Deck userDeck0) {
        event = event0;
        format = format0;
        games = games0;
        cut = cut0;
        userDeck = userDeck0;
    }

    /** The players of a tournament: one more round for twice as many, so that one player at most stays undefeated. */
    public static int playersFor(final int rounds) {
        return Math.min(MOST_PLAYERS, 1 << rounds);
    }

    public static String describe(final int rounds, final int cut) {
        final Localizer localizer = Localizer.getInstance();
        final String text = localizer.getMessage("lblTourneyFieldAndRounds", playersFor(rounds), rounds);
        return cut == 0 ? text : text + " + " + localizer.getMessage("lblTourneyTop", cut);
    }

    /** games is the most games in a match: 1 or 3. */
    public static MetaTournament start(final String event, final String format, final int rounds, final int cut, final int games, final Deck userDeck) {
        final MetaTournament t = new MetaTournament(event, format, games, cut, new Deck(userDeck));
        final List<String> names = new ArrayList<>();
        names.add(getHumanPlayer().getName());
        while (names.size() < playersFor(rounds)) {
            names.add(NameGenerator.getRandomName("Any", "Generic", new ArrayList<>(names))); //it adds the name to the list it is given
        }
        t.swiss = new Tournament(event, t.settings(Structure.SWISS, rounds), names, 1);
        current = t;
        loaded = true;
        t.save();
        return t;
    }

    private Settings settings(final Structure structure, final int rounds) {
        return new Settings(structure, rounds, games, AiMatches.WEIGHTED, BetweenRounds.LOCKED, MatchShape.ONE_V_ONE, Tournament.GauntletLoss.ENDS);
    }

    /** The running tournament, or null. */
    public static MetaTournament get() {
        if (!loaded) {
            loaded = true;
            final File file = saveFile();
            if (file.exists()) {
                try {
                    current = load(FileUtil.readFile(file));
                } catch (RuntimeException e) {
                    Logger.error(e, "Could not load the tournament");
                }
            }
        }
        return current;
    }

    public static void drop() {
        current = null;
        loaded = true;
        saveFile().delete();
    }

    public String getEvent() {
        return event;
    }

    public String getFormat() {
        return format;
    }

    public Deck getUserDeck() {
        return userDeck;
    }

    private Tournament stage() {
        return top == null ? swiss : top;
    }

    private int swissEntrant(final int entrant) {
        return top == null ? entrant : topEntrants.get(entrant);
    }

    /** Seeded, so that a player is as good after loading as before. */
    private double strength(final int entrant) {
        return new Random(swiss.save().seed() * 31 + swissEntrant(entrant)).nextDouble();
    }

    /** The name of the round to be played, such as "Round 2 of 4" or "Semifinal". */
    public String getRoundName() {
        final Localizer localizer = Localizer.getInstance();
        final TournamentView view = stage().view();
        if (top == null) {
            return localizer.getMessage("lblTourneyRoundOf", view.round(), view.rounds());
        }
        return switch (view.rounds() - view.round()) {
            case 0 -> localizer.getMessage("lblTourneyFinal");
            case 1 -> localizer.getMessage("lblTourneySemifinal");
            default -> localizer.getMessage("lblTourneyQuarterfinal");
        };
    }

    public String getRecord() {
        final Standing s = swissStanding();
        return s.wins() + "-" + s.losses();
    }

    private Standing swissStanding() {
        for (final Standing s : swiss.view().standings()) {
            if (s.entrant() == HUMAN) {
                return s;
            }
        }
        throw new IllegalStateException();
    }

    private static int opponentOf(final TournamentPairing pairing) {
        final List<Integer> who = Tournament.entrants(pairing);
        return who.get(0) == HUMAN ? who.get(1) : who.get(0);
    }

    public String getOpponentName() {
        final TournamentPairing pairing = stage().pairingOf(HUMAN);
        return pairing == null ? "" : stage().view().entrants().get(opponentOf(pairing)).name();
    }

    public String getStandingsText() {
        final StringBuilder sb = new StringBuilder();
        final Localizer localizer = Localizer.getInstance();
        final TournamentView view = swiss.view();
        if (top != null) {
            final TournamentView topView = top.view();
            sb.append(localizer.getMessage("lblTourneyTop", cut)).append("\n");
            for (final List<TournamentView.Match> round : topView.schedule()) {
                for (final TournamentView.Match m : round) {
                    sb.append(topView.entrants().get(m.players().get(0)).name());
                    sb.append(m.winner() < 0 ? " vs " : " " + m.games().get(0) + "-" + m.games().get(1) + " ");
                    sb.append(topView.entrants().get(m.players().get(1)).name()).append("\n");
                }
                if (!round.isEmpty()) {
                    sb.append("\n");
                }
            }
            sb.append("Swiss\n");
        }
        int place = 0;
        for (final Standing s : view.standings()) {
            place++;
            sb.append(place).append(". ").append(s.entrant() == HUMAN ? "> " : "").append(view.entrants().get(s.entrant()).name())
                    .append("  ").append(s.wins()).append("-").append(s.losses()).append("  (").append(s.omw()).append("%)");
            final Deck met = decks.get(s.entrant());
            if (met != null) {
                sb.append("  ").append(MetaDeckPack.getArchetype(met));
            }
            sb.append("\n");
            if (place == cut) {
                sb.append("----------\n");
            }
        }
        return sb.toString();
    }

    /** Starts the match of this round. Takes a moment, because the opponent's deck is loaded. */
    public void startMatch() {
        pickPairing();
        final int opponent = swissEntrant(opponentOf(hostedPairing));
        Deck deck = decks.get(opponent);
        if (deck == null) {
            final MetaDeckPack pack = MetaDeckPack.get();
            deck = pack == null ? null : pack.getRandomDeck(format, true);
            if (deck == null) {
                throw new IllegalStateException("No meta deck for " + format);
            }
            decks.put(opponent, deck);
            save();
        }
        final RegisteredPlayer human = new RegisteredPlayer(userDeck).setPlayer(getHumanPlayer());
        final List<RegisteredPlayer> players = new ArrayList<>();
        players.add(human);
        players.add(new RegisteredPlayer(deck).setPlayer(GamePlayerUtil.createAiPlayer(swiss.view().entrants().get(opponent).name())));

        final GameRules rules = HostedMatch.getDefaultRules(GameType.Constructed);
        rules.setGamesPerMatch(games);
        rules.setPlayForAnte(false);
        hostedMatch = GuiBase.getInterface().hostMatch();
        hostedMatch.setBeforeMatch(this::goOn);
        hostedMatch.startMatch(rules, null, players, human, GuiBase.getInterface().getNewGuiGame());
    }

    /** Gives a new match the games that were played before the player left it. */
    void goOn(final Match match) {
        for (final char winner : played.toCharArray()) {
            final Game game = match.createGame();
            for (final Player player : game.getPlayers()) {
                if (player.getController().isAI() == (winner == 'W')) {
                    player.concede();
                }
            }
            game.setGameOver(GameEndReason.AllOpponentsLost);
        }
    }

    /** Saves the games of the match so far. The order of all but the last does not matter. */
    public void gameEnded() {
        if (hostedMatch != null) {
            gameEnded(hostedMatch.getMatch());
        }
    }

    void gameEnded(final Match match) {
        if (match.isMatchOver()) {
            return;
        }
        final StringBuilder all = new StringBuilder();
        String last = "";
        for (final GameOutcome outcome : match.getOutcomes()) {
            final RegisteredPlayer winner = outcome.getWinningPlayer();
            if (winner == null) {
                continue; //a drawn game
            }
            final String letter = winner.getPlayer() instanceof LobbyPlayerAi ? "L" : "W";
            if (outcome == match.getLastOutcome()) {
                last = letter;
            } else {
                all.append(letter);
            }
        }
        played = all + last;
        save();
    }

    /** The score of the match that was left, such as "1-0", or an empty text. */
    public String getMatchScore() {
        return played.isEmpty() ? "" : StringUtils.countMatches(played, 'W') + "-" + StringUtils.countMatches(played, 'L');
    }

    void pickPairing() {
        hostedPairing = stage().pairingOf(HUMAN);
    }

    /** Whether the game belongs to the match that {@link #startMatch} started. */
    public static boolean isRound(final GameView game) {
        return current != null && current.hostedMatch != null && current.hostedMatch.getGameView() == game;
    }

    /** What a finished match led to. trophies are the new ones, over says whether the tournament ended for the player. */
    public record Outcome(String text, List<Trophy> trophies, boolean over) { }

    /** Records the player's finished match, decides the others of the round, and saves. */
    public Outcome finishMatch(final boolean won, final int gamesWon, final int gamesLost) {
        hostedMatch = null;
        played = "";
        final int needed = games / 2 + 1;
        final int mine = won ? needed : Math.min(gamesWon, needed - 1);
        final int theirs = won ? Math.min(gamesLost, needed - 1) : needed;
        final boolean first = Tournament.entrants(hostedPairing).get(0) == HUMAN;
        final boolean winnerFirst = first == won;
        stage().report(hostedPairing, winnerFirst ? 0 : 1, first ? List.of(mine, theirs) : List.of(theirs, mine), Decided.PLAYED);
        hostedPairing = null;
        return advance();
    }

    /** Plays the AI's matches until the player has one, or the tournament is over for them. */
    private Outcome advance() {
        final Localizer localizer = Localizer.getInstance();
        final StringBuilder text = new StringBuilder();
        while (true) {
            final Tournament stage = stage();
            while (!stage.isOver() && stage.pairingOf(HUMAN) == null) {
                for (final TournamentPairing pairing : stage.undecided()) {
                    if (!stage.hasHuman(pairing)) {
                        stage.reportWeighted(pairing, this::strength);
                    }
                }
            }
            if (!stage.isOver()) {
                save();
                text.append(localizer.getMessage("lblTourneyNext", getRoundName(), getOpponentName()));
                if (top == null) {
                    text.insert(0, localizer.getMessage("lblTourneyPlaceNow", getRecord(), place()) + "\n\n");
                }
                return new Outcome(text.toString(), new ArrayList<>(), false);
            }
            if (top == null && cut > 0) {
                final int place = place();
                if (place <= cut) {
                    text.append(localizer.getMessage("lblTourneyMadeCut", getRecord(), place, cut)).append("\n\n");
                    startTopCut();
                    continue;
                }
            }
            return finish();
        }
    }

    /** The player's place in the Swiss standings. */
    private int place() {
        int place = 1;
        for (final Standing s : swiss.view().standings()) {
            if (s.entrant() == HUMAN) {
                break;
            }
            place++;
        }
        return place;
    }

    /** On a new installation the player has no name yet. */
    private static LobbyPlayer getHumanPlayer() {
        final LobbyPlayer player = GamePlayerUtil.getGuiPlayer();
        if (player.getName() == null || player.getName().trim().isEmpty()) {
            player.setName("Human");
        }
        return player;
    }

    /** The human comes first in the list of entrants, and the bracket is seeded: the first plays the last. */
    private void startTopCut() {
        final TournamentView view = swiss.view();
        final List<Integer> seeds = new ArrayList<>(); //Swiss entrants
        for (final Standing s : view.standings().subList(0, cut)) {
            seeds.add(s.entrant());
        }
        topEntrants.clear();
        topEntrants.add(HUMAN);
        for (final int entrant : seeds) {
            if (entrant != HUMAN) {
                topEntrants.add(entrant);
            }
        }
        final List<Integer> seating = new ArrayList<>();
        for (final int seed : bracketOrder(cut)) {
            seating.add(topEntrants.indexOf(seeds.get(seed)));
        }
        top = Tournament.fromSaved(new Saved(event, settings(Structure.SINGLE_ELIMINATION, 0), swiss.save().seed() + 1, topNames(), 1, seating,
                new ArrayList<>()));
    }

    private List<String> topNames() {
        final List<String> names = new ArrayList<>();
        for (final int entrant : topEntrants) {
            names.add(swiss.view().entrants().get(entrant).name());
        }
        return names;
    }

    /** The seeds from 0 in the order the bracket pairs them, such as 0 3 1 2. */
    static List<Integer> bracketOrder(final int size) {
        List<Integer> order = new ArrayList<>();
        order.add(0);
        while (order.size() < size) {
            final int next = order.size() * 2;
            final List<Integer> wider = new ArrayList<>();
            for (final int seed : order) {
                wider.add(seed);
                wider.add(next - 1 - seed);
            }
            order = wider;
        }
        return order;
    }

    private Outcome finish() {
        final Localizer localizer = Localizer.getInstance();
        final List<Award> awards = new ArrayList<>();
        final int place = place();
        final String result;
        if (top != null) {
            final TournamentView view = top.view();
            final int left = view.rounds() - top.wins(HUMAN); //rounds the player did not win
            if (view.champion() == HUMAN) {
                awards.add(Award.CHAMPION);
            } else {
                awards.add(left == 1 ? Award.FINALIST : left == 2 && cut > 4 ? Award.SEMIFINALIST : Award.TOP_CUT);
            }
            result = localizer.getMessage("lblTourneyChampionIs", view.entrants().get(view.champion()).name());
        } else {
            if (cut == 0 && place <= 3) {
                awards.add(place == 1 ? Award.CHAMPION : place == 2 ? Award.FINALIST : Award.SEMIFINALIST);
            }
            result = localizer.getMessage("lblTourneyFinalPlace", place, swiss.view().entrants().size());
        }
        if (swissStanding().losses() == 0) {
            awards.add(Award.UNDEFEATED);
        }
        final StringBuilder text = new StringBuilder(result).append("\n").append(localizer.getMessage("lblTourneyRecord", getRecord()));
        final String date = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        final List<Trophy> trophies = new ArrayList<>();
        for (final Award award : awards) {
            final Trophy trophy = new Trophy(date, award, plain(event), format, getRecord(), plain(userDeck.getName()));
            trophies.add(trophy);
            text.append("\n\n").append(localizer.getMessage("lblTourneyYouWon", award));
        }
        if (!trophies.isEmpty()) {
            final List<Trophy> all = getTrophies();
            all.addAll(0, trophies);
            saveTrophies(all);
        }
        drop();
        return new Outcome(text.toString(), trophies, true);
    }

    // ---------------------------------------------------------------- files

    private static File file(final String name) {
        FileUtil.ensureDirectoryExists(ForgeConstants.TOURNAMENT_DIR.userPrefLoc);
        return new File(ForgeConstants.TOURNAMENT_DIR.userPrefLoc + name);
    }

    private static File saveFile() {
        return file("meta-tournament.txt");
    }

    private static File trophyFile() {
        return file("meta-trophies.txt");
    }

    private static String plain(final String text) {
        return text == null ? "" : text.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    /** Newest first. */
    public static List<Trophy> getTrophies() {
        final List<Trophy> trophies = new ArrayList<>();
        final File file = trophyFile();
        if (!file.exists()) {
            return trophies;
        }
        for (final String line : FileUtil.readFile(file)) {
            final String[] f = StringUtils.splitPreserveAllTokens(line, '|');
            try {
                trophies.add(new Trophy(f[0], Award.valueOf(f[1]), f[2], f[3], f[4], f[5]));
            } catch (RuntimeException e) {
                Logger.error(e, "Bad trophy: " + line);
            }
        }
        return trophies;
    }

    private static void saveTrophies(final List<Trophy> trophies) {
        final List<String> lines = new ArrayList<>();
        for (final Trophy t : trophies) {
            lines.add(t.date() + "|" + t.award().name() + "|" + t.event() + "|" + t.format() + "|" + t.record() + "|" + t.deck());
        }
        FileUtil.writeFile(trophyFile(), lines);
    }

    private static void addStage(final List<String> out, final Tournament t) {
        final Saved saved = t.save();
        out.add("seed=" + saved.seed());
        out.add("rounds=" + saved.settings().rounds());
        if (saved.seating() != null) {
            out.add("seating=" + StringUtils.join(saved.seating(), ","));
        }
        for (final LogLine l : saved.results()) {
            out.add("result=" + l.round() + "|" + StringUtils.join(l.players(), ",") + "|" + StringUtils.join(l.games(), ",") + "|" + l.winner()
                    + "|" + l.decided().name());
        }
    }

    List<String> toLines() {
        final List<String> out = new ArrayList<>();
        out.add("@event");
        out.add("name=" + plain(event));
        out.add("format=" + format);
        out.add("games=" + games);
        out.add("cut=" + cut);
        if (!played.isEmpty()) {
            out.add("match=" + played);
        }
        for (final String name : swiss.save().entrants()) {
            out.add("player=" + plain(name));
        }
        out.add("@swiss");
        addStage(out, swiss);
        if (top != null) {
            out.add("@top");
            out.add("entrants=" + StringUtils.join(topEntrants, ","));
            addStage(out, top);
        }
        out.add("@deck " + HUMAN);
        out.addAll(DeckSerializer.serializeDeck(userDeck));
        for (final Map.Entry<Integer, Deck> e : decks.entrySet()) {
            out.add("@deck " + e.getKey());
            out.addAll(DeckSerializer.serializeDeck(e.getValue()));
        }
        return out;
    }

    private void save() {
        FileUtil.writeFile(saveFile(), toLines());
    }

    private static List<Integer> numbers(final String text) {
        final List<Integer> result = new ArrayList<>();
        for (final String n : StringUtils.split(text, ',')) {
            result.add(Integer.parseInt(n));
        }
        return result;
    }

    private static String value(final List<String> lines, final String key) {
        for (final String line : lines) {
            if (line.startsWith(key + "=")) {
                return line.substring(key.length() + 1);
            }
        }
        return null;
    }

    private static List<String> values(final List<String> lines, final String key) {
        final List<String> result = new ArrayList<>();
        for (final String line : lines) {
            if (line.startsWith(key + "=")) {
                result.add(line.substring(key.length() + 1));
            }
        }
        return result;
    }

    private Tournament readStage(final List<String> lines, final Structure structure, final List<String> names) {
        final List<LogLine> results = new ArrayList<>();
        for (final String line : values(lines, "result")) {
            final String[] f = StringUtils.split(line, '|');
            results.add(new LogLine(LogKind.RESULT, Integer.parseInt(f[0]), numbers(f[1]), numbers(f[2]), Integer.parseInt(f[3]), Decided.valueOf(f[4])));
        }
        final String seating = value(lines, "seating");
        return Tournament.fromSaved(new Saved(event, settings(structure, Integer.parseInt(value(lines, "rounds"))), Long.parseLong(value(lines, "seed")),
                names, 1, seating == null ? null : numbers(seating), results));
    }

    static MetaTournament load(final List<String> lines) {
        final Map<String, List<String>> parts = new HashMap<>();
        List<String> part = new ArrayList<>();
        for (final String line : lines) {
            if (line.startsWith("@")) {
                part = new ArrayList<>();
                parts.put(line.substring(1).trim(), part);
            } else {
                part.add(line);
            }
        }
        final List<String> head = parts.get("event");
        final MetaTournament t = new MetaTournament(value(head, "name"), value(head, "format"), Integer.parseInt(value(head, "games")),
                Integer.parseInt(value(head, "cut")), readDeck(parts.get("deck " + HUMAN)));
        final String games = value(head, "match");
        t.played = games != null && games.matches("[WL]+") && games.length() < t.games ? games : "";
        t.swiss = t.readStage(parts.get("swiss"), Structure.SWISS, values(head, "player"));
        final List<String> topPart = parts.get("top");
        if (topPart != null) {
            t.topEntrants.addAll(numbers(value(topPart, "entrants")));
            t.top = t.readStage(topPart, Structure.SINGLE_ELIMINATION, t.topNames());
        }
        for (final Map.Entry<String, List<String>> e : parts.entrySet()) {
            if (e.getKey().startsWith("deck ")) {
                final int entrant = Integer.parseInt(e.getKey().substring(5));
                if (entrant != HUMAN) {
                    t.decks.put(entrant, readDeck(e.getValue()));
                }
            }
        }
        return t;
    }

    private static Deck readDeck(final List<String> lines) {
        final Deck deck = DeckSerializer.fromSections(FileSection.parseSections(lines));
        if (deck == null) {
            throw new IllegalStateException("No deck");
        }
        return deck;
    }
}
