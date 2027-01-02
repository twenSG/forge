package forge.ai.rival;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import forge.ai.ComputerUtilCombat;
import forge.ai.ComputerUtilCost;
import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CounterType;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Abilities that the AI never used in thousands of games (neveruse.py): Wirewood Symbiote, Allosaurus Shepherd and Dauthi Voidwalker.
 * <p>
 * Symbiote: an Elf blocks and goes back to the hand, in each turn; an Elf that a spell would kill goes back to the hand; a creature makes its
 * mana twice; Formidable Speaker and Elvish Visionary enter again. Shepherd: the attack that wins. Voidwalker: a big card of the opponent for free.
 */
final class Abilities {
    private static final String SYMBIOTE = "Wirewood Symbiote", SHEPHERD = "Allosaurus Shepherd", VOIDWALKER = "Dauthi Voidwalker";
    private static final List<String> ENTERS = Arrays.asList("Formidable Speaker", "Elvish Visionary");
    /** The Elf that pays for the Symbiote, for the game thread that asks. */
    private static final ThreadLocal<Card> PAYS = new ThreadLocal<>();

    /** The card that the Voidwalker takes: chosen with the Voidwalker still in play. */
    private static final ThreadLocal<Card> TAKES = new ThreadLocal<>();
    private static final ThreadLocal<int[]> TRIES = ThreadLocal.withInitial(() -> new int[2]);
    /** While the Shepherd is paid: the lands pay, the Elves attack. */
    private static final ThreadLocal<Boolean> LANDS_PAY = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private Abilities() { }

    /** How much dearer the mana of this card is now. */
    static int manaScore(final Card c) {
        return LANDS_PAY.get() && c.isCreature() ? 200 : 0;
    }

    static SpellAbility ability(final Player ai, final String name, final ApiType api) {
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.getName().equals(name)) {
                for (final SpellAbility sa : c.getSpellAbilities()) {
                    if (sa.isActivatedAbility() && sa.getApi() == api) {
                        sa.setActivatingPlayer(ai);
                        if (sa.canPlay()) {
                            return sa;
                        }
                    }
                }
            }
        }
        return null;
    }

    static List<SpellAbility> change(final Player ai, final List<SpellAbility> chosen) {
        PAYS.remove();
        LANDS_PAY.set(Boolean.FALSE);
        if (TAKES.get() != null && (TAKES.get().getGame() != ai.getGame() || TRIES.get()[1] != ai.getGame().getPhaseHandler().getTurn())) {
            TAKES.remove(); //another game has the same numbers for its cards
        }
        if (ai.getGame().isSimulationCopy() || ai.getSingleOpponent() == null) {
            return chosen;
        }
        final SpellAbility loop = SabertoothLoop.next(ai);
        if (loop != null) {
            return Collections.singletonList(loop);
        }
        final SpellAbility wins = shepherd(ai, chosen);
        if (wins != null) {
            LANDS_PAY.set(Boolean.TRUE);
            return Collections.singletonList(wins);
        }
        final SpellAbility steals = voidwalker(ai);
        if (steals != null) {
            return Collections.singletonList(steals);
        }
        final SpellAbility symbiote = symbiote(ai, chosen == null || chosen.isEmpty());
        return symbiote == null ? chosen : Collections.singletonList(symbiote);
    }

    //---- Wirewood Symbiote

    private static boolean isElf(final Card c) {
        return c.isCreature() && c.getType().hasCreatureType("Elf");
    }

    private static int makes(final Player ai, final Card c) {
        return SabertoothLoop.makes(ai, c);
    }

    private static SpellAbility symbiote(final Player ai, final boolean passes) {
        final SpellAbility sa = ability(ai, SYMBIOTE, ApiType.Untap);
        if (sa == null) {
            return null;
        }
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty()) {
            final SpellAbility top = ai.getGame().getStack().peekAbility();
            if (passes && top != null && top.getActivatingPlayer() != null && top.getActivatingPlayer().isOpponentOf(ai) && top.usesTargeting()) {
                for (final Card c : top.getTargets().getTargetCards()) {
                    if (isElf(c) && c.getController() == ai && !c.isToken()) {
                        return returning(ai, sa, c, null);
                    }
                }
            }
            return null;
        }
        if (phase.is(PhaseType.COMBAT_DECLARE_BLOCKERS) && !phase.isPlayerTurn(ai) && ai.getGame().getCombat() != null) {
            final Combat combat = ai.getGame().getCombat();
            for (final Card c : combat.getAllBlockers()) {
                if (c.getController() == ai && isElf(c) && !c.isToken() && ComputerUtilCombat.blockerWouldBeDestroyed(ai, c, combat)) {
                    return returning(ai, sa, c, null);
                }
            }
            return null;
        }
        if (!passes || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        Card best = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.isTapped() && !c.isSick() && (best == null || makes(ai, c) > makes(ai, best))) {
                best = c;
            }
        }
        final int more = best == null ? 0 : makes(ai, best);
        if (more > 0 && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && c.getCMC() > mana && c.getCMC() <= mana + more)) {
            Card pays = null;
            for (final Card c : ai.getCreaturesInPlay()) {
                if (isElf(c) && !c.isToken() && c != best && (c.isTapped() || c.isSick()) && (pays == null || c.getCMC() < pays.getCMC())) {
                    pays = c;
                }
            }
            if (pays != null) {
                return returning(ai, sa, pays, best);
            }
        }
        for (final Card c : ai.getCreaturesInPlay()) {
            if (ENTERS.contains(c.getName()) && mana >= c.getCMC() && (!c.getName().equals("Formidable Speaker") || ai.getCardsIn(ZoneType.Hand).size() > 0)) {
                return returning(ai, sa, c, best);
            }
        }
        return null;
    }

    static SpellAbility returning(final Player ai, final SpellAbility sa, final Card elf, final Card wanted) {
        Card target = wanted;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (target == null && c != elf && sa.canTarget(c)) {
                target = c;
            }
        }
        sa.resetTargets();
        if (target == null || !sa.canTarget(target)) {
            return null;
        }
        sa.getTargets().add(target);
        PAYS.set(elf);
        if (ComputerUtilCost.canPayCost(sa, ai, false)) {
            return sa;
        }
        PAYS.remove();
        sa.resetTargets();
        return null;
    }

    /** The Elf that was chosen above, or null. */
    static CardCollection returns(final Player ai, final CardCollection options, final int amount) {
        final Card c = PAYS.get();
        return c != null && amount == 1 && c.getController() == ai && options.contains(c) ? new CardCollection(c) : null;
    }

    /** An Elf blocks the biggest attacker that nobody blocks, and the Symbiote takes it back. */
    static void blocks(final Player ai, final Combat combat) {
        if (ai.getGame().isSimulationCopy() || ability(ai, SYMBIOTE, ApiType.Untap) == null) {
            return;
        }
        for (final Card c : combat.getAllBlockers()) {
            if (c.getController() == ai && isElf(c) && ComputerUtilCombat.blockerWouldBeDestroyed(ai, c, combat)) {
                return; //the Symbiote has its work
            }
        }
        Card attacker = null;
        for (final Card c : combat.getAttackers()) {
            if (combat.getBlockers(c).isEmpty() && !c.hasKeyword(Keyword.TRAMPLE) && c.getNetCombatDamage() > 0 && (attacker == null || c.getNetCombatDamage() > attacker.getNetCombatDamage())
                    && ai.getCreaturesInPlay().anyMatch(b -> isFree(b, combat) && CombatUtil.canBlock(c, b, combat))) {
                attacker = c;
            }
        }
        if (attacker == null) {
            return;
        }
        Card blocker = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (isFree(c, combat) && CombatUtil.canBlock(attacker, c, combat) && (blocker == null || c.getCMC() < blocker.getCMC())) {
                blocker = c;
            }
        }
        combat.addBlocker(attacker, blocker);
        if (CombatUtil.validateBlocks(combat, ai) != null) {
            combat.removeBlockAssignment(attacker, blocker);
        }
    }

    private static boolean isFree(final Card c, final Combat combat) {
        return isElf(c) && !c.isToken() && !c.isTapped() && !combat.isBlocking(c);
    }

    //---- Formidable Speaker

    private static final List<String> KEYS = Arrays.asList("Natural Order", "Green Sun's Zenith", "Craterhoof Behemoth");

    /** Formidable Speaker: a small card for the best creature of the library. */
    static boolean discardsFor(final Player ai, final Card source) {
        return source.getName().equals("Formidable Speaker") && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !KEYS.contains(c.getName()));
    }

    /** The card for the Speaker: a land that is too much, a small creature, never a key card. */
    static CardCollection throwsAway(final Player ai, final SpellAbility sa, final CardCollection options, final int min) {
        if (min != 1 || sa == null || sa.getHostCard() == null || !sa.getHostCard().getName().equals("Formidable Speaker")) {
            return null;
        }
        Card worst = null;
        int least = Integer.MAX_VALUE;
        final int lands = ai.getLandsInPlay().size();
        for (final Card c : options) {
            int value = KEYS.contains(c.getName()) ? 100 : c.isLand() ? c.getName().equals("Gaea's Cradle") ? ai.getCardsIn(ZoneType.Battlefield).anyMatch(b -> b.getName().equals("Gaea's Cradle")) ? 5 : 60 : lands >= 3 ? 8 : 40
                    : c.getCMC() >= 5 ? 15 : 20 + 5 * c.getCMC();
            if (c.getName().equals("Wirewood Symbiote") || c.getName().equals("Badgermole Cub")) {
                value += 15;
            }
            if (value < least) {
                worst = c;
                least = value;
            }
        }
        return worst == null ? null : new CardCollection(worst);
    }

    //---- Allosaurus Shepherd

    private static SpellAbility shepherd(final Player ai, final List<SpellAbility> chosen) {
        final Player opponent = ai.getSingleOpponent();
        if (!ai.getGame().getStack().isEmpty() || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN1, ai)) {
            return null;
        }
        final SpellAbility sa = ability(ai, SHEPHERD, ApiType.AnimateAll);
        if (sa == null || ai.getCreaturesInPlay().anyMatch(c -> isElf(c) && c.getNetPower() == 5 && c.getType().hasCreatureType("Dinosaur"))) {
            return null;
        }
        int mana = 0;
        for (final Card c : ai.getLandsInPlay()) {
            mana += c.isTapped() || c.isCreature() ? 0 : makes(ai, c) > 1 && !c.getName().equals("Gaea's Cradle") ? 1 : makes(ai, c);
        }
        if (mana < 6) {
            return null; //the Elves attack and do not pay
        }
        int attackers = 0, blockers = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            attackers += isElf(c) && CombatUtil.canAttack(c, opponent) ? 1 : 0;
        }
        for (final Card c : opponent.getCreaturesInPlay()) {
            blockers += c.isTapped() ? 0 : 1;
        }
        final int damage = 5 * (attackers - blockers);
        final boolean kills = damage >= opponent.getLife();
        return (kills || damage >= 10 && (chosen == null || chosen.isEmpty())) && ComputerUtilCost.canPayCost(sa, ai, false) ? sa : null;
    }

    //---- Dauthi Voidwalker

    private static SpellAbility voidwalker(final Player ai) {
        final SpellAbility sa = ability(ai, VOIDWALKER, ApiType.ChooseCard);
        final SpellAbility free = taken(ai);
        if (free != null) {
            return free;
        }
        final Card prize = sa == null ? null : prize(ai);
        if (prize == null || !ComputerUtilCost.canPayCost(sa, ai, false)) {
            return null;
        }
        TAKES.set(prize);
        TRIES.get()[0] = 0;
        TRIES.get()[1] = ai.getGame().getPhaseHandler().getTurn();
        return sa;
    }

    /** Whether an opponent is about to remove the Voidwalker: then any card that helps is better than nothing. */
    private static boolean isLost(final Player ai) {
        if (ai.getGame().getStack().isEmpty()) {
            return false;
        }
        final SpellAbility top = ai.getGame().getStack().peekAbility();
        return top != null && top.getActivatingPlayer() != null && top.getActivatingPlayer().isOpponentOf(ai) && top.usesTargeting()
                && top.getTargets().getTargetCards().anyMatch(c -> c.getName().equals(VOIDWALKER) && c.getController() == ai);
    }

    /**
     * The best card that the Voidwalker can take, if it is worth more than a 3/2 that cannot be blocked and shuts the graveyard.
     * A second Voidwalker in play makes this one cheap, and a Voidwalker that wins in two attacks is dear.
     */
    private static Card prize(final Player ai) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean lost = isLost(ai), main = ai.getGame().getStack().isEmpty() && phase.is(PhaseType.MAIN1, ai);
        if (!main && !lost) {
            return null;
        }
        int body = 0, count = 0, power = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.getName().equals(VOIDWALKER)) {
                body = Rival.role(c);
                count++;
                power += c.getNetCombatDamage();
            }
        }
        final int least = lost ? 20 : body + (count > 1 ? Brain.number("void.second", -5) : Brain.number("void.first", 10)) + (2 * power >= ai.getSingleOpponent().getLife() ? 25 : 0);
        Card best = null;
        int most = least;
        for (final Card c : ai.getSingleOpponent().getCardsIn(ZoneType.Exile)) {
            if (c.getCounters(CounterType.getType("VOID")) > 0 && !c.equals(TAKES.get()) && (main || c.isInstant())) {
                final int value = helps(ai, c);
                if (value > most) {
                    best = c;
                    most = value;
                }
            }
        }
        return best;
    }

    /** What the card does for the AI, cast now for free. Cards that only help their own deck (Doomsday, rituals, tutors) do nothing. */
    private static int helps(final Player ai, final Card c) {
        if (c.isLand()) {
            return 0;
        }
        if (c.isCreature() || c.isPlaneswalker()) {
            return Rival.role(c);
        }
        if (c.isPermanent()) {
            return c.getCMC() >= 3 && !c.isAura() ? Rival.role(c) : 0;
        }
        final SpellAbility first = c.getFirstSpellAbility();
        if (first == null || first.getApi() == null) {
            return 0;
        }
        final SpellAbility sa = first.copy(ai);
        switch (sa.getApi()) {
            case Draw:
                return sa.usesTargeting() && sa.getTargetRestrictions().canOnlyTgtOpponent() ? 0 : 20 * Math.min(4, forge.game.ability.AbilityUtils.calculateAmount(c, sa.getParamOrDefault("NumCards", "1"), sa));
            case Destroy:
            case DealDamage:
            case ChangeZone:
                if (!sa.usesTargeting()) {
                    return 0;
                }
                final int damage = sa.getApi() == ApiType.DealDamage ? forge.game.ability.AbilityUtils.calculateAmount(c, sa.getParam("NumDmg"), sa) : 0;
                if (damage >= ai.getSingleOpponent().getLife() && sa.canTarget(ai.getSingleOpponent())) {
                    return 100;
                }
                final Card target = target(ai, sa, damage);
                return target == null ? 0 : Rival.role(target) + 5;
            case DestroyAll:
            case DamageAll:
                return forge.ai.SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).willingToPlay() ? 70 : 0;
            case Discard:
                return ai.getSingleOpponent().getCardsIn(ZoneType.Hand).size() >= 2 ? 40 : 0;
            default:
                return 0;
        }
    }

    /** The best permanent of the opponent that this spell removes. */
    private static Card target(final Player ai, final SpellAbility sa, final int damage) {
        if (sa.getApi() == ApiType.ChangeZone && !sa.getParamOrDefault("Origin", "").equals("Battlefield")) {
            return null;
        }
        Card best = null;
        for (final Card c : ai.getSingleOpponent().getCardsIn(ZoneType.Battlefield)) {
            if (!c.isLand() && sa.canTarget(c) && (sa.getApi() != ApiType.Destroy || c.canBeDestroyed()) && (sa.getApi() != ApiType.DealDamage || c.isCreature() && damage >= c.getLethalDamage())
                    && (best == null || Rival.role(c) > Rival.role(best))) {
                best = c;
            }
        }
        return best;
    }

    /** The card that was taken is cast at once: it is free for this turn only. */
    private static SpellAbility taken(final Player ai) {
        final Card c = TAKES.get();
        if (c == null || !c.isInZone(ZoneType.Exile) || ability(ai, VOIDWALKER, ApiType.ChooseCard) == null && c.getCounters(CounterType.getType("VOID")) == 0) {
            return null;
        }
        for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
            if (!sa.isSpell() || sa.getPayCosts() != null && sa.getPayCosts().hasManaCost() && !sa.getPayCosts().getTotalMana().isZero()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sa.usesTargeting()) {
                sa.resetTargets();
                final int damage = sa.getApi() == ApiType.DealDamage ? forge.game.ability.AbilityUtils.calculateAmount(c, sa.getParam("NumDmg"), sa) : 0;
                final Card target = target(ai, sa, damage);
                if (damage >= ai.getSingleOpponent().getLife() && sa.canTarget(ai.getSingleOpponent())) {
                    sa.getTargets().add(ai.getSingleOpponent());
                } else if (target != null) {
                    sa.getTargets().add(target);
                } else if (sa.getApi() == ApiType.Draw && sa.canTarget(ai)) {
                    sa.getTargets().add(ai);
                } else if (sa.canTarget(ai.getSingleOpponent())) {
                    sa.getTargets().add(ai.getSingleOpponent());
                }
            }
            if (sa.isTargetNumberValid() && sa.canPlay() && ComputerUtilCost.canPayCost(sa, ai, false)) {
                return ++TRIES.get()[0] <= 3 ? sa : null; //it leaves the exile when it is cast
            }
        }
        return null;
    }

    /** What the Voidwalker takes, or null. */
    static Card takes(final Player ai, final SpellAbility sa) {
        if (sa == null || sa.getHostCard() == null || !sa.getHostCard().getName().equals(VOIDWALKER)) {
            return null;
        }
        return TAKES.get();
    }
}
