package forge.ai.rival;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCombat;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.card.CounterEnumType;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.cost.CostPayLife;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * Moonshadow: loses a -1/-1 counter each time permanent cards go to the graveyard of its owner. A fetch land, a cycled
 * creature or cards from the library make it bigger before it attacks, or save it from damage, then also Wasteland.
 */
final class Growth {
    private static final int LIFE_TO_KEEP = 5;

    private Growth() {
    }

    private static boolean grows(final Card c) {
        if (!c.isCreature() || c.getCounters(CounterEnumType.M1M1) == 0) {
            return false;
        }
        for (final Trigger t : c.getTriggers()) {
            if ((t.getMode() == TriggerType.ChangesZoneAll || t.getMode() == TriggerType.ChangesZone) && "Graveyard".equals(t.getParam("Destination"))) {
                final SpellAbility sa = t.ensureAbility();
                if (sa != null && sa.getApi() == ApiType.RemoveCounter && "M1M1".equals(sa.getParam("CounterType"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** In response to damage that kills it, if it can grow enough. */
    static SpellAbility save(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final SpellAbility top = ai.getGame().getStack().peekAbility();
        if (top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)
                || top.getApi() != ApiType.DealDamage && top.getApi() != ApiType.DamageAll || !top.hasParam("NumDmg")) {
            return null;
        }
        final CardCollection growing = CardLists.filter(ai.getCreaturesInPlay(), Growth::grows);
        if (growing.isEmpty()) {
            return null;
        }
        final CardCollection inDanger = CardLists.filter(growing, ComputerUtil.predictThreatenedObjects(ai, null, true)::contains);
        for (final Card c : inDanger) {
            final int damage = AbilityUtils.calculateAmount(top.getHostCard(), top.getParam("NumDmg"), top);
            final SpellAbility sa = grow(ai, c, ComputerUtilCombat.predictDamageTo(c, damage, top.getHostCard(), false) - ComputerUtilCombat.getDamageToKill(c, false) + 1, choices, canCast);
            if (sa != null) {
                RivalLog.time("saves " + c.getName() + " from " + top.getHostCard().getName(), sa.getHostCard());
                return sa;
            }
        }
        return null;
    }

    /** The own first main phase: as big as possible before the attack. After blocks: as big as it needs. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean main = phase.is(PhaseType.MAIN1, ai), blocked = phase.is(PhaseType.COMBAT_DECLARE_BLOCKERS) && phase.getCombat() != null;
        if (!ai.getGame().getStack().isEmpty() || !main && !blocked) {
            return null;
        }
        for (final Card c : CardLists.filter(ai.getCreaturesInPlay(), Growth::grows)) {
            SpellAbility sa = null;
            if (blocked) {
                sa = grow(ai, c, missingInCombat(ai, c, phase.getCombat()), choices, canCast);
            } else if (CombatUtil.canAttack(c)) {
                final List<SpellAbility> ways = ways(ai, choices, canCast, false);
                sa = ways.isEmpty() ? null : aim(ai, ways.get(0));
            }
            if (sa != null) {
                RivalLog.time(blocked ? "wins the fight for " + c.getName() : "before " + c.getName() + " attacks", sa.getHostCard());
                return sa;
            }
        }
        return null;
    }

    /** How much more toughness it needs to survive the fight, or 0. */
    private static int missingInCombat(final Player ai, final Card c, final Combat combat) {
        final CardCollectionView others = combat.isAttacking(c) ? combat.getBlockers(c) : combat.isBlocking(c) ? combat.getAttackersBlockedBy(c) : new CardCollection();
        if (others.isEmpty() || others.anyMatch(o -> o.hasKeyword(Keyword.DEATHTOUCH)) || !ComputerUtilCombat.combatantWouldBeDestroyed(ai, c, combat)) {
            return 0;
        }
        int damage = 0;
        for (final Card o : others) {
            damage += ComputerUtilCombat.predictDamageTo(c, o.getNetCombatDamage(), o, true);
        }
        return damage - ComputerUtilCombat.getDamageToKill(c, false) + 1;
    }

    private static SpellAbility grow(final Player ai, final Card c, final int missing, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (missing <= 0 || missing > c.getCounters(CounterEnumType.M1M1)) {
            return null;
        }
        final List<SpellAbility> ways = ways(ai, choices, canCast, true);
        return ways.size() < missing ? null : aim(ai, ways.get(0));
    }

    /** What puts a permanent card into the own graveyard, one for each card, the cheapest first. */
    private static List<SpellAbility> ways(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast, final boolean save) {
        final List<SpellAbility> ways = new ArrayList<>();
        final List<Card> used = new ArrayList<>();
        if (ShutGraveyard.isShut(ai)) {
            return ways; //nothing reaches the graveyard
        }
        for (int price = 0; price <= 4; price++) {
            for (final SpellAbility sa : choices) {
                final Card c = sa.getHostCard();
                if (c == null || used.contains(c) || price(ai, sa, save) != price) {
                    continue;
                }
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    ways.add(sa);
                    used.add(c);
                }
            }
        }
        return ways;
    }

    /** 0 (free) to 4, or -1 for what does not help. */
    private static int price(final Player ai, final SpellAbility sa, final boolean save) {
        final Card c = sa.getHostCard();
        if (sa.getPayCosts() == null) {
            return -1;
        }
        final boolean free = sa.getPayCosts().getTotalMana().isZero();
        final int life = ai.getLife() - (sa.getPayCosts().hasSpecificCostType(CostPayLife.class) ? 2 : 0);
        if (life < LIFE_TO_KEEP) {
            return -1;
        }
        if (Bauble.isLook(sa)) {
            return save ? 0 : -1; //else it has its own rules
        }
        if (Timing.isFetch(sa)) {
            final String[] types = sa.getParamOrDefault("ChangeType", "Land").split(",");
            return ai.getCardsIn(ZoneType.Library).anyMatch(l -> l.isValid(types, ai, c, sa)) && (save || !Bauble.waits(ai, sa) && !Timing.waits(ai, sa)) ? 1 : -1;
        }
        if (free && sa.isCycling() && c.isPermanent()) {
            return 2;
        }
        if (sa.isSpell() && c.isInZone(ZoneType.Hand) && c.getCMC() <= 1 && ai.getCardsIn(ZoneType.Library).size() > 15 && (mills(ai, sa) || !save && millsWhenItEnters(ai, c))) {
            return 3;
        }
        return save && Timing.isLandForLand(sa) && ai.getLandsInPlay().size() > 1 && landTarget(ai, sa) != null ? 4 : -1;
    }

    /** Two cards or more: one of them is probably a permanent. */
    private static boolean mills(final Player ai, final SpellAbility sa) {
        return sa.getApi() == ApiType.Mill && (sa.usesTargeting() ? sa.canTarget(ai) : "You".equals(sa.getParamOrDefault("Defined", "You")))
                && AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("NumCards", "1"), sa) >= 2;
    }

    private static boolean millsWhenItEnters(final Player ai, final Card c) {
        if (!c.isCreature()) {
            return false;
        }
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination")) && "Card.Self".equals(t.getParam("ValidCard"))) {
                final SpellAbility sa = t.ensureAbility();
                if (sa != null && !sa.usesTargeting() && mills(ai, sa)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Card landTarget(final Player ai, final SpellAbility sa) {
        sa.setActivatingPlayer(ai);
        for (final Player opponent : ai.getOpponents()) {
            final CardCollection targets = CardLists.filter(opponent.getLandsInPlay(), sa::canTarget);
            if (!targets.isEmpty()) {
                final Card best = ComputerUtilCard.getBestLandToRemoveAI(ai, targets, sa);
                return best == null ? targets.getFirst() : best;
            }
        }
        return null;
    }

    private static SpellAbility aim(final Player ai, final SpellAbility sa) {
        if (sa.usesTargeting()) {
            sa.resetTargets();
            if (Timing.isLandForLand(sa)) {
                sa.getTargets().add(landTarget(ai, sa));
            } else {
                sa.getTargets().add(ai); //mill, or a look at the own library
            }
        }
        return sa;
    }

    /** Surveil: a permanent card that the AI does not need makes the creature bigger. */
    static boolean discards(final Player ai, final Card c) {
        if (!c.isPermanent() || !ai.getCreaturesInPlay().anyMatch(Growth::grows)) {
            return false;
        }
        return c.isLand() ? ai.getLandsInPlay().size() + CardLists.count(ai.getCardsIn(ZoneType.Hand), CardPredicates.LANDS) >= 3 : Rival.importance(ai, c) < 45;
    }
}
