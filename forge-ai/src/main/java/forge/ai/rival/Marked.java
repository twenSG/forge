package forge.ai.rival;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCost;
import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Cards of the current decks that the card scripts mark with AI:RemoveDeck:All: the original AI leaves them in the hand for the
 * whole game (Prismatic Ending in 300 lists of 180 days). Those that need no thought lose the mark, the others are played here.
 */
final class Marked {
    private static final List<String> SIMPLE = Arrays.asList("Nethergoyf", "Sylvan Safekeeper", "Quirion Ranger");
    private static final String ENDING = "Prismatic Ending", SAFEKEEPER = "Sylvan Safekeeper";

    private Marked() {
    }

    /** Whether the original AI may play the card as any other one. More names can come from the brain file (rule list.unmarked). */
    static boolean isSimple(final Card c) {
        return Brain.number("unmarked", 1) > 0 && (SIMPLE.contains(c.getName()) || Brain.names("list.unmarked", c));
    }

    /** Escape asks for many cards of the graveyard, and the Safekeeper for a land: not without a reason. */
    static boolean waits(final SpellAbility sa) {
        final Card c = sa.getHostCard();
        return c != null && (c.getName().equals("Nethergoyf") && !c.isInZone(ZoneType.Hand) || c.getName().equals(SAFEKEEPER) && sa.isActivatedAbility()
                || c.getName().equals("Quirion Ranger") && sa.isActivatedAbility());
    }

    /** Quirion Ranger: the Forest comes back to the hand and is played again, and a creature makes its mana twice. */
    static SpellAbility ranger(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai) || ai.getLandsPlayedThisTurn() > 0) {
            return null;
        }
        final boolean tapped = ai.getLandsInPlay().anyMatch(c -> c.isTapped() && c.getType().hasSubtype("Forest"));
        if (!tapped || !ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand())) {
            return null;
        }
        Card best = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.isTapped() && !c.isSick() && !c.getManaAbilities().isEmpty() && (best == null || c.getCMC() > best.getCMC())) {
                best = c;
            }
        }
        for (final SpellAbility sa : choices) {
            if (best != null && sa.isActivatedAbility() && sa.getHostCard() != null && sa.getHostCard().getName().equals("Quirion Ranger") && sa.getApi() == ApiType.Untap) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canTarget(best) && sa.canPlay() && canCast.test(sa)) {
                    sa.getTargets().add(best);
                    return sa;
                }
            }
        }
        return null;
    }

    /** Nethergoyf in the own main phase, as soon as the graveyard makes it a real creature. */
    static SpellAbility goyf(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (sa.isSpell() && sa.getHostCard() != null && sa.getHostCard().getName().equals("Nethergoyf") && sa.getHostCard().isInZone(ZoneType.Hand)) {
                final java.util.Set<Object> types = new java.util.HashSet<>();
                for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
                    c.getType().getCoreTypes().forEach(types::add);
                }
                sa.setActivatingPlayer(ai);
                if (types.size() >= Brain.number("goyf.types", 2) && sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    /** Prismatic Ending in the own main phase: the best permanent, with the smallest X that reaches it. */
    static SpellAbility ending(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!sa.isSpell() || sa.getHostCard() == null || !sa.getHostCard().getName().equals(ENDING) || !sa.getHostCard().isInZone(ZoneType.Hand)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            sa.setXManaCostPaid(null);
            final int most = Math.min(4, ComputerUtilCost.setMaxXValue(sa, ai, false));
            Card best = null;
            int bestX = 0, bestValue = 0;
            for (int x = 0; x <= most; x++) {
                sa.setXManaCostPaid(x);
                final int colors = ComputerUtilMana.getConvergeCount(sa, ai);
                for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
                    if (c.isLand() || c.getCMC() > colors || !sa.canTarget(c) || c.isCreature() && ComputerUtilCard.isUselessCreature(ai, c)) {
                        continue;
                    }
                    final int value = worth(ai, c) - 4 * x;
                    if (value > bestValue) {
                        best = c;
                        bestX = x;
                        bestValue = value;
                    }
                }
            }
            if (best != null && bestValue >= Brain.number("ending.from", 45)) {
                sa.setXManaCostPaid(bestX);
                sa.getTargets().add(best);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
                sa.resetTargets();
            }
            sa.setXManaCostPaid(null);
        }
        return null;
    }

    private static int worth(final Player ai, final Card c) {
        final int damage = c.isCreature() ? Math.max(0, c.getNetCombatDamage()) : 0;
        final boolean pressed = 5 * damage >= ai.getLife();
        return Rival.importance(ai, c) + 4 * damage + (pressed && !c.isToken() ? 15 : 0) - (c.isToken() ? 15 : 0);
    }

    /** Sylvan Safekeeper saves the creature that wins the game (Marit Lage from Swords to Plowshares), for a land. */
    static SpellAbility protect(final Player ai, final SpellAbility top, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai) || !top.usesTargeting() || top.getApi() == ApiType.Counter) {
            return null;
        }
        Card saved = null;
        for (final Card c : top.getTargets().getTargetCards()) {
            if (c.isInPlay() && c.isCreature() && c.getController().equals(ai) && c.getNetPower() >= Brain.number("protect.power", 4) && !c.hasKeyword("Shroud")) {
                saved = c;
            }
        }
        if (saved == null) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (sa.isActivatedAbility() && sa.getHostCard() != null && sa.getHostCard().getName().equals(SAFEKEEPER)) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canTarget(saved) && sa.canPlay() && canCast.test(sa)) {
                    sa.getTargets().add(saved);
                    return sa;
                }
            }
        }
        return null;
    }
}
