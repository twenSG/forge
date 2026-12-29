package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCost;
import forge.ai.ComputerUtilMana;
import forge.ai.simulation.StifleCombo;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.keyword.Keyword;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** Good cards that stayed in the hand until the game was lost, although there was mana for them. */
final class Unused {
    /** A player with more lands than this does not miss one. */
    private static final int LANDS_THAT_MATTER = 4;

    private Unused() {
    }

    /**
     * The second main phase, and the original AI has nothing to do: a creature with flash that only attacks (Phelia) is
     * better in play than in the hand. The original AI waits for the end of the turn of the opponent, where the mana is gone.
     */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (!ai.getGame().getStack().isEmpty() || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN2, ai)) {
            return null;
        }
        SpellAbility best = null;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (!sa.isSpell() || c == null || !c.isInZone(ZoneType.Hand) || !c.isCreature() || !c.hasKeyword(Keyword.FLASH) || c.getCMC() > 3
                    || c.hasETBTrigger(true) || c.hasSVar("AmbushAI") || c.hasSVar("AIFlashResponse") || sa.costHasManaX()
                    || c.getType().isLegendary() && ai.isCardInPlay(c.getName()) || best != null && best.getHostCard().getCMC() >= c.getCMC()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sa.canPlay() && canCast.test(sa)) {
                best = sa;
            }
        }
        return best;
    }

    /** A trigger that costs its owner something: "sacrifice it unless you pay". To counter it is a gift. */
    static boolean hurtsItsOwner(final SpellAbility target) {
        if (!target.isTrigger() || target.getApi() == null) {
            return false;
        }
        switch (target.getApi()) {
            case Sacrifice:
            case SacrificeAll:
                final String who = target.getParamOrDefault("Defined", target.getParamOrDefault("SacValid", "Self"));
                return !who.contains("Opponent") && !who.contains("Player") && !target.usesTargeting();
            case LoseLife:
            case Discard:
                return target.getParamOrDefault("Defined", "You").equals("You") && !target.usesTargeting();
            default:
                return false;
        }
    }

    private static boolean leaves(final Card c) {
        return c.isInPlay() && c.getCastSA() != null && c.getCastSA().isWarp() && c.getTurnInZone() == c.getGame().getPhaseHandler().getTurn();
    }

    /** Stifle or Consign to Memory in the hand, or null. */
    private static SpellAbility abilityCounter(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.getCMC() == 1 && StifleCombo.isAbilityCounter(c)) {
                for (final SpellAbility sa : c.getSpellAbilities()) {
                    if (sa.isSpell() && sa.getApi() == ApiType.Counter) {
                        sa.setActivatingPlayer(ai);
                        return sa;
                    }
                }
            }
        }
        return null;
    }

    /** A creature with warp or evoke stays in play if its own trigger is countered. */
    static SpellAbility keeps(final Player ai, final SpellAbility top) {
        final Card host = top.getHostCard();
        Card c = null; //the host of a delayed trigger can be a copy
        for (final Card own : ai.getCreaturesInPlay()) {
            c = own.equals(host) ? own : c;
        }
        if (!top.isTrigger() || top.getTrigger() == null || c == null
                || !ai.equals(top.getActivatingPlayer()) || ComputerUtilCard.evaluateCreature(c) < 180) {
            return null;
        }
        final boolean warp = leaves(c) && top.getApi() == ApiType.ChangeZone && "Exile".equals(top.getParam("Destination"));
        final boolean evoke = top.getTrigger().isKeyword(Keyword.EVOKE);
        final SpellAbility counter = warp || evoke ? abilityCounter(ai) : null;
        if (counter == null || !counter.canPlay() || !counter.canTargetSpellAbility(top)) {
            return null;
        }
        counter.resetTargets();
        counter.getTargets().add(top);
        if (ComputerUtilCost.canPayCost(counter, ai, false)) {
            return counter;
        }
        counter.resetTargets();
        return null;
    }

    /** A large creature for its warp cost, with Stifle in the hand and the mana for both. */
    static SpellAbility warps(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        final SpellAbility counter = abilityCounter(ai);
        if (counter == null || counter.getPayCosts() == null || counter.getPayCosts().getTotalMana() == null) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!sa.isWarp() || sa.getHostCard() == null || !sa.getHostCard().isInZone(ZoneType.Hand) || sa.getHostCard().getCMC() < 4
                    || sa.getPayCosts() == null || sa.getPayCosts().getTotalMana() == null) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final ManaCostBeingPaid both = new ManaCostBeingPaid(sa.getPayCosts().getTotalMana());
            both.addManaCost(counter.getPayCosts().getTotalMana());
            if (sa.canPlay() && ComputerUtilMana.canPayManaCost(both, sa, ai, false) && canCast.test(sa)) {
                return sa;
            }
        }
        return null;
    }

    /** Devourer of Destiny, Emrakul, the Promised End, and Thought-Knot Seer while there is a card to lose. */
    private static boolean takesACard(final Player ai, final SpellAbility target) {
        for (SpellAbility part = target; part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.ControlPlayer) {
                return true;
            }
            final boolean removes = part.getApi() == ApiType.Destroy || part.getApi() == ApiType.ChangeZone
                    && "Battlefield".equals(part.getParam("Origin")) && !part.getParamOrDefault("Destination", "").matches("Battlefield|Hand");
            if (removes && part.usesTargeting() && part.getTargets() != null) {
                for (final Card c : part.getTargets().getTargetCards()) {
                    if (ai.equals(c.getController()) && !c.isToken()) {
                        return true;
                    }
                }
            }
            if (part.getApi() == ApiType.RevealHand && part.getSubAbility() != null && "Hand".equals(part.getSubAbility().getParam("Origin"))
                    && Brain.number("stifle.hand", 1) == 1) {
                return ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && !StifleCombo.isAbilityCounter(c));
            }
        }
        return false;
    }

    /** Stifle: a fetch land of a player with few lands, or a Wasteland that goes for a land of the AI. */
    static boolean isWorthStifle(final Player ai, final SpellAbility target) {
        final Player opponent = target.getActivatingPlayer();
        if (opponent != null && opponent.isOpponentOf(ai) && target.isTrigger() && takesACard(ai, target)) {
            return true;
        }
        if (opponent == null || !opponent.isOpponentOf(ai) || !target.isActivatedAbility() || ai.getCreaturesInPlay().anyMatch(Unused::leaves)) {
            return false;
        }
        if (Timing.isFetch(target)) {
            return opponent.getLandsInPlay().size() < LANDS_THAT_MATTER;
        }
        if (target.getApi() != ApiType.Destroy || target.getTargets() == null || ai.getLandsInPlay().size() > LANDS_THAT_MATTER) {
            return false;
        }
        for (final Card c : target.getTargets().getTargetCards()) {
            if (c.isLand() && ai.equals(c.getController())) {
                return true;
            }
        }
        return false;
    }
}
