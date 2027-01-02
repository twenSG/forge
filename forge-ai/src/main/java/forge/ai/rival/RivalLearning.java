package forge.ai.rival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.google.common.eventbus.Subscribe;

import forge.LobbyPlayer;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.game.Game;
import forge.game.GameLogEntryType;
import forge.game.card.Card;
import forge.game.event.GameEvent;
import forge.game.event.GameEventGameOutcome;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Watches a real game between Rival and a person. For each spell of the player it compares the position before with the one
 * two turns later, and at the end it notes who won. It only looks, and what it learns is used from the next game on.
 */
public final class RivalLearning {
    private static final int TURNS = 2;
    private static final int SHORTEST_GAME = 4;

    /** For tests: learn from other AIs too. */
    public static boolean fromAi;

    private static final class Played {
        final String name;
        final int turn, before;

        Played(final String name0, final int turn0, final int before0) {
            name = name0;
            turn = turn0;
            before = before0;
        }
    }

    private final Player rival, player;
    private final List<Played> open = new ArrayList<>();
    private final Map<String, List<Integer>> hurt = new HashMap<>();
    private final Set<String> seen = new TreeSet<>();
    private final List<String> hands = new ArrayList<>();
    private boolean finished;

    private RivalLearning(final Player rival0, final Player player0) {
        rival = rival0;
        player = player0;
    }

    /** At the start of a game. Does nothing if Rival does not play in it. */
    public static void watch(final Game game) {
        try {
            if (game.getPlayers().size() != 2) {
                return;
            }
            for (final Player ai : game.getPlayers()) {
                final Player other = ai.getSingleOpponent();
                if (Rival.plays(ai) && other != null && (fromAi && !Rival.plays(other) || !(other.getLobbyPlayer() instanceof LobbyPlayerAi))) {
                    game.subscribeToEvents(new RivalLearning(ai, other));
                }
            }
        } catch (final RuntimeException | LinkageError e) {
            Rival.failed(e);
        }
    }

    /** For tests of a match between AIs: what each has seen of the other. */
    public static void remembers(final Game game) {
        for (final Player p : game.getRegisteredPlayers()) {
            DeckReader.remember(p);
        }
    }

    @Subscribe
    public void receiveGameEvent(final GameEvent event) {
        if (finished || Rival.isOff()) {
            return;
        }
        try {
            if (event instanceof GameEventSpellAbilityCast) {
                cast((GameEventSpellAbilityCast) event);
            } else if (event instanceof GameEventTurnBegan) {
                hand("turn " + (((GameEventTurnBegan) event).turnNumber() - 1));
                close(((GameEventTurnBegan) event).turnNumber(), false);
            } else if (event instanceof GameEventGameOutcome) {
                finished = true;
                hand("the end");
                show();
                DeckReader.remember(player);
                finish(((GameEventGameOutcome) event).lastTurnNumber());
            }
        } catch (final RuntimeException | LinkageError e) {
            finished = true; //nothing is learned from this game
            Rival.failed(e);
        }
    }

    /** Kept until the game is over: nobody sees it before. */
    private void hand(final String when) {
        final Map<String, Integer> cards = new java.util.TreeMap<>();
        for (final Card c : rival.getCardsIn(ZoneType.Hand)) {
            cards.merge(c.getName(), 1, Integer::sum);
        }
        final StringBuilder text = new StringBuilder();
        cards.forEach((name, n) -> text.append(text.length() == 0 ? "" : ", ").append(n > 1 ? n + " " : "").append(name));
        hands.add("Hand of Rival after " + when + ": " + (text.length() == 0 ? "empty" : text) + " (" + rival.getLandsInPlay().size() + " lands in play)");
    }

    /** In the log of the finished game, so that a player can see (and report) why Rival did nothing. */
    private void show() {
        for (final String line : hands) {
            rival.getGame().getGameLog().add(GameLogEntryType.INFORMATION, line);
        }
    }

    private void cast(final GameEventSpellAbilityCast event) {
        if (event.sa() == null || !event.sa().isSpell() || event.sa().getHostCard() == null) {
            return;
        }
        final Card c = rival.getGame().findByView(event.sa().getHostCard());
        if (c == null || c.isToken() || c.isCopiedSpell() || c.isFaceDown() || !player.equals(c.getOwner()) || !player.equals(c.getController())) {
            return;
        }
        final String name = DeckReader.name(c);
        seen.add(name);
        open.add(new Played(name, rival.getGame().getPhaseHandler().getTurn(), position() - VALUE_IN_HAND));
    }

    private void close(final int turn, final boolean all) {
        if (open.isEmpty()) {
            return;
        }
        final int now = position();
        for (final java.util.Iterator<Played> i = open.iterator(); i.hasNext();) {
            final Played p = i.next();
            if (all || turn >= p.turn + TURNS) {
                hurt.computeIfAbsent(p.name, n -> new ArrayList<>()).add(Math.max(-300, Math.min(300, p.before - now)));
                i.remove();
            }
        }
    }

    private void finish(final int lastTurn) {
        final LobbyPlayer winner = rival.getGame().getOutcome() == null ? null : rival.getGame().getOutcome().getWinningLobbyPlayer();
        if (winner == null || lastTurn < SHORTEST_GAME || seen.isEmpty()) {
            return;
        }
        Lessons.learn(hurt, seen, winner.equals(player.getLobbyPlayer()));
        RivalLog.learned(seen);
    }

    //---- how good the position is for Rival

    private static final int VALUE_IN_HAND = 45;

    private int position() {
        return side(rival) - side(player);
    }

    static int side(final Player p) {
        int result = 8 * Math.max(0, Math.min(40, p.getLife())) + VALUE_IN_HAND * p.getCardsIn(ZoneType.Hand).size();
        for (final Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (c.isCreature()) {
                result += ComputerUtilCard.evaluateCreature(c) / 2;
            } else if (c.isLand()) {
                result += 35;
            } else {
                result += 40 + 12 * c.getCMC();
            }
        }
        return result;
    }
}
