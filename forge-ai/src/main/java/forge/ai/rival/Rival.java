package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

import forge.LobbyPlayer;
import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilMana;
import forge.ai.LobbyPlayerAi;
import forge.ai.simulation.AntiCombo;
import forge.ai.simulation.DeckPlan;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.combat.CombatUtil;
import forge.game.cost.CostPartMana;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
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
    private static final int COUNTER_FROM = Integer.getInteger("rival.from", 10);
    private static final int ABILITY_FROM = 30;
    private static final int AVERAGE = 50;
    private static final int TARGET = Integer.getInteger("rival.target", 6);
    /** For tests: counterspells, targets, discard, position. */
    private static final String DEFAULT_PARTS = System.getProperty("rival.parts", "ctdpgakhyolwbmuvxzeqWnFSKZDfEARMJLBOINCHTQUGVPYr");
    /** After so many failures Rival plays like the profile it is based on, until the app starts again. */
    private static final int MAX_FAILURES = 3;

    private static volatile int failures;

    private Rival() {
    }

    /** For duels: -Drival.not.N=B switches the part N off for player B only. */
    static boolean has(final String part, final Player ai) {
        return has(part) && !ai.getName().equals(System.getProperty("rival.not." + part));
    }

    static boolean has(final String part) {
        return Brain.parts(DEFAULT_PARTS).contains(part);
    }

    /** How many Crop Rotation make Dark Depths a plan, together with two Thespian's Stage: most lists of Selesnya Depths have three. */
    public static int rotations() {
        return Brain.number("depths.rotations", 3);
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
        if (failures >= MAX_FAILURES && !Brain.getName().isEmpty()) {
            //perhaps only the rules from the network are bad: once more without them
            final String name = Brain.getName();
            Brain.forget();
            failures = 0;
            try {
                badBrain.accept(name);
            } catch (final RuntimeException again) {
                Logger.warn(again, "Could not note the bad rules");
            }
        }
    }

    private static volatile java.util.function.Consumer<String> badBrain = name -> { };

    /** Is told the name of a brain file with which Rival failed. */
    public static void onBadBrain(final java.util.function.Consumer<String> listener) {
        badBrain = listener;
    }

    /** Since the app started. */
    public static int getFailures() {
        return failures;
    }

    static boolean isOff() {
        return failures >= MAX_FAILURES;
    }

    /** How much the card matters to the deck of its owner, 0 to 100. */
    public static int importance(final Player ai, final Card c) {
        final int role = role(c);
        final DeckReader.Reading reading = DeckReader.read(c.getOwner());
        final int weight = reading.confidence < Brain.number("sure", 40) ? -1 : reading.weight(c); //a guess counts for nothing
        int result = role;
        if (weight >= 0) {
            //a card that only draws cards is never what a deck is about, however typical it is
            result += reading.confidence * (weight - AVERAGE) / (role <= 15 ? 500 : 200);
        }
        return Math.max(0, Math.min(100, result + (Boolean.getBoolean("rival.nostart") ? Lessons.get(DeckReader.name(c)) : Lessons.all(DeckReader.name(c))) + Brain.bonus("value", ai, c)));
    }

    /** What the card does, without knowing the deck. */
    static int role(final Card c) {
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

    /** After the AI has chosen its blockers. */
    public static void blocks(final Player ai, final forge.game.combat.Combat combat) {
        if (has("Y", ai) && plays(ai)) {
            guard(() -> {
                Abilities.blocks(ai, combat);
                return null;
            }, null);
        }
        Explore.blocks(ai, combat);
    }

    /** What a tutor finds or an ability takes back. */
    public static Card finds(final Player ai, final SpellAbility sa, final List<ZoneType> origin, final Iterable<Card> cards, final Card chosen) {
        final String name = has("Y", ai) && plays(ai) ? guard(() -> SabertoothLoop.finds(ai, sa), null) : null;
        if (name != null) {
            for (final Card c : cards) {
                if (c.getName().equals(name)) {
                    return c;
                }
            }
        }
        return Explore.finds(ai, sa, origin, cards, chosen);
    }

    /** Whether the ability is worth any card of the hand that is not a key card. */
    public static boolean discardsFor(final Player ai, final Card source) {
        return source != null && has("Y", ai) && plays(ai) && guard(() -> Abilities.discardsFor(ai, source), false);
    }

    /** The land for earthbend, or null for the original choice. */
    public static Card earth(final Player ai) {
        return has("Y", ai) && plays(ai) ? guard(() -> SabertoothLoop.earth(ai), null) : null;
    }

    /** The card for an ability that chooses one, or null for the original choice. */
    public static Card takes(final Player ai, final SpellAbility sa, final Iterable<Card> options) {
        final Card c = has("Y", ai) && plays(ai) ? guard(() -> Abilities.takes(ai, sa), null) : null;
        return c != null && com.google.common.collect.Iterables.contains(options, c) ? c : null;
    }

    /** What the AI does with this priority. */
    public static java.util.List<SpellAbility> chooses(final Player ai, final Supplier<java.util.List<SpellAbility>> choice) {
        return Explore.tries(ai, () -> {
            final java.util.List<SpellAbility> chosen = choice.get();
            final java.util.List<SpellAbility> answers = plays(ai) ? guard(() -> Must.change(ai, chosen), chosen) : chosen;
            return has("Y", ai) && plays(ai) ? guard(() -> Abilities.change(ai, answers), answers) : answers;
        });
    }

    /** Whether to counter the spell, or null if Rival does not play. */
    public static Boolean wantsToCounter(final Player ai, final SpellAbility counter, final SpellAbility target) {
        if (!plays(ai) || target == null || target.getHostCard() == null) {
            return null;
        }
        return has("c") ? guard(() -> counters(ai, counter, target), null) : null;
    }

    private static Boolean counters(final Player ai, final SpellAbility counter, final SpellAbility target) {
        if (isStopped(ai, counter)) {
            return false;
        }
        final Card spell = target.getHostCard();
        int value = importance(ai, spell) + Brain.bonus("counter", ai, spell);
        if (!target.isSpell() && Unused.hurtsItsOwner(target)) {
            return false;
        }
        if (!target.isSpell() && has("S") && Unused.isWorthStifle(ai, target)) {
            RivalLog.counter(ai, spell, 100, ABILITY_FROM, true);
            return true;
        }
        if (!target.isSpell() && has("o")) {
            //Consign to Memory waits for a trigger that matters, such as that of Balustrade Spy
            final boolean result = value >= ABILITY_FROM && isBig(target) || hurts(ai, target);
            RivalLog.counter(ai, spell, value, ABILITY_FROM, result);
            return result;
        }
        if (hurts(ai, target)) {
            value += 15;
        }
        if (target.getApi() == ApiType.Counter && target.getTargets() != null && hasPiles(ai)) {
            final SpellAbility own = target.getTargets().getFirstTargetedSpell();
            if (own != null && own.getHostCard() != null && ai.equals(own.getActivatingPlayer())
                    && (own.getHostCard().getName().equals("Doomsday") || own.getHostCard().getName().equals("Thassa's Oracle"))) {
                value = 100;
            }
        }
        if (target.getApi() == ApiType.DealDamage && target.getTargets() != null && target.getTargets().contains(ai) && ai.getLife() <= 6) {
            value += 30;
        }
        int from = Brain.number("counter.from", COUNTER_FROM);
        if (has("q") && FreeSpells.canBePaidFor(counter, target)) {
            return false;
        }
        if (counter.hasParam("UnlessCost")) {
            from -= Brain.number("counter.soft", 8); //Daze, Spell Pierce: worse with every turn
        } else if (counter.getPayCosts() != null && !counter.getPayCosts().hasManaCost() && counter.isSpell()) {
            from += Brain.number("counter.card", 8); //Force of Will: costs two cards
        }
        int more = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.getFirstSpellAbility();
            if (sa != null && sa.getApi() == ApiType.Counter && !c.equals(counter.getHostCard())) {
                more++;
            }
        }
        from -= Math.min(15, 6 * more);
        if (has("q")) {
            from = Math.max(from, FreeSpells.priceOfALand(ai, counter));
        }
        final boolean result = value >= from;
        RivalLog.counter(ai, spell, value, from, result);
        return result;
    }

    /** An ability that does more than a little value. */
    private static boolean isBig(final SpellAbility ability) {
        for (SpellAbility part = ability; part != null; part = part.getSubAbility()) {
            if (part.getApi() == null) {
                continue;
            }
            switch (part.getApi()) {
                case ChangeZone:
                    if (part.getParamOrDefault("Destination", "").contains("Battlefield") || part.getParamOrDefault("Origin", "").contains("Battlefield")) {
                        return true;
                    }
                    break;
                case Draw:
                case Token:
                case DealDamage:
                case LoseLife:
                    for (final String param : new String[] {"NumCards", "TokenAmount", "NumDmg", "LifeAmount"}) {
                        final String amount = part.getParamOrDefault(param, "1");
                        if (!amount.equals("1") && !amount.equals("2")) {
                            return true; //also X
                        }
                    }
                    break;
                case DigUntil:
                case ChangeZoneAll:
                case Destroy:
                case DestroyAll:
                case DamageAll:
                case GainControl:
                case CopySpellAbility:
                case CopyPermanent:
                case AddTurn:
                case WinsGame:
                case LosesGame:
                case Discard:
                case Sacrifice:
                    return true;
                default:
                    break;
            }
        }
        return false;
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
        final int hate = has("x") && guard(() -> ShutGraveyard.stopsTheDeck(ai, c), false) ? 150 : 0;
        return hate + (has("t") ? guard(() -> Brain.number("target", TARGET) * (importance(ai, c) - AVERAGE) + Brain.bonus("target", ai, c), 0) : 0);
    }

    /** Whether the own cards go to exile instead of the graveyard, so that nothing can be won from there. */
    public static boolean losesItsGraveyard(final Player ai) {
        return has("x") && plays(ai) && guard(() -> ShutGraveyard.isShut(ai), false);
    }

    /** The card that the opponent has to discard, or null for the original choice. */
    public static Card discard(final Player ai, final CardCollectionView choices) {
        return plays(ai) && has("d") ? guard(() -> discards(ai, choices), null) : null;
    }

    private static Card discards(final Player ai, final CardCollectionView choices) {
        Card best = null;
        int most = -1;
        for (final Card c : choices) {
            final int value = importance(ai, c) + Brain.bonus("discard", ai, c);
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

    /**
     * The original AI found nothing to do in its main phase: a card that looks for others may find an answer or a land. The
     * mana for a counterspell stays, unless the AI is about to lose.
     */
    public static SpellAbility dig(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (!plays(ai) || ai.getGame().isSimulationCopy()) {
            return null;
        }
        final SpellAbility key = has("G") ? guard(() -> KeyMana.next(ai, choices, canCast), null) : null;
        if (key != null) {
            return key;
        }
        final SpellAbility reset = has("U") ? guard(() -> Confluence.next(ai, choices, canCast), null) : null; //in the own turn after all else
        if (reset != null) {
            return reset;
        }
        final SpellAbility unused = has("F") ? guard(() -> Unused.next(ai, choices, canCast), null) : null;
        final SpellAbility answer = unused == null && has("D") ? guard(() -> Defence.last(ai, choices, canCast), null) : unused;
        return answer == null && has("g") ? guard(() -> digs(ai, choices, canCast), null) : answer;
    }

    private static SpellAbility digs(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean end = has("b") && phase.is(PhaseType.END_OF_TURN) && phase.getPlayerTurn().isOpponentOf(ai);
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai) && !end
                || ai.getCardsIn(ZoneType.Library).size() < 10) {
            return null;
        }
        final boolean danger = isInDanger(ai);
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        int kept = 0; //for the cheapest counterspell
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.getFirstSpellAbility();
            if (!danger && !end && sa != null && sa.getApi() == ApiType.Counter && c.getCMC() <= mana && !isFree(ai, c)) {
                kept = kept == 0 ? c.getCMC() : Math.min(kept, c.getCMC());
            }
        }
        SpellAbility best = null;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (!sa.isSpell() || c == null || !c.isInZone(ZoneType.Hand) || c.isPermanent() || !looksForCards(sa) || c.getCMC() > 3
                    || c.getCMC() + kept > mana || sa.usesTargeting() || sa.getPayCosts() == null || !sa.getPayCosts().hasOnlySpecificCostType(CostPartMana.class)
                    || sa.costHasManaX() || best != null && best.getHostCard().getCMC() <= c.getCMC()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sa.canPlay() && canCast.test(sa)) {
                best = sa;
            }
        }
        if (best != null) {
            RivalLog.dig(best.getHostCard(), danger);
        }
        return best;
    }

    static boolean looksForCards(final SpellAbility sa) {
        if (sa.getApi() == null) {
            return false;
        }
        switch (sa.getApi()) {
            case Draw:
            case Dig:
            case DigUntil:
            case Scry:
            case Surveil:
            case RearrangeTopOfLibrary:
                for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
                    if (part.usesTargeting() || part.getApi() == ApiType.LoseLife || part.getApi() == ApiType.Discard) {
                        return false;
                    }
                }
                return true;
            default:
                return false;
        }
    }

    /** What to do in response to the opponent, apart from a counterspell, or null. */
    public static SpellAbility answer(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (!plays(ai) || ai.getGame().getStack().isEmpty() || ai.getGame().isSimulationCopy()) {
            return null;
        }
        final SpellAbility pact = oops(ai) ? guard(() -> OopsLine.answer(ai, ai.getGame().getStack().peekAbility(), canCast), null) : null;
        if (pact != null) {
            return pact;
        }
        final SpellAbility response = guard(() -> Plans.next(ai, canCast), null);
        if (response != null) {
            return response;
        }
        final SpellAbility life = has("z") ? guard(() -> LastLife.find(ai, choices, canCast), null) : null;
        if (life != null) {
            return life;
        }
        final SpellAbility archers = has("O") ? guard(() -> Pings.answer(ai, ai.getGame().getStack().peekAbility(), choices, canCast), null) : null;
        if (archers != null) {
            return archers;
        }
        final SpellAbility lage = has("L") ? guard(() -> LandsLine.answer(ai, ai.getGame().getStack().peekAbility(), choices, canCast), null) : null;
        if (lage != null) {
            return lage;
        }
        final SpellAbility keeper = has("C", ai) ? guard(() -> Marked.protect(ai, ai.getGame().getStack().peekAbility(), choices, canCast), null) : null;
        if (keeper != null) {
            return keeper;
        }
        final SpellAbility stop = has("z") ? guard(() -> StopOracle.find(ai, choices, canCast), null) : null;
        if (stop != null) {
            return stop;
        }
        final SpellAbility save = has("v") ? guard(() -> Growth.save(ai, choices, canCast), null) : null;
        if (save != null) {
            return save;
        }
        final SpellAbility yard = has("r", ai) ? guard(() -> YardHate.answer(ai, ai.getGame().getStack().peekAbility(), choices, canCast), null) : null;
        if (yard != null) {
            return yard;
        }
        final SpellAbility answer = has("y") ? guard(() -> GraveyardAnswer.find(ai, choices, canCast), null) : null;
        return answer == null && has("b") ? guard(() -> Timing.answer(ai, choices, canCast), null) : answer;
    }

    /** Triggers that go on the stack at the same time. */
    public static void together(final Player ai, final List<SpellAbility> triggers) {
        if (has("O") && plays(ai)) {
            Pings.together(triggers);
        }
    }

    /** Several small damage triggers kill one creature together: aims this one, or false for the original choice. */
    public static boolean aimsTogether(final Player ai, final SpellAbility sa, final int damage) {
        final Card c = has("O") && plays(ai) ? guard(() -> Pings.aim(ai, sa, damage), null) : null;
        if (c != null) {
            sa.getTargets().add(c);
        }
        return c != null;
    }

    /** What to do with an own spell or ability on the stack, or null for nothing. */
    public static SpellAbility goesOn(final Player ai, final SpellAbility top) {
        if (!plays(ai) || ai.getGame().isSimulationCopy()) {
            return null;
        }
        final SpellAbility response = guard(() -> Plans.next(ai, sa -> forge.ai.ComputerUtilCost.canPayCost(sa, ai, false)), null);
        if (response != null) {
            return response;
        }
        final boolean storms = storms(ai);
        final SpellAbility cracked = storms ? guard(() -> StormPlan.respond(ai, top), null) : null;
        if (cracked != null) {
            return cracked;
        }
        if (!storms && has("J") && guard(() -> EchoLine.isDeck(ai), false)) {
            final SpellAbility diamond = guard(() -> EchoLine.respond(ai, top), null);
            if (diamond != null) {
                return diamond;
            }
        }
        final SpellAbility keeps = has("S") ? guard(() -> Unused.keeps(ai, top), null) : null;
        return keeps == null && hasPiles(ai) ? guard(() -> Piles.crack(ai, top), null) : keeps;
    }

    /** The main deck for the next game of a match, or null for the original plan. */
    public static List<forge.item.PaperCard> sideboards(final Player ai, final List<forge.item.PaperCard> main, final List<forge.item.PaperCard> sideboard) {
        return has("B") && plays(ai) ? guard(() -> Sideboard.plan(ai, main, sideboard), null) : null;
    }

    /** Two legends with one name: the fresh Ring without burden, the creature that does not leave at end of turn; null: the original choice. */
    public static Card keepsLegend(final Player ai, final Iterable<Card> options) {
        final Card wanted = plays(ai) ? guard(() -> Plans.best("pick.legend", ai, null, options), null) : null;
        if (wanted != null) {
            return wanted;
        }
        return has("R") && plays(ai) ? guard(() -> {
            Card best = null;
            int least = 0;
            boolean differs = false;
            for (final Card c : options) {
                final int ready = !c.isCreature() || CombatUtil.canAttack(c) ? 0 : c.isTapped() ? 2 : 1; //the new one cannot attack yet
                final int bad = (c.hasSVar("EndOfTurnLeavePlay") ? 100 : 0) + ready + c.getCounters(forge.game.card.CounterType.getType("BURDEN"));
                differs |= best != null && bad != least;
                if (best == null || bad < least) {
                    best = c;
                    least = bad;
                }
            }
            return differs ? best : null;
        }, null) : null;
    }

    /** The One Ring: more cards than the hand can hold are still better cards, while the life and the library allow it. */
    public static boolean drawsWithTheRing(final Player ai, final int burden) {
        return has("R") && plays(ai) && guard(() -> !Plans.ringKills(ai, burden) && ai.getLife() > 2 * (burden + 1 - Plans.lifeEachTurn(ai)) + Brain.number("ring.life", 5)
                && ai.getCardsIn(ZoneType.Library).size() > burden + 8
                && ai.getCardsIn(ZoneType.Hand).size() + burden + 1 <= Brain.number("ring.hand", 11), false);
    }

    /** Whether Acererak goes through the dungeon again and again, for nothing. */
    public static boolean loopsFree(final Player ai) {
        return ai != null && has("A") && plays(ai) && guard(() -> FreeEngine.loops(ai), false);
    }

    /** The search for a storm turn found nothing: seven new cards with Echo of Eons. */
    /** Whether {@link StormPlan} plays the deck. */
    private static boolean storms(final Player ai) {
        return has("Q", ai) && Brain.number("storm.solver", 1) > 0 && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> StormPlan.isDeck(ai), false);
    }

    public static SpellAbility withoutASureWin(final Player ai, final Predicate<SpellAbility> canCast) {
        return !storms(ai) && has("E") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> EchoLine.isDeck(ai), false)
                ? guard(() -> EchoLine.next(ai, canCast), null) : null;
    }

    /** What to do before all else: Wasteland at the best moment, or Mishra's Bauble. Null for the original choice. */
    public static SpellAbility first(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> payable) {
        if (!plays(ai) || ai.getGame().isSimulationCopy()) {
            return null;
        }
        final SpellAbility tax = Brain.number("tax", 1) > 0 ? guard(() -> Tax.next(ai, choices, payable), null) : null;
        if (tax != null) {
            return tax;
        }
        final Predicate<SpellAbility> canCast = has("X") && guard(() -> LandsLine.holds(ai), false)
                ? sa -> payable.test(sa) && !guard(() -> LandsLine.reserves(ai, sa), false) : payable;
        final SpellAbility life = has("z") && ai.getGame().getStack().isEmpty() ? guard(() -> LastLife.find(ai, choices, canCast), null) : null;
        if (life != null) {
            return life;
        }
        final SpellAbility storm = storms(ai) ? guard(() -> StormPlan.next(ai, canCast), null) : null;
        if (storm != null) {
            return storm;
        }
        final SpellAbility oops = oops(ai) ? guard(() -> OopsLine.next(ai, canCast), null) : null;
        if (oops != null) {
            return oops;
        }
        final SpellAbility plan = guard(() -> Plans.next(ai, canCast), null);
        if (plan != null) {
            return plan;
        }
        final SpellAbility planned = Brain.hasRules("play") ? guard(() -> planned(ai, choices, canCast), null) : null;
        if (planned != null) {
            return planned;
        }
        final SpellAbility used = Brain.hasRules("use") ? guard(() -> used(ai, choices, canCast), null) : null;
        if (used != null) {
            return used;
        }
        final SpellAbility surveil = has("I") && !hasPiles(ai) ? guard(() -> SurveilLand.next(ai, choices, canCast), null) : null;
        if (surveil != null) {
            return surveil;
        }
        final SpellAbility engine = has("A") ? guard(() -> FreeEngine.next(ai, choices, canCast), null) : null;
        if (engine != null) {
            return engine;
        }
        if (hasPiles(ai)) {
            final SpellAbility step = guard(() -> Piles.next(ai, choices, canCast), null);
            if (step != null) {
                return step;
            }
        }
        if (hasWelderCam(ai)) {
            final SpellAbility step = guard(() -> WelderLoop.next(ai, choices, canCast), null);
            if (step != null) {
                return step;
            }
        }
        if (has("G") && hasKarn(ai)) {
            final SpellAbility melt = guard(() -> KarnMelt.next(ai, choices, canCast), null);
            if (melt != null) {
                return melt;
            }
        }
        if (hasKarn(ai)) {
            final SpellAbility step = guard(() -> KarnWish.next(ai, choices, canCast), null);
            if (step != null) {
                return step;
            }
        }
        final SpellAbility confluence = has("U") && !ai.getGame().getPhaseHandler().isPlayerTurn(ai) ? guard(() -> Confluence.next(ai, choices, canCast), null) : null;
        if (confluence != null) {
            return confluence;
        }
        if (has("D")) {
            final SpellAbility karakas = guard(() -> Defence.karakas(ai, choices), null);
            final SpellAbility sweeper = karakas == null ? guard(() -> Defence.sweeper(ai, choices, canCast), null) : karakas;
            if (sweeper != null) {
                return sweeper;
            }
        }
        final SpellAbility ending = has("C", ai) ? guard(() -> Marked.ending(ai, choices, canCast), null) : null;
        final SpellAbility goyf = ending == null && has("C", ai) ? guard(() -> Marked.goyf(ai, choices, canCast), null) : ending;
        final SpellAbility ranger = goyf == null && has("C", ai) ? guard(() -> Marked.ranger(ai, choices, canCast), null) : goyf;
        if (ranger != null) {
            return ranger;
        }
        final SpellAbility warp = has("S") ? guard(() -> Unused.warps(ai, choices, canCast), null) : null;
        if (warp != null) {
            return warp;
        }
        final SpellAbility lands = has("L") ? guard(() -> LandsLine.next(ai, choices, canCast), null) : null;
        if (lands != null) {
            return lands;
        }
        final SpellAbility land = has("w") ? guard(() -> Timing.wasteland(ai, choices), null) : null;
        final SpellAbility look = land == null && has("u") ? guard(() -> Bauble.next(ai, choices, canCast), null) : land;
        return look == null && has("v") ? guard(() -> Growth.next(ai, choices, canCast), null) : look;
    }

    /** What to throw away from the own hand, or null for the original choice. */
    public static CardCollection throwsAway(final Player ai, final SpellAbility sa, final CardCollectionView options, final int min, final int max) {
        if (min == 0 && max > 0 && plays(ai)) { //"you may" (Mox Diamond)
            final Card one = guard(() -> Plans.best("pick.discard", ai, sa, options), null);
            return one == null ? null : new CardCollection(one);
        }
        final CardCollection small = has("Y", ai) && plays(ai) ? guard(() -> Abilities.throwsAway(ai, sa, new CardCollection(options), min), null) : null;
        return small != null ? small : plays(ai) ? guard(() -> Plans.best("pick.discard", ai, sa, options, min), null) : null;
    }

    /** What may pay for a cost that sacrifices something. */
    public static CardCollection sacrifices(final Player ai, final SpellAbility sa, final CardCollection options, final int amount) {
        return plays(ai) ? guard(() -> Plans.sacrifices(ai, sa, options, amount), options) : options;
    }

    /** The card name for a spell that asks for one, or null for the original choice. */
    public static String names(final Player ai, final SpellAbility sa) {
        final String planned = plays(ai) ? guard(() -> Plans.name(ai, sa), null) : null;
        return planned == null && has("T", ai) && plays(ai) ? guard(() -> Naming.name(ai, sa), null) : planned;
    }

    /** Which card to dredge back, or null for the original choice. */
    public static forge.game.replacement.ReplacementEffect dredge(final Player ai, final List<forge.game.replacement.ReplacementEffect> options) {
        return plays(ai) && Brain.hasRules("pick.dredge") ? guard(() -> Plans.dredge(ai, options), null) : null;
    }

    /** Whether to dredge, or null for the original choice. */
    public static Boolean dredges(final Player ai, final forge.game.replacement.ReplacementEffect effect) {
        return plays(ai) && Brain.hasRules("pick.dredge") ? guard(() -> Plans.dredges(ai, effect), null) : null;
    }

    /** Surveil: whether the card goes to the graveyard, where the original AI wants the given result. */
    public static boolean mills(final Player ai, final Card c, final boolean original) {
        final int bonus = plays(ai) && Brain.hasRules("pick.surveil") ? guard(() -> Brain.bonus("pick.surveil", ai, c), 0) : 0;
        if (bonus != 0) {
            return bonus > 0;
        }
        if (hasPiles(ai)) {
            return guard(() -> Piles.mills(ai, c, original), original);
        }
        return original || has("v") && plays(ai) && guard(() -> Growth.discards(ai, c), false);
    }

    /** Whether the AI plays a Doomsday deck, which has its own rules ({@link Piles}). */
    public static boolean hasPiles(final Player ai) {
        return has("z") && plays(ai) && guard(() -> Piles.isDeck(ai), false);
    }

    private static boolean hasWelderCam(final Player ai) {
        return has("W") && plays(ai) && guard(() -> WelderLoop.isDeck(ai), false);
    }

    /** Whether what it searches for and puts back follows the plan of the deck, and not the combos of the original AI. */
    public static boolean knowsItsDeck(final Player ai) {
        return fromTheBrain || hasPiles(ai) || hasWelderCam(ai) || hasKarn(ai);
    }

    /** The creature type to name, or null for the original choice. */
    public static String type(final Player ai, final SpellAbility sa) {
        return hasPiles(ai) ? guard(() -> Piles.type(sa), null) : null;
    }

    /** In a copied game: hides which cards the deck of the opponent has, not only where they are. */
    public static void playsFair(final Game copy, final forge.ai.simulation.GameCopier copier, final Player ai, final java.util.Random random) {
        if (has("f") && plays(ai)) {
            guard(() -> {
                Unknown.replace(copy, copier, ai, random);
                return true;
            }, false);
        }
    }

    /** Phelia attacks to take the counters off Chalice of the Void, also into a blocker. */
    public static boolean mustAttack(final Player ai, final Card attacker) {
        return attacker.getName().equals("Phelia, Exuberant Shepherd") && Brain.number("phelia", 1) == 1 && plays(ai)
                && guard(() -> Phelia.unlocks(ai), false);
    }

    /** A setting of the AI profile, such as "number ai.AI_IN_DANGER_THRESHOLD 8" in the rules file; 1 and 0 for true and false. */
    public static String setting(final Player ai, final forge.ai.AiProps name, final String original) {
        if (Explore.hasMix()) {
            final String chance = Explore.setting(ai, name.toString());
            return chance == null ? original : chance;
        }
        if (!Brain.hasSettings() || !plays(ai)) {
            return original;
        }
        final int value = Brain.number("ai." + name, Integer.MIN_VALUE);
        return value == Integer.MIN_VALUE ? original
                : (original == null || original.isEmpty() ? name.getDefault() : original).matches("true|false") ? String.valueOf(value != 0) : String.valueOf(value);
    }

    /** A spell that Chalice of the Void counters is no play. */
    public static boolean isStopped(final Player ai, final SpellAbility sa) {
        return Explore.isHeld(ai, sa) || Brain.number("chalice", 1) == 1 && plays(ai) && guard(() -> Chalice.stops(ai, sa), false);
    }

    /** Whether to pay for an effect of the own spell that the original AI would leave out: Wrath of the Skies. */
    public static boolean pays(final Player ai, final SpellAbility sa) {
        return has("D") && plays(ai) && guard(() -> Defence.isOwnWrath(ai, sa), false) || oops(ai) && guard(() -> OopsLine.pays(ai, sa), false);
    }

    /** Whether {@link OopsLine} plays the deck. */
    private static boolean oops(final Player ai) {
        return has("P") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> OopsLine.isDeck(ai), false);
    }

    /** Balustrade Spy: the own library, because the win follows. */
    public static boolean millsItself(final Player ai) {
        return oops(ai) && guard(() -> OopsLine.millsItself(ai), false);
    }

    /** The cards of the opening hand that go to the bottom, or null for the original choice. */
    public static CardCollectionView bottoms(final Player ai, final CardCollectionView hand, final int amount) {
        if (amount > 0 && oops(ai)) {
            return guard(() -> OopsLine.bottoms(ai, hand, amount), null);
        }
        return amount > 0 && has("M") && plays(ai) ? guard(() -> Mulligan.bottoms(ai, hand, amount), null) : null;
    }

    /** A number to choose for an own spell, or -1 for the original choice. */
    public static int number(final Player ai, final SpellAbility sa, final int max) {
        return has("D") && plays(ai) ? guard(() -> Defence.energy(ai, sa, max), -1) : -1;
    }

    private static boolean hasKarn(final Player ai) {
        return has("K") && plays(ai) && guard(() -> KarnWish.isIn(ai), false);
    }

    /** Aims a triggered ability of the own deck. False for the original choice. */
    public static boolean aims(final Player ai, final SpellAbility sa) {
        if (sa.isTrigger() && sa.getHostCard() != null && sa.getHostCard().getName().equals("Phelia, Exuberant Shepherd") && Brain.number("phelia", 1) == 1 && plays(ai)) {
            return guard(() -> Phelia.aims(ai, sa), false);
        }
        return sa.isTrigger() && hasWelderCam(ai) && guard(() -> WelderLoop.aims(ai, sa), false);
    }

    /** The order for the top of the library, bottom first, or null for the original one. */
    public static CardCollectionView order(final Player ai, final CardCollectionView cards, final SpellAbility source) {
        return hasPiles(ai) && cards.getFirst().getOwner().equals(ai)
                ? guard(() -> Piles.order(ai, cards, source != null && source.getHostCard().getName().equals("Doomsday")), null) : null;
    }

    /** Ponder: whether to shuffle, or null for the original choice. */
    public static Boolean shuffles(final Player ai, final Player owner) {
        return hasPiles(ai) && ai.equals(owner) ? guard(() -> Piles.shuffles(ai), null) : null;
    }

    /** The card for the hand, or null for the original choice. */
    public static Card take(final Player ai, final SpellAbility sa, final Iterable<Card> options) {
        return hasPiles(ai) && !sa.usesTargeting() ? guard(() -> Piles.take(ai, options), null) : null;
    }

    /** Whether Ad Nauseam goes on; the original AI stops after one card. */
    public static boolean another(final Player ai, final SpellAbility sa) {
        return sa != null && sa.getHostCard() != null && sa.getHostCard().getName().equals("Ad Nauseam") && plays(ai)
                && guard(() -> StormPlan.another(ai), false);
    }

    /** Infernal Tutor: the card of the hand that gets a second copy; null for the original choice. */
    public static CardCollectionView reveals(final Player ai, final CardCollectionView valid, final int min, final int max) {
        if (min != 1 || max != 1 || valid.size() < 2 || !storms(ai)) {
            return null;
        }
        final Card c = guard(() -> StormPlan.reveals(ai, valid), null);
        return c == null ? null : new CardCollection(c);
    }

    /** Higher: this land pays last. Wasteland stays untapped while the opponent can make Marit Lage (a player's advice). */
    public static int manaScore(final Card c) {
        final String name = c.getName();
        if (!name.equals("Wasteland") && !name.equals("Strip Mine") && !name.equals("Ghost Quarter")) {
            return Abilities.manaScore(c);
        }
        final Player ai = c.getController();
        return ai != null && has("w") && plays(ai) && ai.getOpponents().getCardsIn(ZoneType.Battlefield).anyMatch(l -> l.getName().equals("Dark Depths"))
                && ai.getOpponents().getCardsIn(ZoneType.Battlefield).anyMatch(l -> l.getName().equals("Thespian's Stage")) ? 50 : 0;
    }

    /** Of two lands that are as good, the one that could still be used. */
    public static int landBonus(final Player ai, final Card land) {
        return has("w") && land.isUntapped() && plays(ai) ? 10 : 0;
    }

    /** The card that goes from the hand to the library, or what Doomsday keeps. Null for the original choice. */
    public static Card putBack(final Player ai, final ZoneType destination, final List<ZoneType> origin, final CardCollectionView options) {
        fromTheBrain = false;
        takesNone = false;
        if (options.isEmpty() || !plays(ai)) {
            return null;
        }
        final Card forStorm = storms(ai) ? guard(() -> destination == ZoneType.Exile && origin.contains(ZoneType.Hand) ? StormPlan.imprint(ai, options) : StormPlan.search(ai, options), null) : null;
        if (forStorm != null) {
            fromTheBrain = true;
            return forStorm;
        }
        if (destination == ZoneType.Exile && origin.contains(ZoneType.Hand) && storms(ai) && guard(() -> StormPlan.imprintsNothing(ai), false)) {
            takesNone = true;
            return null;
        }
        final Card forOops = oops(ai) ? guard(() -> OopsLine.choose(ai, destination, origin, options), null) : null;
        if (forOops != null) {
            fromTheBrain = true;
            return forOops;
        }
        final Card wanted = guard(() -> searches(ai, destination, origin, options), null);
        if (wanted != null) {
            fromTheBrain = true;
            return wanted;
        }
        if (destination == ZoneType.Exile && origin.contains(ZoneType.Hand)) {
            final Card imprint = guard(() -> Plans.best("pick.imprint", ai, null, options), null);
            fromTheBrain = imprint != null;
            takesNone = imprint == null && Brain.hasRules("pick.imprint") && guard(() -> options.allMatch(c -> Brain.bonus("pick.imprint", ai, c) <= Plans.NEVER), false);
            return imprint;
        }
        if (has("A") && destination == ZoneType.Battlefield && origin.contains(ZoneType.Hand)) {
            final Card engine = guard(() -> FreeEngine.choose(ai, options), null);
            fromTheBrain = engine != null;
            return engine;
        }
        if (destination == ZoneType.Battlefield && origin.contains(ZoneType.Library) && Brain.number("tax", 1) > 0) {
            final Card land = guard(() -> Tax.search(ai, options), null);
            if (land != null) {
                fromTheBrain = true;
                return land;
            }
        }
        if (has("I") && destination == ZoneType.Battlefield && origin.contains(ZoneType.Library)) {
            final Card land = guard(() -> SurveilLand.search(ai, options), null);
            if (land != null) {
                fromTheBrain = true;
                return land;
            }
        }
        if (has("L") && destination == ZoneType.Battlefield && origin.contains(ZoneType.Library)) {
            final Card land = guard(() -> LandsLine.search(ai, options), null);
            if (land != null) {
                fromTheBrain = true; //also with the plan of the original AI for Dark Depths
                return land;
            }
        }
        if (has("J") && (destination == ZoneType.Hand || destination == ZoneType.Battlefield) && (origin.contains(ZoneType.Library) || origin.contains(ZoneType.Sideboard)) && guard(() -> EchoLine.isDeck(ai), false)) {
            final Card half = guard(() -> EchoLine.search(ai, destination, options), null);
            if (half != null) {
                fromTheBrain = true;
                return half;
            }
        }
        if (has("N", ai) && destination == ZoneType.Battlefield && origin.contains(ZoneType.Library) && !hasWelderCam(ai) && !guard(() -> hasPiles(ai), false)) {
            final Card land = guard(() -> FetchedLand.search(ai, options), null);
            if (land != null) {
                fromTheBrain = true;
                return land;
            }
        }
        if (destination == ZoneType.Hand && origin.contains(ZoneType.Sideboard) && hasKarn(ai)) {
            return guard(() -> KarnWish.choose(ai, options), null);
        }
        if ((destination == ZoneType.Graveyard || destination == ZoneType.Battlefield) && origin.contains(ZoneType.Library) && hasWelderCam(ai)) {
            return guard(() -> WelderLoop.search(ai, destination, options), null);
        }
        if (destination != ZoneType.Library) {
            return null;
        }
        final boolean fromHand = origin.size() == 1 && origin.contains(ZoneType.Hand), doomsday = origin.contains(ZoneType.Library) && origin.contains(ZoneType.Graveyard);
        if ((fromHand || doomsday) && hasPiles(ai)) {
            return guard(() -> Piles.choose(ai, doomsday, options), null);
        }
        return has("b") && fromHand ? guard(() -> Timing.putBack(ai, options), null) : null;
    }

    /** Whether Force of Will or Daze may be used on a spell that costs less than they are usually kept for. */
    public static boolean ignoresMinimum(final Player ai, final SpellAbility target) {
        return has("m") && plays(ai) && guard(() -> Timing.isWorthAFreeCounterspell(ai, target), false);
    }

    /** Whether no mana has to stay open for the counterspell (Daze). */
    public static boolean isFree(final Player ai, final Card c) {
        return has("e") && plays(ai) && guard(() -> FreeSpells.isFree(ai, c), false);
    }

    /** The lands that go back to the hand as a cost, or null for the original choice. */
    public static CardCollection returns(final Player ai, final CardCollection options, final int amount) {
        final CardCollection elf = has("Y", ai) && plays(ai) ? guard(() -> Abilities.returns(ai, options, amount), null) : null;
        if (elf != null) {
            return elf;
        }
        return has("e") && plays(ai) ? guard(() -> FreeSpells.returns(ai, options, amount), null) : null;
    }

    /** How often the opponent has to pay against the counterspell (Flusterstorm). */
    public static int copies(final Player ai, final SpellAbility counter) {
        return has("q") && plays(ai) ? guard(() -> FreeSpells.copies(counter), 1) : 1;
    }

    /** A counterspell that the opponent just pays for, or that costs more than it is worth: not even to look ahead. */
    public static boolean wastesCounter(final Player ai, final SpellAbility counter, final SpellAbility target) {
        return has("q") && plays(ai) && target != null && target.getHostCard() != null && guard(() -> FreeSpells.canBePaidFor(counter, target)
                || importance(ai, target.getHostCard()) < FreeSpells.priceOfALand(ai, counter) && Boolean.FALSE.equals(counters(ai, counter, target)), false);
    }

    /** The cards from the hand that pay for a counterspell, or null for the original choice. */
    public static CardCollection pitches(final Player ai, final CardCollection options, final int amount, final SpellAbility sa) {
        final CardCollection wanted = plays(ai) ? guard(() -> Plans.best("pick.exile", ai, sa, options, amount), null) : null;
        if (wanted != null) {
            return wanted;
        }
        return has("q") && plays(ai) ? guard(() -> FreeSpells.pitches(ai, options, amount, sa), null) : null;
    }

    static boolean isTooLate(final Player ai, final Card c) {
        return has("q") && FreeSpells.isTooLate(ai, c);
    }

    /** Of two ways to pay for a counterspell. */
    public static int paymentBonus(final Player ai, final SpellAbility sa) {
        return has("e") && plays(ai) ? guard(() -> FreeSpells.preference(ai, sa), 0) : 0;
    }

    /** City of Traitors gives its mana before the next land takes it away. The mana ability, or null. */
    public static SpellAbility tapFirst(final Player ai) {
        return has("l") && plays(ai) && !ai.getGame().isSimulationCopy() ? guard(() -> FadingLand.next(ai), null) : null;
    }

    /** Whether the land stays in the hand so that City of Traitors stays in play. */
    public static boolean keepsLand(final Player ai, final Card land) {
        if (storms(ai) && guard(() -> StormPlan.keepsLand(ai, land), false)) {
            return true;
        }
        if (plays(ai) && Brain.hasRules("land") && guard(() -> Plans.keepsLand(ai, land), false)) {
            return true;
        }
        return has("l") && plays(ai) && guard(() -> FadingLand.keepsLand(ai, land), false) || hasPiles(ai) && guard(() -> Piles.keepsLand(ai, land), false);
    }

    /** The spell that the rules of the brain file want first. */
    private static SpellAbility planned(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        SpellAbility best = null;
        int most = 0;
        for (final SpellAbility sa : choices) {
            if (!sa.isSpell() || sa.getHostCard() == null || !sa.getHostCard().isInZone(ZoneType.Hand)) {
                continue;
            }
            final int bonus = Brain.bonus("play", ai, sa.getHostCard());
            if (bonus <= most) {
                continue;
            }
            if (isPossible(ai, sa, canCast)) {
                best = sa;
                most = bonus;
                continue;
            }
            //free with Omniscience, or for another cost
            for (final SpellAbility other : forge.ai.ComputerUtilAbility.getOriginalAndAltCostAbilities(java.util.Collections.singletonList(sa), ai)) {
                if (other != sa && isPossible(ai, other, canCast)) {
                    best = other;
                    most = bonus;
                    break;
                }
            }
        }
        return best;
    }

    /** Whether the last card of {@link #putBack} came from the rules of the brain file. */
    private static volatile boolean fromTheBrain;
    /** The rules never want one of the cards that {@link #putBack} was asked about. */
    private static volatile boolean takesNone;

    public static boolean takesNone() {
        return takesNone;
    }

    private static Card searches(final Player ai, final ZoneType destination, final List<ZoneType> origin, final CardCollectionView options) {
        final String kind = "search." + destination.name().toLowerCase(java.util.Locale.ROOT);
        if (!Brain.hasRules(kind) || !origin.contains(ZoneType.Library) && !origin.contains(ZoneType.Sideboard)
                && !(destination == ZoneType.Battlefield && origin.contains(ZoneType.Hand))) {
            return null;
        }
        Card best = null;
        int most = 0;
        for (final Card c : options) {
            final int bonus = Brain.bonus(kind, ai, c);
            if (bonus > most) {
                best = c;
                most = bonus;
            }
        }
        return best;
    }

    /** Whether to keep the opening hand, by the rules of the brain file; null: as the original AI does. */
    public static Boolean keepsHand(final Player ai, final int cardsToReturn) {
        if (!plays(ai)) {
            return null;
        }
        if (oops(ai)) {
            return guard(() -> OopsLine.keeps(ai, cardsToReturn), null);
        }
        final Boolean hate = has("M") ? guard(() -> Mulligan.forHate(ai, cardsToReturn), null) : null;
        if (hate != null) {
            return hate;
        }
        final Boolean rule = Brain.hasRules("keep") ? guard(() -> Brain.keeps(ai, cardsToReturn), null) : null;
        if (rule == null && cardsToReturn == 0 && has("H", ai) && guard(() -> Brain.mulls(ai), false)) {
            return !Explore.idle(ai, "rule", true);
        }
        return rule == null && has("M") ? guard(() -> Mulligan.keeps(ai, cardsToReturn), null) : rule;
    }

    /** What the rules used this turn already. */
    private static final java.util.Map<Player, java.util.Set<String>> USED = java.util.Collections.synchronizedMap(new Notes<>());

    /** The ability that the rules of the brain file want, each one once in a turn, so that nothing goes round in circles. */
    private static SpellAbility used(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        final String turn = "turn " + phase.getTurn();
        java.util.Set<String> used = USED.get(ai);
        if (used == null || !used.contains(turn)) {
            used = new java.util.HashSet<>();
            used.add(turn);
            USED.put(ai, used);
        }
        SpellAbility best = null;
        int most = 0;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (!sa.isActivatedAbility() || sa.isManaAbility() || c == null || used.contains(c.getId() + " " + sa.getDescription())) {
                continue;
            }
            final int bonus = Brain.bonus("use", ai, c, sa);
            if (bonus > most && isPossible(ai, sa, canCast)) {
                best = sa;
                most = bonus;
            }
        }
        if (best != null) {
            used.add(best.getHostCard().getId() + " " + best.getDescription());
        }
        return best;
    }

    /** With targets, only if the original AI finds some. */
    private static boolean isPossible(final Player ai, final SpellAbility sa, final Predicate<SpellAbility> canCast) {
        sa.setActivatingPlayer(ai);
        return sa.canPlay() && canCast.test(sa) && (!sa.usesTargeting()
                || ((forge.ai.PlayerControllerAi) ai.getController()).getAi().canPlaySa(sa) == forge.ai.AiPlayDecision.WillPlay);
    }

    private static boolean waitsForTheBrain(final Player ai, final SpellAbility sa) {
        return Brain.hasRules("play") && sa.isSpell() && sa.getHostCard() != null && plays(ai) && !ai.getGame().isSimulationCopy()
                && ai.getGame().getPhaseHandler().isPlayerTurn(ai) && guard(() -> Brain.bonus("play", ai, sa.getHostCard()) < 0, false);
    }

    /** Whether the plan of the rules file forbids this card for now (Mox Diamond without a land to spare). */
    public static boolean waitsForThePlan(final Player ai, final Card c) {
        return plays(ai) && c.getFirstSpellAbility() != null && guard(() -> Plans.waits(ai, c.getFirstSpellAbility()), false);
    }

    /** Whether the mark AI:RemoveDeck:All does not count for the card. */
    public static boolean knows(final Card c) {
        return plays(c.getController()) && guard(() -> Marked.isSimple(c), false); //the other AI profiles stay as they are
    }

    /** What to leave out of the choices now. */
    public static boolean waits(final Player ai, final SpellAbility sa) {
        if (sa.getHostCard() != null && sa.getHostCard().isInZone(ZoneType.Command) && sa.getDescription().startsWith("Companion - Put")
                && plays(ai) && guard(() -> Timing.hasSpellToCast(ai), false)) {
            return true; //the companion comes when there is nothing else to do
        }
        if (sa.isWarp() && plays(ai) && sa.getHostCard() != null && sa.getHostCard().isInZone(ZoneType.Hand) && guard(() -> {
            final SpellAbility whole = sa.getHostCard().getFirstSpellAbility();
            whole.setActivatingPlayer(ai);
            return whole != sa && !whole.isWarp() && forge.ai.ComputerUtilCost.canPayCost(whole, ai, false);
        }, false)) {
            return true; //enough mana to keep it: Quantum Riddler
        }
        return waitsForCombat(ai, sa) || waitsForTheBrain(ai, sa)
                || oops(ai) && guard(() -> OopsLine.waits(ai, sa), false)
                || storms(ai) && guard(() -> StormPlan.waits(ai, sa), false)
                || plays(ai) && Marked.waits(sa)
                || plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> Plans.waits(ai, sa), false)
                || has("R") && plays(ai) && sa.isActivatedAbility() && sa.getHostCard() != null && sa.getHostCard().getName().equals("The One Ring")
                        && guard(() -> Plans.ringKills(ai, Plans.burden(sa.getHostCard())), false)
                || has("I") && plays(ai) && !ai.getGame().isSimulationCopy() && !hasPiles(ai) && guard(() -> SurveilLand.waits(ai, sa), false)
                || has("L") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> LandsLine.waits(ai, sa), false)
                || has("X") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> LandsLine.reserves(ai, sa), false)
                || has("A") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> FreeEngine.waits(ai, sa), false)
                || has("J") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> EchoLine.waits(ai, sa), false)
                || has("D") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> Defence.waits(ai, sa), false)
                || has("n") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> Progress.isMissing(ai, sa), false)
                || !ai.getGame().isSimulationCopy() && hasWelderCam(ai) && guard(() -> WelderLoop.waits(ai, sa), false)
                || !ai.getGame().isSimulationCopy() && hasPiles(ai) && guard(() -> Piles.waits(ai, sa), false)
                || has("x") && plays(ai) && guard(() -> ShutGraveyard.waits(ai, sa), false)
                || has("u") && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> Bauble.waits(ai, sa), false)
                || has("y") && plays(ai) && guard(() -> GraveyardAnswer.waits(ai, sa), false)
                || has("r", ai) && plays(ai) && !ai.getGame().isSimulationCopy() && guard(() -> YardHate.waits(ai, sa), false)
                || (has("w") && sa.isActivatedAbility() || has("b") && sa.isSpell()) && plays(ai) && !ai.getGame().isSimulationCopy()
                        && guard(() -> Timing.waits(ai, sa), false);
    }

    /** A much bigger creature is worth more than the attack of the small ones that pay for it (Hogaak, Arisen Necropolis). */
    public static boolean isWorthConvoke(final Player ai, final SpellAbility sa, final CardCollectionView creatures) {
        return has("h") && plays(ai) && guard(() -> {
            final Card c = sa.getHostCard();
            if (!sa.isSpell() || c == null || !c.isCreature() || isInDanger(ai) && ai.getCreaturesInPlay().size() <= creatures.size()) {
                return false;
            }
            int power = 0;
            for (final Card small : creatures) {
                if (!CombatUtil.canAttack(small)) {
                    continue; //summoning sick: it costs no damage
                }
                if (small.getNetCombatDamage() > Brain.number("convoke.small", 2)) {
                    return false;
                }
                power += Math.max(0, small.getNetCombatDamage());
            }
            return c.getNetPower() >= 4 && c.getNetPower() >= 2 * power;
        }, false);
    }

    /** Creatures that attacked cannot pay for it any more. */
    public static boolean castsBeforeAttack(final Player ai, final SpellAbility sa) {
        return has("h") && sa.isSpell() && plays(ai) && guard(() -> {
            final Card c = sa.getHostCard();
            return c.isCreature() && c.hasKeyword(Keyword.CONVOKE) && c.getNetPower() >= 4;
        }, false);
    }

    /**
     * An ability of a planeswalker that gives more after the opponent lost life this turn waits for the second main phase
     * (Kaito, Bane of Nightmares: attack, then draw), and so does what would use it up before.
     */
    public static boolean waitsForCombat(final Player ai, final SpellAbility sa) {
        return has("k") && sa.isPwAbility() && plays(ai) && guard(() -> {
            if (!ai.getGame().getPhaseHandler().is(PhaseType.MAIN1, ai) || !needsLostLife(sa) && (sa.usesTargeting() || !hasAbilityForLostLife(sa.getHostCard()))) {
                return false;
            }
            int blockers = 0;
            for (final Player opponent : ai.getOpponents()) {
                if (opponent.getLifeLostThisTurn() > 0) {
                    return false;
                }
                blockers += CardLists.count(opponent.getCreaturesInPlay(), c -> CombatUtil.canBlock(c));
            }
            int attackers = 0;
            for (final Card c : ai.getCreaturesInPlay()) {
                if (c.getNetCombatDamage() > 0 && CombatUtil.canAttack(c)) {
                    attackers += c.hasKeyword(Keyword.FLYING) || c.hasKeyword(Keyword.MENACE) ? 2 : 1;
                }
            }
            //the ability alone waits for any attack, all others only for one that probably gets through
            return needsLostLife(sa) ? attackers > 0 : attackers > blockers;
        }, false);
    }

    private static boolean hasAbilityForLostLife(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isPwAbility() && needsLostLife(sa)) {
                return true;
            }
        }
        return false;
    }

    private static boolean needsLostLife(final SpellAbility sa) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            for (final String value : part.getMapParams().values()) {
                if (value.contains("LostLifeThisTurn") || value.contains("LifeOppsLostThisTurn")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the own deck wins with cheap creatures that it protects with counterspells (Izzet Delver). The original AI takes
     * every deck with counterspells for a control deck, which protects its life and plays a long game.
     */
    public static boolean isTempo(final Player ai) {
        return has("a") && plays(ai) && guard(() -> hasTempoDeck(ai), false);
    }

    private static boolean hasTempoDeck(final Player ai) {
        int spells = 0, mana = 0, counters = 0, cheap = 0;
        for (final Card c : ai.getAllCards()) {
            if (c.isLand() || c.isToken() || c.isImmutable()) {
                continue;
            }
            spells++;
            mana += Math.min(6, c.getCMC());
            if (c.isCreature() && c.getCMC() <= 2) {
                cheap++;
            }
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (sa.isSpell() && sa.getApi() == ApiType.Counter) {
                    counters++;
                    break;
                }
            }
        }
        return counters >= 3 && cheap >= 7 && mana <= 2.6 * spells;
    }

    /**
     * The setting for {@link DeckPlan}. The original AI takes each deck with three counterspells or many instants for a
     * control deck, also one that is mostly creatures (Maverick, Merfolk, Energy): that one attacks.
     */
    public static String deckPlan(final Player ai, final String setting) {
        if (!"auto".equals(setting) || !has("a") || !plays(ai)) {
            return setting;
        }
        return guard(() -> {
            if (DeckPlan.forSetting(setting, ai).archetype != DeckPlan.Archetype.CONTROL) {
                return setting;
            }
            return hasTempoDeck(ai) ? "aggro" : has("s") ? creatureDeck(ai, setting) : setting; //"s" made no difference in 2,700 games
        }, setting);
    }

    private static String creatureDeck(final Player ai, final String setting) {
        int spells = 0, creatures = 0, mana = 0;
        for (final Card c : ai.getAllCards()) {
            if (!c.isLand() && !c.isToken() && !c.isImmutable() && !c.isInZone(ZoneType.Sideboard)) {
                spells++;
                creatures += c.isCreature() ? 1 : 0;
                mana += Math.min(6, c.getCMC());
            }
        }
        return 2 * creatures < spells ? setting : mana <= 2.4 * spells ? "aggro" : "midrange";
    }

    /** The creatures of an opponent win in about two attacks, or its side is much better. */
    static boolean isInDanger(final Player ai) {
        for (final Player opponent : ai.getOpponents()) {
            int power = 0;
            for (final Card c : opponent.getCreaturesInPlay()) {
                power += Math.max(0, c.getNetCombatDamage());
            }
            if (power > 0 && 2 * power >= ai.getLife() || RivalLearning.side(opponent) - RivalLearning.side(ai) > 250) {
                return true;
            }
        }
        return false;
    }

    /** For the position at the end of a look ahead: the important cards that the opponents have in play. */
    public static int term(final Player ai) {
        return plays(ai) && has("p") ? guard(() -> -threat(ai), 0) : 0;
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
