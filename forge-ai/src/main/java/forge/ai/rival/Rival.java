package forge.ai.rival;

import java.util.function.Supplier;

import forge.LobbyPlayer;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.simulation.AntiCombo;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;
import forge.util.AITimeoutTracker;

import org.tinylog.Logger;

/**
 * The AI "Rival": plays like the profile it is based on (see res/ai/Rival.ai), but knows how much a card matters to the
 * deck of the opponent. It uses that to choose what to counter, to remove and to discard. The deck is recognized from the
 * cards that the opponent has shown ({@link DeckReader}); what matters in it comes from recent tournament decks.
 * <p>
 * The original AI only calls the few public methods here. For all other profiles they change nothing.
 */
public final class Rival {
    public static final String PROFILE = "Rival";

    /** Of 100. Spells above it get countered. */
    private static final int COUNTER_FROM = Integer.getInteger("rival.from", 42);
    private static final int COUNTER_FROM_FOR_A_CARD = COUNTER_FROM + 8; //Force of Will: costs two cards
    private static final int COUNTER_FROM_SOFT = COUNTER_FROM - 8; //Daze, Spell Pierce: worse with every turn
    private static final int AVERAGE = 50;
    private static final int TARGET = Integer.getInteger("rival.target", 3);
    /** For tests: counterspells, targets, discard, position. */
    private static final String PARTS = System.getProperty("rival.parts", "ctdp");
    /** After so many failures Rival plays like the profile it is based on, until the app starts again. */
    private static final int MAX_FAILURES = 3;

    private static volatile int failures;

    private Rival() {
    }

    public static boolean plays(final Player ai) {
        if (ai == null || failures >= MAX_FAILURES) {
            return false;
        }
        final LobbyPlayer lobby = ai.getLobbyPlayer();
        return lobby instanceof LobbyPlayerAi && PROFILE.equals(((LobbyPlayerAi) lobby).getAiProfile());
    }

    /** Nothing in Rival may stop a game: if something fails, the original AI decides. */
    static <T> T guard(final Supplier<T> question, final T otherwise) {
        try {
            return question.get();
        } catch (final AITimeoutTracker.Expired e) {
            throw e; //the way a look ahead ends that takes too long
        } catch (final RuntimeException | LinkageError e) {
            failed(e);
            return otherwise;
        }
    }

    static void failed(final Throwable e) {
        failures++;
        Logger.error(e, "Rival failed (" + failures + "), the original AI decides");
    }

    static boolean isOff() {
        return failures >= MAX_FAILURES;
    }

    /** How much the card matters to the deck of its owner, 0 to 100. */
    public static int importance(final Player ai, final Card c) {
        final int role = role(c);
        final DeckReader.Reading reading = DeckReader.read(c.getOwner());
        final int weight = reading.weight(c);
        int result = role;
        if (weight >= 0) {
            //a card that only draws cards is never what a deck is about, however typical it is
            result += reading.confidence * (weight - AVERAGE) / (role <= 15 ? 500 : 200);
        }
        return Math.max(0, Math.min(100, result + (Boolean.getBoolean("rival.nostart") ? Lessons.get(DeckReader.name(c)) : Lessons.all(DeckReader.name(c)))));
    }

    /** What the card does, without knowing the deck. */
    private static int role(final Card c) {
        if (c.isToken()) {
            return c.isCreature() ? Math.min(60, 15 + creature(c)) : 15;
        }
        int result;
        if (c.isLand()) {
            result = c.isBasicLand() ? 5 : 25;
        } else if (c.isPlaneswalker()) {
            result = 65;
        } else if (c.isCreature()) {
            result = 33 + creature(c);
        } else if (c.isPermanent()) {
            result = 42 + Math.min(12, 2 * c.getCMC());
        } else {
            result = spell(c.getFirstSpellAbility());
        }
        return AntiCombo.isKey(c) ? Math.max(result + 15, 75) : result;
    }

    private static int creature(final Card c) {
        return Math.max(0, Math.min(35, (ComputerUtilCard.evaluateCreature(c) - 130) / 6 + 2 * c.getCMC()));
    }

    private static int spell(final SpellAbility sa) {
        if (sa == null || sa.getApi() == null) {
            return 40;
        }
        switch (sa.getApi()) {
            case Draw:
            case Dig:
            case DigUntil:
            case Scry:
            case Surveil:
            case RearrangeTopOfLibrary:
            case Mill:
            case Explore:
            case PeekAndReveal:
                final int mana = sa.getHostCard().getCMC();
                return mana <= 2 ? 12 : Math.min(45, 10 * mana); //Brainstorm, or a big draw spell
            case Mana:
                return 28;
            case Pump:
                return 30;
            case GainLife:
                return 15;
            case DestroyAll:
            case DamageAll:
            case ChangeZoneAll:
            case AddTurn:
            case WinsGame:
                return 60;
            default:
                return 40;
        }
    }

    //---- what the original AI asks

    /** Whether to counter the spell, or null if Rival does not play. */
    public static Boolean wantsToCounter(final Player ai, final SpellAbility counter, final SpellAbility target) {
        if (!plays(ai) || target == null || target.getHostCard() == null) {
            return null;
        }
        return PARTS.contains("c") ? guard(() -> counters(ai, counter, target), null) : null;
    }

    private static Boolean counters(final Player ai, final SpellAbility counter, final SpellAbility target) {
        final Card spell = target.getHostCard();
        int value = importance(ai, spell);
        if (hurts(ai, target)) {
            value += 15;
        }
        if (target.getApi() == ApiType.DealDamage && target.getTargets() != null && target.getTargets().contains(ai) && ai.getLife() <= 6) {
            value += 30;
        }
        int from = COUNTER_FROM;
        if (counter.hasParam("UnlessCost")) {
            from = COUNTER_FROM_SOFT;
        } else if (counter.getPayCosts() != null && !counter.getPayCosts().hasManaCost() && counter.isSpell()) {
            from = COUNTER_FROM_FOR_A_CARD;
        }
        int more = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.getFirstSpellAbility();
            if (sa != null && sa.getApi() == ApiType.Counter && !c.equals(counter.getHostCard())) {
                more++;
            }
        }
        from -= Math.min(15, 6 * more);
        final boolean result = value >= from;
        RivalLog.counter(ai, spell, value, from, result);
        return result;
    }

    /** It destroys or steals something good of the AI. */
    private static boolean hurts(final Player ai, final SpellAbility sa) {
        if (sa.getTargets() == null) {
            return false;
        }
        for (final Card c : sa.getTargets().getTargetCards()) {
            if (c.getController().equals(ai) && (c.isPlaneswalker() || c.isCreature() && ComputerUtilCard.evaluateCreature(c) >= 200)) {
                return true;
            }
        }
        return false;
    }

    /** Added to the value of a permanent as a target of removal, where a 2/2 creature is worth about 150. */
    public static int targetBonus(final Player ai, final Card c) {
        if (!plays(ai) || c.getController() == null || !c.getController().isOpponentOf(ai) || c.isLand()) {
            return 0;
        }
        return PARTS.contains("t") ? guard(() -> TARGET * (importance(ai, c) - AVERAGE), 0) : 0;
    }

    /** The card that the opponent has to discard, or null for the original choice. */
    public static Card discard(final Player ai, final CardCollectionView choices) {
        return plays(ai) && PARTS.contains("d") ? guard(() -> discards(ai, choices), null) : null;
    }

    private static Card discards(final Player ai, final CardCollectionView choices) {
        Card best = null;
        int most = -1;
        for (final Card c : choices) {
            final int value = importance(ai, c);
            if (!c.isLand() && value > most) {
                most = value;
                best = c;
            }
        }
        if (best != null) {
            RivalLog.discard(ai, best, new CardCollection(choices));
        }
        return best;
    }

    /** For the position at the end of a look ahead: the important cards that the opponents have in play. */
    public static int term(final Player ai) {
        return plays(ai) && PARTS.contains("p") ? guard(() -> -threat(ai), 0) : 0;
    }

    private static int threat(final Player ai) {
        int threat = 0;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCardsIn(ZoneType.Battlefield)) {
                if (!c.isLand()) {
                    threat += Math.max(0, importance(ai, c) - AVERAGE);
                }
            }
        }
        for (final SpellAbilityStackInstance si : ai.getGame().getStack()) {
            final Card c = si.getSourceCard();
            if (c != null && si.isSpell() && si.getActivatingPlayer() != null && si.getActivatingPlayer().isOpponentOf(ai)) {
                threat += Math.max(0, importance(ai, c) - AVERAGE);
            }
        }
        return Math.min(200, 2 * threat);
    }
}
