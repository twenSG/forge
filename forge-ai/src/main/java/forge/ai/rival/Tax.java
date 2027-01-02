package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * Daze, Spell Pierce, Flusterstorm: "counter it unless you pay". A fetch land in response finds the land that pays. The original
 * AI only looks at the mana that it has when the counterspell resolves.
 */
final class Tax {
    private static final int LIFE = 2;

    private Tax() {
    }

    /** The mana that is missing for the counterspell on top that aims at a spell of the AI, or 0. */
    private static int missing(final Player ai) {
        for (final SpellAbilityStackInstance item : ai.getGame().getStack()) {
            final SpellAbility sa = item.getSpellAbility();
            if (sa.getActivatingPlayer() == ai) {
                if (sa.isActivatedAbility()) {
                    continue; //the fetch land itself
                }
                return 0;
            }
            if (sa.getApi() != ApiType.Counter || !sa.hasParam("UnlessCost") || !sa.getActivatingPlayer().isOpponentOf(ai)) {
                return 0;
            }
            final SpellAbility target = sa.getTargets().getFirstTargetedSpell();
            final String cost = sa.getParam("UnlessCost");
            if (target == null || target.getActivatingPlayer() != ai || !target.isCounterableBy(sa) || !cost.matches("\\d+|X|Y")) {
                return 0;
            }
            final int tax = AbilityUtils.calculateAmount(sa.getHostCard(), cost, sa);
            return Math.max(0, tax - ai.getManaPool().totalMana() - ComputerUtilMana.getAvailableManaEstimate(ai, false));
        }
        return 0;
    }

    /** A land that gives mana in the turn in which it comes. */
    private static boolean isReady(final Card c) {
        return c.isLand() && !c.isCreature() && !c.getManaAbilities().isEmpty()
                && !c.getReplacementEffects().anyMatch(r -> "Card.Self".equals(r.getParam("ValidCard")) && "Battlefield".equals(r.getParam("Destination")));
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (ai.getGame().getStack().isEmpty()) {
            return null;
        }
        final int missing = missing(ai);
        if (missing == 0) {
            return null;
        }
        final CardCollectionView ready = CardLists.filter(ai.getCardsIn(ZoneType.Library), Tax::isReady);
        final CardCollection lands = new CardCollection();
        SpellAbility first = null;
        for (final SpellAbility sa : choices) {
            if (!Timing.isFetch(sa) || !sa.hasParam("ChangeType") || sa.getPayCosts().hasManaCost() || lands.contains(sa.getHostCard())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (ready.anyMatch(c -> c.isValid(sa.getParam("ChangeType").split(","), ai, sa.getHostCard(), sa)) && canCast.test(sa)) {
                lands.add(sa.getHostCard());
                first = first == null ? sa : first;
            }
        }
        if (first == null || lands.size() < missing || ready.size() < missing || ai.getLife() < LIFE + missing) {
            return null;
        }
        RivalLog.time("to pay for the counterspell", first.getHostCard());
        return first;
    }

    /** The land must be able to pay. */
    static Card search(final Player ai, final CardCollectionView options) {
        if (ai.getGame().getStack().isEmpty() || missing(ai) == 0) {
            return null;
        }
        final CardCollection ready = CardLists.filter(options, Tax::isReady);
        final Card best = ready.isEmpty() ? null : FetchedLand.search(ai, ready);
        return best != null || ready.isEmpty() ? best : ready.getFirst();
    }
}
