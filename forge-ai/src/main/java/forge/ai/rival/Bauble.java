package forge.ai.rival;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.ai.ability.DigAi;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.card.CounterEnumType;
import forge.game.cost.CostSacrifice;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * Mishra's Bauble: a free card that also feeds the graveyard. With a fetch land it looks at the own library: a good card is
 * drawn in the next upkeep, a bad one is shuffled away. An artifact that other cards count stays in play.
 */
final class Bauble {
    private static final int LIFE_FOR_A_FETCH = 4;

    /** The own card that it looked at. It only counts while it is still on top. Weak, so that no old game stays in memory. */
    private static volatile WeakReference<Card> seen = new WeakReference<>(null);

    private Bauble() {
    }

    /** Tap and sacrifice it, look at a library, draw later. */
    private static boolean isLook(final SpellAbility sa) {
        if (sa.getApi() != ApiType.PeekAndReveal || !sa.isActivatedAbility() || !sa.usesTargeting() || sa.getPayCosts() == null
                || !sa.getPayCosts().hasSpecificCostType(CostSacrifice.class) || !sa.getPayCosts().getTotalMana().isZero()) {
            return false;
        }
        final SpellAbility later = sa.getSubAbility();
        final SpellAbility draw = later == null || later.getApi() != ApiType.DelayedTrigger ? null : later.getAdditionalAbility("Execute");
        return draw != null && draw.getApi() == ApiType.Draw;
    }

    private static boolean isBauble(final Card c) {
        return c != null && c.isArtifact() && c.getCMC() == 0 && c.getSpellAbilities().anyMatch(Bauble::isLook);
    }

    private static boolean isCast(final SpellAbility sa) {
        return sa.isSpell() && sa.getHostCard() != null && sa.getHostCard().isInZone(ZoneType.Hand) && isBauble(sa.getHostCard());
    }

    /** What the original AI may not do with it, because {@link #next} decides. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        if (Timing.isFetch(sa)) {
            final Card top = known(ai);
            return top != null && isGood(ai, top) && !needsTheFetchNow(ai);
        }
        return (isLook(sa) || isCast(sa)) && !isStormDeck(ai);
    }

    /** The next step in an own main phase, or null. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)
                || ai.getCardsIn(ZoneType.Library).size() < 5) {
            return null;
        }
        final Card top = known(ai);
        if (top != null && !isGood(ai, top) && ai.getLife() >= LIFE_FOR_A_FETCH) {
            for (final SpellAbility sa : choices) {
                if (Timing.isFetch(sa) && castable(ai, sa, canCast)) {
                    seen = new WeakReference<>(null);
                    RivalLog.time("to shuffle away " + top.getName(), sa.getHostCard());
                    return sa;
                }
            }
        }
        if (isStormDeck(ai)) {
            return null; //there it is a spell to count, at the right moment
        }
        final boolean keeps = countsArtifacts(ai) && ai.getCardsIn(ZoneType.Hand).size() > 1;
        for (final SpellAbility sa : choices) {
            if (isLook(sa) && !keeps && castable(ai, sa, canCast)) {
                final boolean own = top == null && hasFetch(ai, choices, canCast) && sa.canTarget(ai);
                Player target = own ? ai : null;
                for (final Player opponent : ai.getOpponents()) {
                    target = target == null && sa.canTarget(opponent) ? opponent : target;
                }
                if (target == null) {
                    continue;
                }
                sa.resetTargets();
                sa.getTargets().add(target);
                if (own) {
                    seen = new WeakReference<>(ai.getCardsIn(ZoneType.Library).getFirst()); //used only after the ability resolved
                }
                RivalLog.time(own ? "on the own library" : "on the opponent", sa.getHostCard());
                return sa;
            }
        }
        if (isCountered(ai) || firstTheCreature(ai)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (isCast(sa) && castable(ai, sa, canCast)) {
                RivalLog.time("cast", sa.getHostCard());
                return sa;
            }
        }
        return null;
    }

    private static boolean castable(final Player ai, final SpellAbility sa, final Predicate<SpellAbility> canCast) {
        sa.setActivatingPlayer(ai);
        return sa.canPlay() && canCast.test(sa);
    }

    private static Card known(final Player ai) {
        final Card c = seen.get();
        return c != null && c.getGame() == ai.getGame() && ai.equals(c.getOwner()) && !ai.getCardsIn(ZoneType.Library).isEmpty()
                && c.equals(ai.getCardsIn(ZoneType.Library).getFirst()) ? c : null;
    }

    private static boolean hasFetch(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (Timing.isFetch(sa) && ai.getLife() >= LIFE_FOR_A_FETCH && castable(ai, sa, canCast)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the AI wants to draw it. */
    private static boolean isGood(final Player ai, final Card c) {
        final int lands = ai.getLandsInPlay().size(), inHand = CardLists.count(ai.getCardsIn(ZoneType.Hand), CardPredicates.LANDS);
        if (c.isLand()) {
            return inHand == 0 && lands < 4;
        }
        if (lands + inHand < 2) {
            return c.getCMC() <= 1 && c.getFirstSpellAbility() != null && Rival.looksForCards(c.getFirstSpellAbility());
        }
        final boolean cheaper = c.hasKeyword(Keyword.DELVE) || c.hasKeyword(Keyword.AFFINITY) || c.hasKeyword(Keyword.IMPROVISE) || c.getName().startsWith("Force of ");
        return (cheaper || c.getCMC() <= lands + inHand + 1) && !DigAi.legendIsAlreadyHere(ai, c, null);
    }

    /** The land that it finds pays for a card in the hand this turn. */
    private static boolean needsTheFetchNow(final Player ai) {
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        return ai.getGame().getPhaseHandler().isPlayerTurn(ai) && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && c.getCMC() == mana + 1);
    }

    /** Prowess, or Dragon's Rage Channeler: the creature first, then the free spell. */
    private static boolean firstTheCreature(final Player ai) {
        if (ai.getCreaturesInPlay().anyMatch(Bauble::likesSpells)) {
            return false;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        return ai.getGame().getPhaseHandler().is(PhaseType.MAIN1) && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.isCreature() && c.getCMC() <= mana && likesSpells(c));
    }

    private static boolean likesSpells(final Card c) {
        if (c.hasKeyword(Keyword.PROWESS)) {
            return true;
        }
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() == TriggerType.SpellCast && "You".equals(t.getParam("ValidActivatingPlayer"))
                    && t.getParamOrDefault("ValidCard", "").toLowerCase().contains("noncreature")) {
                return true;
            }
        }
        return false;
    }

    /** Chalice of the Void without counters. */
    private static boolean isCountered(final Player ai) {
        return ai.getGame().getCardsIn(ZoneType.Battlefield).anyMatch(c -> c.getName().equals("Chalice of the Void") && c.getCounters(CounterEnumType.CHARGE) == 0);
    }

    private static boolean isStormDeck(final Player ai) {
        return ai.getAllCards().anyMatch(c -> c.hasKeyword(Keyword.STORM));
    }

    private static boolean countsArtifacts(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals("Urza's Saga")) {
                return true;
            }
            for (final String value : c.getSVars().values()) {
                if (value.startsWith("Count$Valid Artifact")) {
                    return true;
                }
            }
        }
        return ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.hasKeyword(Keyword.IMPROVISE) || c.getKeywords(Keyword.AFFINITY).stream().anyMatch(k -> k.getOriginal().toLowerCase().contains("artifact")))
                || ai.getCardsIn(ZoneType.Battlefield).anyMatch(c -> c.getName().equals("Mox Opal")) && CardLists.count(ai.getCardsIn(ZoneType.Battlefield), CardPredicates.ARTIFACTS) == 3;
    }
}
