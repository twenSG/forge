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

    private static final int WORTH_A_LAND = 20; //a card that only draws is about 12

    /**
     * How much a spell has to matter for a counterspell that returns an Island, or -1 for one that does not. The land comes
     * back as the next land drop, so the price is a later land, and the spell that it would have paid for.
     */
    static int priceOfALand(final Player ai, final SpellAbility sa) {
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasSpecificCostType(CostReturn.class)) {
            return -1;
        }
        final boolean own = ai.getGame().getPhaseHandler().isPlayerTurn(ai);
        if (own && ai.getLandsPlayedThisTurn() == 0 && ai.getGame().getPhaseHandler().getPhase().isBefore(forge.game.phase.PhaseType.END_OF_TURN)) {
            return WORTH_A_LAND - 5; //played again at once
        }
        int price = Brain.number("daze.land", WORTH_A_LAND);
        final int lands = ai.getLandsInPlay().size();
        if (ai.getCardsIn(ZoneType.Hand).anyMatch(Card::isLand)) { //that one has to wait now
            price += ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && !c.equals(sa.getHostCard()) && c.getCMC() == lands + 1) ? 20 : 5;
        }
        final boolean tapped = ai.getLandsInPlay().anyMatch(l -> l.isTapped() && l.getType().hasSubtype("Island"));
        if (!tapped && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && !c.equals(sa.getHostCard()) && c.getCMC() == lands && (own || c.isInstant()))) {
            price += 10; //the mana is still wanted this turn
        }
        return price;
    }

    private static final int MANY_SOURCES = 5;

    private static int mana(final Player p, final boolean open) {
        int sources = open ? p.getManaPool().totalMana() : 0;
        for (final Card c : p.getCardsIn(ZoneType.Battlefield)) { //also Lotus Petal and other artifacts
            if (!c.getManaAbilities().isEmpty() && (!open || c.isUntapped() && !(c.isCreature() && c.isSick()))) {
                sources++;
            }
        }
        return sources;
    }

    /** Flusterstorm asks once for each spell of the turn: also for the one that it counters. */
    static int copies(final SpellAbility counter) {
        final Card c = counter.getHostCard();
        return c == null || !c.hasKeyword("Storm") || !counter.isSpell() ? 1 : 1 + c.getGame().getStack().getSpellsCastThisTurn().size();
    }

    /** What the opponent has to pay against the counterspell, or 0 for one that cannot be paid for. */
    private static int tax(final SpellAbility counter) {
        final String cost = counter == null || counter.getApi() != ApiType.Counter ? "" : counter.getParamOrDefault("UnlessCost", "");
        return cost.matches("[1-9]") ? Integer.parseInt(cost) * copies(counter) : 0;
    }

    /** Daze against a player with an untapped land. */
    static boolean canBePaidFor(final SpellAbility counter, final SpellAbility target) {
        final int tax = tax(counter);
        return tax > 0 && target.getActivatingPlayer() != null && mana(target.getActivatingPlayer(), true) >= tax;
    }

    /** Daze against somebody with many lands and mana artifacts: hardly ever good again. */
    static boolean isTooLate(final Player ai, final Card c) {
        final int tax = tax(c.getFirstSpellAbility());
        return tax > 0 && ai.getOpponents().anyMatch(o -> mana(o, false) >= MANY_SOURCES + tax - 1);
    }

    /** The card for Force of Will: a counterspell that comes too late, then what matters least. */
    static CardCollection pitches(final Player ai, final CardCollection options, final int amount, final SpellAbility sa) {
        if (sa == null || sa.getApi() != ApiType.Counter || options.size() < amount || !options.allMatch(c -> c.isInZone(ZoneType.Hand))) {
            return null;
        }
        final CardCollection sorted = new CardCollection(options);
        sorted.sort((a, b) -> value(ai, a) - value(ai, b));
        return new CardCollection(sorted.subList(0, amount));
    }

    private static int value(final Player ai, final Card c) {
        return isTooLate(ai, c) ? -1 : c.getFirstSpellAbility() != null && c.getFirstSpellAbility().getApi() == ApiType.Counter ? 60 : Rival.importance(ai, c);
    }
}
