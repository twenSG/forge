package forge.ai.rival;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.cost.CostReturn;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;

/** Daze and Force of Will: no mana is kept for them, and the Island that goes back to the hand is one that is tapped. */
final class FreeSpells {
    private FreeSpells() {
    }

    /** Whether the AI can cast the counterspell now or later without mana. */
    static boolean isFree(final Player ai, final Card c) {
        if (!c.isInstant() || c.getFirstSpellAbility() == null || c.getFirstSpellAbility().getApi() != ApiType.Counter) {
            return false;
        }
        for (final StaticAbility st : c.getStaticAbilities()) {
            final String cost = st.checkMode(StaticAbilityMode.AlternativeCost) ? st.getParamOrDefault("Cost", "") : "";
            if (cost.startsWith("Return<") && cost.contains("Island")) {
                return ai.getLandsInPlay().anyMatch(l -> l.getType().hasSubtype("Island"));
            }
            if (cost.contains("ExileFromHand<")) {
                return ai.getCardsIn(ZoneType.Hand).anyMatch(o -> !o.equals(c) && !o.isLand() && o.getColor().sharesColorWith(c.getColor()));
            }
        }
        return false;
    }

    /** Lands for the hand: tapped ones first, then those that give the least. Null if it is not about lands. */
    static CardCollection returns(final Player ai, final CardCollection options, final int amount) {
        if (options.size() < amount || !options.allMatch(Card::isLand)) {
            return null;
        }
        final CardCollection sorted = new CardCollection(options);
        sorted.sort((a, b) -> price(a) - price(b));
        return new CardCollection(sorted.subList(0, amount));
    }

    private static int price(final Card land) {
        return (land.isUntapped() ? 10 : 0) + (land.isBasicLand() ? 0 : 1);
    }

    /** In the own turn the mana is for other spells; in the turn of the opponent it is lost if it is not used. */
    static int preference(final Player ai, final SpellAbility sa) {
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasSpecificCostType(CostReturn.class)) {
            return 0;
        }
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean tapped = ai.getLandsInPlay().anyMatch(l -> l.isTapped() && l.getType().hasSubtype("Island"));
        final boolean spells = CardLists.count(ai.getCardsIn(ZoneType.Hand), CardPredicates.NON_LANDS) > 1;
        return phase.isPlayerTurn(ai) && tapped && spells ? 5 : -5;
    }
}
