import java.util.*;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.event.*;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** What a player dies to: the cards that took the life, the last one of them, and the answers that stayed in the hand. */
public final class DeathWatch {
    private final Game game;
    private final Map<Player, Map<String, Integer>> lost = new HashMap<>();
    private final Map<Player, String> last = new HashMap<>();
    /** Library to graveyard or exile, and poison: by what. */
    private final Map<Player, Map<String, Integer>> milled = new HashMap<>(), poison = new HashMap<>();
private final Map<Player, List<Object[]>> open = new HashMap<>();

    DeathWatch(final Game game0) { game = game0; }

    /** The hands at the start of the first turn, after the mulligans. */
    final Map<Player, String> hands = new HashMap<>();

    /** What player A has at the end of each turn. */
    final List<String> ends = new ArrayList<>();

    private static String names(final Iterable<Card> cards) {
        final Map<String, Integer> n = new TreeMap<>();
        for (final Card c : cards) { n.merge(c.getName() + (c.isInPlay() && c.isTapped() ? "(T)" : ""), 1, Integer::sum); }
        final StringBuilder s = new StringBuilder();
        n.forEach((k, v) -> s.append(v > 1 ? v + "x " : "").append(k).append("; "));
        return s.toString();
    }

    @Subscribe
    public void begins(final GameEventTurnBegan e) {
        final Player a = game.getRegisteredPlayers().get(0);
        ends.add("T" + (game.getPhaseHandler().getTurn() - 1) + " HAND " + names(a.getCardsIn(ZoneType.Hand)) + " PLAY " + names(a.getCardsIn(ZoneType.Battlefield)) + " YARD " + names(a.getCardsIn(ZoneType.Graveyard)));
        if (!hands.isEmpty()) { return; }
        for (final Player p : game.getRegisteredPlayers()) {
            final StringBuilder s = new StringBuilder(game.getStartingPlayer() == p ? "play" : "draw");
            int lands = 0;
            for (final Card c : p.getCardsIn(ZoneType.Hand)) { lands += c.isLand() ? 1 : 0; }
            s.append(" | ").append(p.getCardsIn(ZoneType.Hand).size()).append(" | ").append(lands).append(" | ");
            for (final Card c : p.getCardsIn(ZoneType.Hand)) { s.append(c.getName()).append("; "); }
            for (final Card c : p.getCardsIn(ZoneType.Battlefield)) { s.append(c.getName()).append("; "); } //a Leyline from the opening hand
            hands.put(p, s.toString());
        }
    }

    /** Turns on which a player had enough for a kill at the start of combat (attackers less one for each blocker, and burn): what became of it. */
    final List<Object[]> kills = new ArrayList<>();
    private Object[] chance;

    private static int power(final Card c) { return Math.max(0, c.getNetCombatDamage()) * (c.hasKeyword(forge.game.keyword.Keyword.DOUBLE_STRIKE) ? 2 : 1); }

    @Subscribe
    public void combat(final GameEventTurnPhase e) {
        try {
            final int turn = game.getPhaseHandler().getTurn();
            if (chance != null && turn != (Integer) chance[2]) { kills.add(chance); chance = null; }
            if (e.phase() != forge.game.phase.PhaseType.COMBAT_BEGIN || chance != null) { return; }
            final Player p = find(e.playerTurn().getId());
            final Player o = p == null ? null : p.getSingleOpponent();
            if (o == null) { return; }
            final List<Card> blockers = new ArrayList<>();
            for (final Card c : o.getCreaturesInPlay()) { if (!c.isTapped()) { blockers.add(c); } }
            final List<Integer> blocked = new ArrayList<>();
            int sure = 0;
            for (final Card c : p.getCreaturesInPlay()) {
                if (!forge.game.combat.CombatUtil.canAttack(c, o)) { continue; }
                boolean can = false;
                for (final Card b : blockers) { can |= forge.game.combat.CombatUtil.canBlock(c, b); }
                if (can) { blocked.add(power(c)); } else { sure += power(c); }
            }
            blocked.sort(Collections.reverseOrder());
            for (int i = blockers.size(); i < blocked.size(); i++) { sure += blocked.get(i); }
            final int burn = forge.ai.ComputerUtil.possibleNonCombatDamage(p, o);
            if (sure + burn < o.getLife()) { return; }
            chance = new Object[] {p, sure >= o.getLife() ? "attack" : burn >= o.getLife() ? "burn" : "both", turn,
                    "life " + o.getLife() + " sure " + sure + " burn " + burn + " own " + p.getLife() + " | " + names(p.getCreaturesInPlay()) + " | " + names(o.getCreaturesInPlay()) + " | " + names(p.getCardsIn(ZoneType.Hand))};
        } catch (RuntimeException x) {
            System.out.println("ERROR kills " + x);
        }
    }

    private Player find(final int id) {
        for (final Player p : game.getRegisteredPlayers()) { if (p.getId() == id) { return p; } }
        return null;
    }

    private void add(final Player p, final String key, final int n) {
        lost.computeIfAbsent(p, k -> new TreeMap<>()).merge(key, n, Integer::sum);
        last.put(p, key);
    }

    private void flush() {
        open.forEach((p, l) -> l.forEach(x -> add(p, (String) x[0], (Integer) x[1])));
        open.clear();
    }

    private void count(final Map<Player, Map<String, Integer>> in, final Player p) {
        if (p == null) { return; }
        final SpellAbility sa = game.getStack().isResolving() ? game.getStack().peekAbility() : null;
        final String key = sa == null || sa.getHostCard() == null ? "combat or cost" : (p.equals(sa.getActivatingPlayer()) ? "own:" : "") + sa.getHostCard().getName();
        in.computeIfAbsent(p, k -> new TreeMap<>()).merge(key, 1, Integer::sum);
    }

    private static String most(final Map<String, Integer> by) {
        String best = "?";
        int n = 0;
        for (final Map.Entry<String, Integer> e : by == null ? Collections.<String, Integer>emptyMap().entrySet() : by.entrySet()) {
            if (e.getValue() > n) { n = e.getValue(); best = e.getKey(); }
        }
        return best;
    }

    @Subscribe
    public void receive(final GameEvent event) {
        try {
            if (event instanceof GameEventPlayerLivesChanged) {
                final GameEventPlayerLivesChanged e = (GameEventPlayerLivesChanged) event;
                if (e.newLives() >= e.oldLives()) { return; }
                final Player p = find(e.player().getId());
                final SpellAbility sa = game.getStack().isResolving() ? game.getStack().peekAbility() : null;
                final String by = sa == null || sa.getHostCard() == null ? "own:cost" : (p.equals(sa.getActivatingPlayer()) ? "own:" : "") + sa.getHostCard().getName();
                //damage comes as an event of its own after this one, which says from what
                open.computeIfAbsent(p, k -> new ArrayList<>()).add(new Object[] {by, e.oldLives() - e.newLives()});
            } else if (event instanceof GameEventCardChangeZone) {
                final GameEventCardChangeZone e = (GameEventCardChangeZone) event;
                if (e.from() == null || e.to() == null || e.from().zoneType() != ZoneType.Library || e.to().zoneType() != ZoneType.Graveyard && e.to().zoneType() != ZoneType.Exile) { return; }
                count(milled, find(e.from().player().getId()));
            } else if (event instanceof GameEventPlayerPoisoned) {
                count(poison, find(((GameEventPlayerPoisoned) event).receiver().getId()));
            } else if (event instanceof GameEventPlayerDamaged) {
                final GameEventPlayerDamaged e = (GameEventPlayerDamaged) event;
                final Player p = find(e.target().getId());
                final List<Object[]> changes = open.getOrDefault(p, new ArrayList<>());
                for (final Iterator<Object[]> i = changes.iterator(); i.hasNext();) {
                    if ((Integer) i.next()[1] == e.amount()) { i.remove(); break; }
                }
                final Card c = e.source() == null ? null : game.findByView(e.source());
                final boolean own = c != null && p.equals(c.getController());
                add(p, (own ? "own:" : "") + (c == null ? "?" : c.getName()) + (c != null && c.isToken() ? " token" : ""), e.amount());
            } else if (event instanceof GameEventTurnPhase) {
                flush();
            }
        } catch (final RuntimeException e) {
            System.out.println("ERROR DeathWatch " + e);
        }
    }

    /** loser reason | last | card:life, ... | what stayed in the hand, with the lands of the loser */
    String describe() {
        flush();
        if (game.getOutcome() == null || game.getOutcome().isDraw()) { return "none"; }
        for (final Player p : game.getRegisteredPlayers()) {
            if (game.getOutcome().isWinner(p.getRegisteredPlayer())) { continue; }
            String reason = p.getOutcome() == null ? "?" : p.getOutcome().lossState + (p.getOutcome().loseConditionSpell == null ? "" : ":" + p.getOutcome().loseConditionSpell);
            if (reason.startsWith("Milled")) { reason += ":" + most(milled.get(p)); }
            if (reason.startsWith("Poisoned")) { reason += ":" + most(poison.get(p)); }
            for (final Player o : game.getRegisteredPlayers()) {
                if (o != p && o.getOutcome() != null && o.getOutcome().altWinSourceName != null) { reason += ":" + o.getOutcome().altWinSourceName; }
            }
            final StringBuilder hand = new StringBuilder();
            for (final Card c : p.getCardsIn(ZoneType.Hand)) { hand.append(hand.length() == 0 ? "" : "; ").append(c.getName()).append(p.isCardInPlay(c.getName()) ? "*" : ""); }
            int lands = 0;
            for (final Card c : p.getCardsIn(ZoneType.Battlefield)) { if (c.isLand()) { lands++; } }
            final StringBuilder cards = new StringBuilder();
            for (final Map.Entry<String, Integer> e : lost.getOrDefault(p, new TreeMap<>()).entrySet()) {
                cards.append(cards.length() == 0 ? "" : "; ").append(e.getKey()).append(':').append(e.getValue());
            }
            return reason + " | " + last.get(p) + " | " + cards + " | lands " + lands + " hand " + hand;
        }
        return "none";
    }
}
