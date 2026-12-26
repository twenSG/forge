package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCard;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetChoices;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * The opponent brings a big creature back from a graveyard (Reanimate, Animate Dead, Exhume): the moment for Surgical
 * Extraction, Endurance, Tormod's Crypt and the like. Against such a deck the cards that do nothing else wait for it.
 */
final class GraveyardAnswer {
    private static final int BIG = 200; //as evaluateCreature counts: a 2/2 is about 150

    private GraveyardAnswer() {
    }

    /** What to answer the top of the stack with, aimed and ready to cast, or null. */
    static SpellAbility find(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final SpellAbility top = ai.getGame().getStack().isEmpty() ? null : ai.getGame().getStack().peekAbility();
        if (top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)) {
            return null;
        }
        final Card threat = threat(top);
        if (threat == null) {
            return null;
        }
        SpellAbility best = null;
        int least = Integer.MAX_VALUE;
        for (final SpellAbility sa : ComputerUtilAbility.getOriginalAndAltCostAbilities(choices, ai)) {
            final int price = price(sa, threat);
            if (price >= least) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sa.canPlay() && aim(sa, threat)) {
                if (canCast.test(sa)) {
                    if (best != null) {
                        best.resetTargets();
                    }
                    best = sa;
                    least = price;
                } else {
                    sa.resetTargets();
                }
            }
        }
        if (best != null) {
            RivalLog.answer(best.getHostCard(), threat);
        }
        return best;
    }

    /** Cards that only do something to a graveyard are kept against a deck that needs its graveyard. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        if (sa.getHostCard() == null || sa.getHostCard().isCreature() || !hitsGraveyard(sa) || !ai.getGame().getStack().isEmpty()) {
            return false;
        }
        for (final Player opponent : ai.getOpponents()) {
            final DeckReader.Reading reading = DeckReader.read(opponent);
            if (reading.confidence >= 50 && reading.archetype.name.contains("Reanimator")) {
                return true;
            }
        }
        return false;
    }

    /** The creature that comes back, if it is a big one. */
    static Card threat(final SpellAbility top) {
        for (SpellAbility part = top; part != null; part = part.getSubAbility()) {
            Card c = null;
            if (part.getApi() == ApiType.ChangeZone && has(part, "Origin", "Graveyard") && has(part, "Destination", "Battlefield")) {
                if (part.usesTargeting()) {
                    c = first(part.getTargets());
                } else if ("Enchanted".equals(part.getParam("Defined"))) {
                    c = part.getHostCard().getEnchantingCard();
                } else if (part.hasParam("Hidden")) {
                    final CardCollection creatures = CardLists.filter(top.getActivatingPlayer().getCardsIn(ZoneType.Graveyard), CardPredicates.CREATURES);
                    c = creatures.isEmpty() ? null : ComputerUtilCard.getBestCreatureAI(creatures);
                }
            } else if (part.getApi() == ApiType.Attach && part.usesTargeting()) { //Animate Dead as a spell
                c = first(part.getTargets());
            }
            if (c != null && c.isInZone(ZoneType.Graveyard) && c.isCreature() && (c.getCMC() >= 5 || ComputerUtilCard.evaluateCreature(c) >= BIG)) {
                return c;
            }
        }
        return null;
    }

    private static Card first(final TargetChoices targets) {
        return targets == null ? null : targets.getFirstTargetedCard();
    }

    private static boolean has(final SpellAbility sa, final String param, final String value) {
        return sa.getParamOrDefault(param, "").contains(value);
    }

    private static boolean hitsGraveyard(final SpellAbility sa) {
        return (sa.getApi() == ApiType.ChangeZone || sa.getApi() == ApiType.ChangeZoneAll) && has(sa, "Origin", "Graveyard")
                && (has(sa, "Destination", "Exile") || has(sa, "Destination", "Library"));
    }

    /** What enters with a creature (Endurance). */
    private static SpellAbility whenItEnters(final SpellAbility sa) {
        if (!sa.isSpell() || !sa.getHostCard().isCreature()) {
            return null;
        }
        for (final Trigger t : sa.getHostCard().getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination")) && t.getParamOrDefault("ValidCard", "").contains("Self")) {
                final SpellAbility effect = t.ensureAbility();
                if (effect != null && hitsGraveyard(effect)) {
                    return effect;
                }
            }
        }
        return null;
    }

    /** The cheapest answer goes first: a card in play, a card, a card and mana, two cards. */
    private static int price(final SpellAbility sa, final Card threat) {
        if (sa.getHostCard() == null) {
            return Integer.MAX_VALUE;
        }
        if (hitsGraveyard(sa)) {
            return sa.getHostCard().isInPlay() ? 0 : 1;
        }
        final SpellAbility effect = whenItEnters(sa);
        if (effect == null || effect.getApi() != ApiType.ChangeZoneAll) {
            return Integer.MAX_VALUE;
        }
        return sa.isEvoke() ? 3 : 2;
    }

    private static boolean aim(final SpellAbility sa, final Card threat) {
        if (!hitsGraveyard(sa)) {
            return true; //its trigger is aimed when it enters
        }
        if (!sa.usesTargeting()) {
            return sa.getApi() == ApiType.ChangeZoneAll && threat.isValid(sa.getParamOrDefault("ChangeType", "Card"), sa.getActivatingPlayer(), sa.getHostCard(), sa);
        }
        sa.resetTargets();
        if (sa.getApi() == ApiType.ChangeZone ? sa.canTarget(threat) : sa.canTarget(threat.getOwner())) {
            if (sa.getApi() == ApiType.ChangeZone) {
                sa.getTargets().add(threat);
            } else {
                sa.getTargets().add(threat.getOwner());
            }
            return sa.isTargetNumberValid();
        }
        return false;
    }
}
