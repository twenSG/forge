package forge.model;

import java.util.concurrent.TimeUnit;

import org.tinylog.Logger;

/**
 * Loads the data of the random card-based decks after the app has started, because that takes about as long as everything
 * else together and most games never use it. What needs the data waits until it is there.
 */
public final class DeckGenLater {
    private static final long MAX_WAIT_SECONDS = 90;

    private static volatile Thread loader;

    private DeckGenLater() {
    }

    public static void start() {
        final Thread t = new Thread(() -> {
            final long start = System.nanoTime();
            try {
                FModel.loadDeckGenMatrix();
            } catch (final RuntimeException | LinkageError e) {
                Logger.error(e, "No card-based random decks"); //the other kinds of decks work without
            }
            Logger.info("Card-based deck data after " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) + " ms");
        }, "DeckGenData");
        t.setDaemon(true);
        loader = t;
        t.start();
    }

    /** Until the data is there, if it is on its way. */
    static void await() {
        final Thread t = loader;
        if (t == null || t == Thread.currentThread() || !t.isAlive()) {
            return;
        }
        try {
            t.join(TimeUnit.SECONDS.toMillis(MAX_WAIT_SECONDS));
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
