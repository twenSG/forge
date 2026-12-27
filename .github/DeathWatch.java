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
    private Player open;
    private String openKey;
    private int openAmount;

    DeathWatch(final Game game0) { game = game0; }

    private Player find(final int id) {
        for (final Player p : game.getRegisteredPlayers()) { if (p.getId() == id) { return p; } }
        return null;
    }

    private void add(final Player p, final String key, final int n) {
        lost.computeIfAbsent(p, k -> new TreeMap<>()).merge(key, n, Integer::sum);
        last.put(p, key);
    }

    private void flush() {
        if (open != null) { add(open, openKey, openAmount); open = null; }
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
                flush();
                final GameEventPlayerLivesChanged e = (GameEventPlayerLivesChanged) event;
                if (e.newLives() >= e.oldLives()) { return; }
                open = find(e.player().getId());
                openAmount = e.oldLives() - e.newLives();
                openKey = "own:cost";
                final SpellAbility sa = game.getStack().isResolving() ? game.getStack().peekAbility() : null;
                if (sa != null && sa.getHostCard() != null) {
                    openKey = (open.equals(sa.getActivatingPlayer()) ? "own:" : "") + sa.getHostCard().getName();
                }
            } else if (event instanceof GameEventCardChangeZone) {
                final GameEventCardChangeZone e = (GameEventCardChangeZone) event;
                if (e.from() == null || e.to() == null || e.from().zoneType() != ZoneType.Library || e.to().zoneType() != ZoneType.Graveyard && e.to().zoneType() != ZoneType.Exile) { return; }
                count(milled, find(e.from().player().getId()));
            } else if (event instanceof GameEventPlayerPoisoned) {
                count(poison, find(((GameEventPlayerPoisoned) event).receiver().getId()));
            } else if (event instanceof GameEventPlayerDamaged) {
                final GameEventPlayerDamaged e = (GameEventPlayerDamaged) event;
                final CardView source = e.source();
                if (open != null && source != null) {
                    final Card c = game.findByView(source);
                    final boolean own = c != null && open.equals(c.getController());
                    add(open, (own ? "own:" : "") + source.getName() + (c != null && c.isToken() ? " token" : ""), e.amount());
                    open = null;
                }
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
            for (final Card c : p.getCardsIn(ZoneType.Hand)) { hand.append(hand.length() == 0 ? "" : ", ").append(c.getName()); }
            int lands = 0;
            for (final Card c : p.getCardsIn(ZoneType.Battlefield)) { if (c.isLand()) { lands++; } }
            final StringBuilder cards = new StringBuilder();
            for (final Map.Entry<String, Integer> e : lost.getOrDefault(p, new TreeMap<>()).entrySet()) {
                cards.append(cards.length() == 0 ? "" : ", ").append(e.getKey()).append(':').append(e.getValue());
            }
            return reason + " | " + last.get(p) + " | " + cards + " | lands " + lands + " hand " + hand;
        }
        return "none";
    }
}
