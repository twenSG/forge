package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCost;
import forge.game.ability.ApiType;
import forge.game.ability.effects.CharmEffect;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** Against decks of many small creatures: the answers do not stay in the hand until it is too late. */
final class Defence {
    private static final String WRATH = "Wrath of the Skies", COMMAND = "Kozilek's Command", KARAKAS = "Karakas", DEPTHS = "Dark Depths";
    private static final int ATTACKS_LEFT = 5, IMPORTANT = 45;

    private Defence() {
    }

    private static int damage(final Player ai) {
        int damage = 0;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCreaturesInPlay()) {
                damage += Math.max(0, c.getNetCombatDamage());
            }
        }
        return damage;
    }

    /** The original AI has nothing to do: in the second main phase, or at the end of the turn of the opponent. */
    static SpellAbility last(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN2, ai) && !(phase.is(PhaseType.END_OF_TURN) && phase.getPlayerTurn().isOpponentOf(ai))) {
            return null;
        }
        final SpellAbility removal = removal(ai, choices, canCast);
        return removal == null ? command(ai, choices, canCast) : removal;
    }

    //---- one creature

    private static boolean isRemoval(final SpellAbility sa) {
        if (!sa.isSpell() || !sa.usesTargeting() || sa.getHostCard() == null || !sa.getHostCard().isInZone(ZoneType.Hand) || sa.getHostCard().getCMC() > 2
                || sa.costHasManaX() || sa.getApi() == null || sa.getMaxTargets() != 1) {
            return false;
        }
        return sa.getApi() == ApiType.Destroy || sa.getApi() == ApiType.ChangeZone && sa.getParamOrDefault("Origin", "").equals("Battlefield")
                && sa.getParamOrDefault("Destination", "").equals("Exile");
    }

    private static SpellAbility removal(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final boolean pressed = Brain.number("removal.attacks", ATTACKS_LEFT) * damage(ai) >= ai.getLife();
        for (final SpellAbility sa : choices) {
            if (!isRemoval(sa)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            final CardCollection targets = CardLists.filter(ai.getOpponents().getCreaturesInPlay(), c -> sa.canTarget(c)
                    && !ComputerUtilCard.isUselessCreature(ai, c) && (pressed && !c.isToken() || Rival.importance(ai, c) >= Brain.number("removal.from", IMPORTANT)));
            Card best = null;
            int most = 0;
            for (final Card c : targets) {
                final int value = ComputerUtilCard.evaluateCreature(c) + Rival.targetBonus(ai, c);
                if (best == null || value > most) {
                    best = c;
                    most = value;
                }
            }
            if (best == null || !sa.canPlay() || !canCast.test(sa)) {
                continue;
            }
            sa.getTargets().add(best);
            return sa;
        }
        return null;
    }

    //---- many creatures

    private static int worth(final Player p, final int most) {
        int sum = 0;
        for (final Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (c.isCreature() && c.getCMC() <= most && !c.hasKeyword(forge.game.keyword.Keyword.INDESTRUCTIBLE)) {
                sum += 40 + 25 * Math.max(0, c.getNetCombatDamage()) + (c.isToken() ? 0 : 30);
            } else if (!c.isCreature() && (c.isArtifact() || c.isEnchantment()) && c.getCMC() <= most) {
                sum += c.isToken() ? 15 : 45;
            }
        }
        return sum;
    }

    private static int dying(final Player p, final int most) {
        return CardLists.count(p.getCreaturesInPlay(), c -> c.getCMC() <= most);
    }

    /** Wrath of the Skies in the own main phase: the smallest X that is worth the card. */
    static SpellAbility sweeper(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final Player opponent = ai.getSingleOpponent();
        if (opponent == null || !ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!sa.isSpell() || sa.getHostCard() == null || !sa.getHostCard().getName().equals(WRATH) || !sa.getHostCard().isInZone(ZoneType.Hand)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final int mana = Math.min(6, ComputerUtilCost.setMaxXValue(sa, ai, false));
            int best = -1, most = 0;
            for (int x = 0; x <= mana; x++) {
                final int gain = worth(opponent, x) - worth(ai, x) - 12 * x;
                if (dying(opponent, x) >= 2 && gain > most) {
                    best = x;
                    most = gain;
                }
            }
            if (best < 0 || most < Brain.number("sweeper.from", 100) || !sa.canPlay()) {
                sa.setXManaCostPaid(null);
                continue;
            }
            sa.setXManaCostPaid(best);
            if (canCast.test(sa)) {
                return sa;
            }
            sa.setXManaCostPaid(null);
        }
        return null;
    }

    static boolean isOwnWrath(final Player ai, final SpellAbility sa) {
        return sa.getHostCard() != null && sa.getHostCard().getName().equals(WRATH) && ai.equals(sa.getActivatingPlayer());
    }

    /** What to pay for Wrath of the Skies, or -1. */
    static int energy(final Player ai, final SpellAbility sa, final int max) {
        final Player opponent = ai.getSingleOpponent();
        if (opponent == null || sa.getHostCard() == null || !sa.getHostCard().getName().equals(WRATH)) {
            return -1;
        }
        int best = 0, most = Integer.MIN_VALUE;
        for (int x = 0; x <= max; x++) {
            final int gain = worth(opponent, x) - worth(ai, x) - 5 * x;
            if (gain > most) {
                best = x;
                most = gain;
            }
        }
        return best;
    }

    //---- Kozilek's Command

    private static SpellAbility command(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (!sa.isSpell() || sa.getApi() != ApiType.Charm || sa.getHostCard() == null || !sa.getHostCard().getName().equals(COMMAND)
                    || !sa.getHostCard().isInZone(ZoneType.Hand)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.setXManaCostPaid(null); //what an earlier look at it left
            final int x = ComputerUtilCost.setMaxXValue(sa, ai, false);
            if (x < 1) {
                continue;
            }
            sa.setXManaCostPaid(x);
            AbilitySub tokens = null, cards = null, exile = null;
            for (final AbilitySub mode : CharmEffect.makePossibleOptions(sa)) {
                mode.setActivatingPlayer(ai);
                mode.resetTargets();
                if (mode.getApi() == ApiType.Token) {
                    tokens = mode;
                } else if (mode.getApi() == ApiType.Scry) {
                    cards = mode;
                } else if (mode.getApi() == ApiType.ChangeZone && mode.getParamOrDefault("Origin", "").equals("Battlefield")) {
                    exile = mode;
                }
            }
            if (tokens == null || cards == null) {
                continue;
            }
            Card best = null;
            for (final Card c : ai.getOpponents().getCreaturesInPlay()) {
                if (exile != null && c.getCMC() <= x && exile.canTarget(c) && !c.isToken() && (best == null || ComputerUtilCard.evaluateCreature(c) > ComputerUtilCard.evaluateCreature(best))) {
                    best = c;
                }
            }
            final List<AbilitySub> modes = new ArrayList<>();
            if (best != null) {
                exile.getTargets().add(best);
                cards.getTargets().add(ai);
                modes.addAll(Arrays.asList(cards, exile));
            } else if (x >= 2) {
                tokens.getTargets().add(ai);
                cards.getTargets().add(ai);
                modes.addAll(Arrays.asList(tokens, cards));
            } else {
                continue;
            }
            sa.setSubAbility(null);
            sa.setChosenList(modes);
            CharmEffect.chainAbilities(sa, modes);
            if (sa.canPlay() && canCast.test(sa)) {
                return sa;
            }
            sa.setChosenList(null);
            sa.setSubAbility(null);
        }
        return null;
    }

    //---- Marit Lage

    static Card karakas(final Player ai) {
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getLandsInPlay()) {
                if (c.getName().equals(KARAKAS)) {
                    return c;
                }
            }
        }
        return null;
    }

    private static boolean makesLage(final Player ai) {
        return ai.getCardsIn(Arrays.asList(ZoneType.Battlefield, ZoneType.Hand, ZoneType.Graveyard)).anyMatch(c -> c.getName().equals(DEPTHS));
    }

    /** A land that destroys Karakas, before Marit Lage comes. */
    static SpellAbility karakas(final Player ai, final List<SpellAbility> choices) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final Card first = karakas(ai), karakas = first == null && Rival.has("X") && LandsLine.holds(ai) ? LandsLine.check(ai) : first;
        if (karakas == null || !makesLage(ai) || !ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Destroy && sa.usesTargeting() && sa.getHostCard() != null && sa.getHostCard().isLand()) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canTarget(karakas) && sa.canPlay() && ComputerUtilCost.canPayCost(sa, ai, false)) {
                    sa.getTargets().add(karakas);
                    return sa;
                }
            }
        }
        return null;
    }

    /** Thespian's Stage and Dark Depths wait while Karakas is there. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        if (c == null || !sa.isActivatedAbility() || !c.isLand() || karakas(ai) == null) {
            return false;
        }
        return sa.getApi() == ApiType.Clone && ai.isCardInPlay(DEPTHS) || sa.getApi() == ApiType.RemoveCounter && c.getName().equals(DEPTHS);
    }
}
