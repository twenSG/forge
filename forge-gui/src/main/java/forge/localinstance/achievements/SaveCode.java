package forge.localinstance.achievements;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

import javax.xml.parsers.DocumentBuilderFactory;

import org.tinylog.Logger;
import org.w3c.dom.Element;

import forge.ai.rival.Lessons;
import forge.game.GameType;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * A text that takes what the AI "Rival" learned and the achievements (not those of Adventure) to another device, without
 * an account or a server. Only letters and digits, because chats change other characters.
 */
public final class SaveCode {
    private static final String START = "Rival1(", END = ")";
    private static final Pattern CODE = Pattern.compile("Rival1\\(([0-9A-Za-z\\s]{4,40000})\\)");
    private static final String DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int CARD_BITS = 22, ACHIEVEMENT_BITS = 18;
    private static final int MOST = 4000; //entries of a list

    /** What a code changed. */
    public static final class Result {
        public final int cards, achievements;

        Result(final int cards0, final int achievements0) {
            cards = cards0;
            achievements = achievements0;
        }
    }

    private SaveCode() {
    }

    //---- the two buttons

    public static String make() {
        final Bits bits = new Bits();
        bits.number(Lessons.getPlayerWins());
        bits.number(Lessons.getRivalWins());

        final List<long[]> cards = new ArrayList<>();
        for (final Map.Entry<String, int[]> e : Lessons.give().entrySet()) {
            cards.add(new long[] {hash(e.getKey(), CARD_BITS), e.getValue()[0], e.getValue()[1]});
        }
        list(bits, cards, CARD_BITS);

        final List<long[]> earned = new ArrayList<>();
        for (final AchievementCollection collection : collections()) {
            for (final Achievement a : collection) {
                if (a.needSave()) {
                    earned.add(new long[] {id(collection, a), a.getBest()});
                }
            }
        }
        list(bits, earned, ACHIEVEMENT_BITS);
        return START + text(bits.bytes()) + END;
    }

    /** @return null if this is not a complete code: then nothing changed */
    public static Result read(final String text) {
        final Map<Long, int[]> cards = new HashMap<>();
        final Map<Long, Integer> earned = new HashMap<>();
        final int playerWins, rivalWins;
        try {
            final Matcher matcher = CODE.matcher(text == null ? "" : text);
            final byte[] bytes = matcher.find() ? bytes(matcher.group(1).replaceAll("\\s", "")) : null;
            if (bytes == null) {
                return null;
            }
            final Bits bits = new Bits(bytes);
            playerWins = (int) Math.min(1000000, bits.number());
            rivalWins = (int) Math.min(1000000, bits.number());
            for (final long[] entry : list(bits, CARD_BITS, 2)) {
                cards.put(entry[0], new int[] {(int) entry[1], (int) Math.min(1000000, entry[2])});
            }
            for (final long[] entry : list(bits, ACHIEVEMENT_BITS, 1)) {
                earned.put(entry[0], (int) entry[1]);
            }
        } catch (final RuntimeException e) {
            Logger.warn(e, "Not a save code");
            return null;
        }
        return new Result(Lessons.take(named(cards), playerWins, rivalWins), take(earned));
    }

    //---- cards

    /** The code has only numbers for the cards. A number that fits two cards is left out, unless one is known already. */
    private static Map<String, int[]> named(final Map<Long, int[]> cards) {
        final Map<String, int[]> result = new HashMap<>();
        if (cards.isEmpty()) {
            return result;
        }
        final Map<Long, String> names = new HashMap<>();
        for (final String name : Lessons.names()) {
            names.put(hash(name, CARD_BITS), name);
        }
        final Map<Long, String> others = new HashMap<>();
        for (final PaperCard card : FModel.getMagicDb().getCommonCards().getUniqueCards()) {
            name(card.getName(), cards, others);
            name(card.getRules().getMainPart().getName(), cards, others);
        }
        for (final Map.Entry<Long, int[]> e : cards.entrySet()) {
            final String name = names.getOrDefault(e.getKey(), others.get(e.getKey()));
            if (name != null && !name.isEmpty()) {
                result.put(name, e.getValue());
            }
        }
        return result;
    }

    private static void name(final String name, final Map<Long, int[]> cards, final Map<Long, String> names) {
        final long number = hash(name, CARD_BITS);
        if (cards.containsKey(number)) {
            names.merge(number, name, (a, b) -> a.equals(b) ? a : "");
        }
    }

    //---- achievements

    /** With the name of its file. Not Adventure: that is a save of its own. */
    static List<AchievementCollection> collections() {
        final List<AchievementCollection> result = new ArrayList<>();
        for (final GameType type : new GameType[] {GameType.Constructed, GameType.Draft, GameType.Sealed, GameType.Quest,
                GameType.PlanarConquest, GameType.Puzzle, GameType.RogueCommander}) {
            result.add(FModel.getAchievements(type));
        }
        result.add(AltWinAchievements.instance);
        result.add(PlaneswalkerAchievements.instance);
        result.add(CardActivationAchievements.instance);
        result.add(ChallengeAchievements.instance);
        return result;
    }

    static long id(final AchievementCollection collection, final Achievement a) {
        return hash(collection.getClass().getSimpleName() + ":" + a.getKey(), ACHIEVEMENT_BITS);
    }

    /** For some the lower number is better: fast wins, few cards, and the life of the opponent. */
    static boolean lowerIsBetter(final Achievement a) {
        return a.defaultValue == Integer.MAX_VALUE || a instanceof Overkill || a instanceof RagsToRiches;
    }

    private static int take(final Map<Long, Integer> earned) {
        int changed = 0;
        for (final AchievementCollection collection : collections()) {
            boolean save = false;
            for (final Achievement a : collection) {
                final Integer best = earned.get(id(collection, a));
                if (best == null || (lowerIsBetter(a) ? best >= a.getBest() : best <= a.getBest())) {
                    continue;
                }
                try {
                    final Element el = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument().createElement("a");
                    a.saveToXml(el); //so a streak that runs now stays
                    el.setAttribute("best", String.valueOf(best));
                    el.setAttribute("time", String.valueOf(new Date().getTime()));
                    a.loadFromXml(el);
                    save = true;
                    changed++;
                    a.updateTrophyImage();
                } catch (final Exception e) {
                    Logger.warn(e, "Achievement " + a.getKey());
                }
            }
            if (save) {
                collection.save();
            }
        }
        return changed;
    }

    //---- the text

    static long hash(final String name, final int bits) {
        final CRC32 crc = new CRC32();
        crc.update(name.getBytes(StandardCharsets.UTF_8));
        return crc.getValue() >>> 32 - bits;
    }

    private static int check(final byte[] bytes, final int from) {
        final CRC32 crc = new CRC32();
        crc.update(bytes, from, bytes.length - from);
        return (int) (crc.getValue() & 0xffffff);
    }

    /** A 1, three bytes to check it, and the bytes, as one large number. */
    static String text(final byte[] bytes) {
        final byte[] all = new byte[bytes.length + 4];
        System.arraycopy(bytes, 0, all, 4, bytes.length);
        final int check = check(bytes, 0);
        all[0] = 1;
        all[1] = (byte) (check >> 16);
        all[2] = (byte) (check >> 8);
        all[3] = (byte) check;
        final StringBuilder result = new StringBuilder();
        final BigInteger base = BigInteger.valueOf(62);
        for (BigInteger n = new BigInteger(1, all); n.signum() > 0;) {
            final BigInteger[] parts = n.divideAndRemainder(base);
            result.append(DIGITS.charAt(parts[1].intValue()));
            n = parts[0];
        }
        return result.reverse().toString();
    }

    /** @return null if a part is missing or wrong */
    static byte[] bytes(final String text) {
        BigInteger n = BigInteger.ZERO;
        final BigInteger base = BigInteger.valueOf(62);
        for (int i = 0; i < text.length(); i++) {
            n = n.multiply(base).add(BigInteger.valueOf(DIGITS.indexOf(text.charAt(i))));
        }
        final byte[] all = n.toByteArray();
        if (all.length < 5 || all[0] != 1
                || check(all, 4) != ((all[1] & 0xff) << 16 | (all[2] & 0xff) << 8 | all[3] & 0xff)) {
            return null;
        }
        final byte[] result = new byte[all.length - 4];
        System.arraycopy(all, 4, result, 0, result.length);
        return result;
    }

    //---- lists: sorted, so that only the small steps between the numbers are kept

    static void list(final Bits bits, final List<long[]> entries, final int size) {
        final TreeMap<Long, long[]> sorted = new TreeMap<>();
        for (final long[] entry : entries) {
            sorted.put(entry[0], entry);
        }
        bits.number(sorted.size());
        final int low = low(sorted.size(), size);
        long last = 0;
        for (final long[] entry : sorted.values()) {
            final long step = entry[0] - last;
            last = entry[0];
            for (long i = step >> low; i > 0; i--) {
                bits.add(1, 1);
            }
            bits.add(0, 1);
            bits.add(step, low);
            bits.signed(entry[1]);
            for (int i = 2; i < entry.length; i++) {
                bits.number(entry[i]);
            }
        }
    }

    static List<long[]> list(final Bits bits, final int size, final int values) {
        final long count = bits.number();
        if (count > MOST) {
            throw new IllegalArgumentException("Too many: " + count);
        }
        final int low = low((int) count, size);
        final List<long[]> result = new ArrayList<>();
        long last = 0;
        for (int i = 0; i < count; i++) {
            long high = 0;
            while (bits.get(1) == 1) {
                high++;
            }
            last += (high << low) + bits.get(low);
            final long[] entry = new long[1 + values];
            entry[0] = last;
            entry[1] = bits.signed();
            for (int j = 2; j <= values; j++) {
                entry[j] = bits.number();
            }
            result.add(entry);
        }
        return result;
    }

    private static int low(final int count, final int size) {
        int low = size;
        while (low > 0 && (1L << size - low) < count) {
            low--;
        }
        return low;
    }

    /** Numbers of any length, one after the other. */
    static final class Bits {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final byte[] in;
        private int part, used, position;

        Bits() {
            in = new byte[0];
        }

        Bits(final byte[] in0) {
            in = in0;
        }

        void add(final long value, final int count) {
            for (int i = count - 1; i >= 0; i--) {
                part = part << 1 | (int) (value >> i & 1);
                if (++used == 8) {
                    out.write(part);
                    part = used = 0;
                }
            }
        }

        /** From 0 on. Small numbers are short. */
        void number(final long value) {
            final int length = 63 - Long.numberOfLeadingZeros(value + 1);
            add(0, length);
            add(value + 1, length + 1);
        }

        void signed(final long value) {
            number(value < 0 ? -2 * value - 1 : 2 * value);
        }

        byte[] bytes() {
            if (used > 0) {
                add(0, 8 - used);
            }
            return out.toByteArray();
        }

        long get(final int count) {
            long result = 0;
            for (int i = 0; i < count; i++, position++) {
                result = result << 1 | in[position >> 3] >> 7 - (position & 7) & 1; //after the end: an exception
            }
            return result;
        }

        long number() {
            int length = 0;
            while (get(1) == 0) {
                if (++length > 40) {
                    throw new IllegalArgumentException("Too large");
                }
            }
            return (1L << length | get(length)) - 1;
        }

        long signed() {
            final long value = number();
            return (value & 1) == 1 ? -(value + 1) / 2 : value / 2;
        }
    }
}
