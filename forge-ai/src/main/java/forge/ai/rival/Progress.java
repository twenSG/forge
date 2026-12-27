package forge.ai.rival;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * No loop without a result: an ability that was used a few times in a turn, and nothing that counts is different from
 * before (Grim Monolith taps and untaps), has to wait for the next turn. More mana only counts up to a limit.
 */
final class Progress {
    private static final int WITHOUT_RESULT = 4, MANA = 20;

    private static final class Turn {
        int turn = -1;
        String table = "";
        /** How often each ability was used when the table was different for the last time. */
        final Map<String, Integer> uses = new HashMap<>();
    }

    private static final Map<Player, Turn> TURNS = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    private Progress() {
    }

    /** What a loop is for: damage, cards, permanents, or mana for a big spell. */
    static String table(final Player ai, final int mana) {
        final StringBuilder text = new StringBuilder();
        for (final Player p : ai.getGame().getPlayers()) {
            int power = 0;
            for (final Card c : p.getCreaturesInPlay()) {
                power += c.getNetPower();
            }
            text.append(p.getLife()).append(' ').append(p.getCardsIn(ZoneType.Library).size()).append(' ').append(p.getCardsIn(ZoneType.Hand).size()).append(' ')
                    .append(p.getCardsIn(ZoneType.Battlefield).size()).append(' ').append(power).append('|');
        }
        return text.append(Math.min(mana, ai.getManaPool().totalMana())).toString();
    }

    static boolean isMissing(final Player ai, final SpellAbility sa) {
        final int uses = sa.isActivatedAbility() && !sa.isManaAbility() ? sa.getActivationsThisTurn() : 0;
        if (uses < 2) {
            return false;
        }
        final Turn now = TURNS.computeIfAbsent(ai, p -> new Turn());
        final int turn = ai.getGame().getPhaseHandler().getTurn();
        final String table = table(ai, MANA);
        if (now.turn != turn || !now.table.equals(table)) {
            now.turn = turn;
            now.table = table;
            now.uses.clear();
        }
        return uses - now.uses.computeIfAbsent(sa.getHostCard().getId() + " " + sa.getDescription(), k -> uses) >= WITHOUT_RESULT;
    }
}
