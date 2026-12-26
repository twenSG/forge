package forge.deck;

import forge.gui.util.SGuiChoose;
import forge.gui.util.SOptionPane;
import forge.util.Localizer;

import java.util.ArrayList;
import java.util.List;

/** The decks of one tournament of the {@link MetaDeckPack}. */
public class NetDeckMeta extends NetDeckStorageBase {
    private final boolean commander;

    private NetDeckMeta(final MetaDeckPack.Event event, final List<Deck> decks) {
        super(event.toString(), null, null, event.getFormat());
        commander = event.getFormat().equals(MetaDeckPack.DUEL_COMMANDER);
        final MetaDeckPack pack = MetaDeckPack.get();
        for (final Deck deck0 : decks) {
            final Deck deck = pack == null ? deck0 : pack.withAiNote(event.getFormat(), deck0);
            map.put(deck.getName(), deck);
        }
    }

    public boolean isCommander() {
        return commander;
    }

    /**
     * Lets the player pick a format and a tournament, or update the decks. Must not be called on the UI thread.
     * @param constructed offer the 60 card formats
     * @param commander offer Duel Commander
     */
    public static NetDeckMeta select(final boolean constructed, final boolean commander) {
        final Localizer localizer = Localizer.getInstance();
        final String update = localizer.getMessage("lblUpdateMetaDecks");
        while (true) {
            final MetaDeckPack pack = MetaDeckPack.get();
            final List<String> options = new ArrayList<>();
            String title = localizer.getMessage("lblMetaDecks");
            if (pack != null) {
                title += " (" + pack.getUpdated() + ")";
                if (constructed) {
                    options.addAll(pack.getFormats(false));
                }
                if (commander) {
                    options.addAll(pack.getFormats(true));
                }
            }
            options.add(update);

            final String option = SGuiChoose.oneOrNone(title, options);
            if (option == null) {
                return null;
            }
            if (option.equals(update)) {
                MetaDeckPack.update();
                continue;
            }
            final MetaDeckPack.Event event = SGuiChoose.oneOrNone(option, pack.getEvents(option));
            if (event == null) {
                continue; //back to the formats
            }
            final List<Deck> decks = pack.getDecks(event);
            if (decks.isEmpty()) {
                SOptionPane.showMessageDialog(localizer.getMessage("lblMetaDecksNeedNewerForge"));
                continue;
            }
            return new NetDeckMeta(event, decks);
        }
    }
}
