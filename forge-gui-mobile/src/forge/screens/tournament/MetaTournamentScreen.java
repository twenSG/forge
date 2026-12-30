package forge.screens.tournament;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import forge.Forge;
import forge.assets.FSkinFont;
import forge.deck.Deck;
import forge.deck.FDeckChooser;
import forge.deck.MetaDeckPack;
import forge.game.GameFormat;
import forge.game.GameType;
import forge.gamemodes.tournament.MetaTournament;
import forge.gamemodes.tournament.MetaTournament.Preset;
import forge.model.FModel;
import forge.screens.LaunchScreen;
import forge.screens.LoadingOverlay;
import forge.screens.home.NewGameMenu;
import forge.toolbox.FButton;
import forge.toolbox.FLabel;
import forge.toolbox.FOptionPane;
import forge.toolbox.FTextArea;
import forge.toolbox.GuiChoose;
import forge.util.Utils;

/** Enter a tournament against the AI, or go on with the one that is running. */
public class MetaTournamentScreen extends LaunchScreen {
    private static final float PADDING = Utils.scale(10);

    private final FTextArea lblStatus = add(new FTextArea(false));
    private final FButton btnStandings = add(new FButton(Forge.getLocalizer().getMessage("lblTourneyStandings")));
    private final FButton btnTrophies = add(new FButton(Forge.getLocalizer().getMessage("lblTourneyTrophies")));
    private final FButton btnDrop = add(new FButton(Forge.getLocalizer().getMessage("lblTourneyDrop")));

    public MetaTournamentScreen() {
        super(null, NewGameMenu.getMenu());

        lblStatus.setFont(FSkinFont.get(14));
        lblStatus.setTextColor(FLabel.getInlineLabelColor());
        for (final FButton button : Arrays.asList(btnStandings, btnTrophies, btnDrop)) {
            button.setFont(FSkinFont.get(16));
        }
        btnStandings.setCommand(e -> {
            final MetaTournament tournament = MetaTournament.get();
            if (tournament != null) {
                //not GuiChoose.reveal: it has no callback, and closing the list needs one
                GuiChoose.getChoices(tournament.getEvent(), -1, -1, Arrays.asList(tournament.getStandingsText().split("\n")), result -> { });
            }
        });
        btnTrophies.setCommand(e -> Forge.openScreen(new MetaTrophyScreen()));
        btnDrop.setCommand(e -> FOptionPane.showConfirmDialog(Forge.getLocalizer().getMessage("lblTourneyDropConfirm"), result -> {
            if (result) {
                MetaTournament.drop();
                refresh();
            }
        }));
        refresh();
    }

    @Override
    public void onActivate() {
        super.onActivate();
        refresh();
    }

    private void refresh() {
        final MetaTournament tournament = MetaTournament.get();
        btnStandings.setEnabled(tournament != null);
        btnDrop.setEnabled(tournament != null);
        if (tournament == null) {
            lblStatus.setText(Forge.getLocalizer().getMessage("lblTourneyIntro"));
        } else {
            lblStatus.setText(tournament.getEvent() + " - " + tournament.getFormat() + "\n\n"
                    + tournament.getRoundName() + "\n"
                    + Forge.getLocalizer().getMessage("lblTourneyRecord", tournament.getRecord()) + "\n"
                    + Forge.getLocalizer().getMessage("lblTourneyOpponent", tournament.getOpponentName()) + (tournament.getMatchScore().isEmpty() ? "" : "  (" + tournament.getMatchScore() + ")") + "\n"
                    + Forge.getLocalizer().getMessage("lblTourneyYourDeck", tournament.getUserDeck().getName()) + "\n\n"
                    + Forge.getLocalizer().getMessage("lblTourneyPressStart"));
        }
        revalidate();
    }

    @Override
    protected void doLayoutAboveBtnStart(float startY, float width, float height) {
        final float buttonHeight = btnStandings.getAutoSizeBounds().height * 1.4f;
        final float buttonWidth = (width - 4 * PADDING) / 3;
        final float y = height - buttonHeight;
        lblStatus.setBounds(PADDING, startY + PADDING, width - 2 * PADDING, y - startY - 2 * PADDING);
        float x = PADDING;
        for (final FButton button : Arrays.asList(btnStandings, btnTrophies, btnDrop)) {
            button.setBounds(x, y, buttonWidth, buttonHeight);
            x += buttonWidth + PADDING;
        }
    }

    @Override
    protected void startMatch() {
        final MetaTournament tournament = MetaTournament.get();
        if (tournament == null) {
            chooseEvent();
            return;
        }
        LoadingOverlay.show(Forge.getLocalizer().getMessage("lblLoadingNewGame"), true, tournament::startMatch);
    }

    private void chooseEvent() {
        final MetaDeckPack pack = MetaDeckPack.get();
        if (pack == null) {
            FOptionPane.showMessageDialog(Forge.getLocalizer().getMessage("lblTourneyNoDecks"));
            return;
        }
        final String custom = Forge.getLocalizer().getMessage("lblTourneyCustom");
        final List<Object> events = new ArrayList<>(Arrays.asList(Preset.values()));
        events.add(custom);
        GuiChoose.oneOrNone(Forge.getLocalizer().getMessage("lblTourneyChooseEvent"), events, choice -> {
            if (choice instanceof Preset preset) {
                chooseFormat(pack, preset.getEventName(), preset.rounds, preset.cut);
            } else if (choice != null) {
                GuiChoose.getInteger(Forge.getLocalizer().getMessage("lblTourneyHowManyRounds"), MetaTournament.MIN_ROUNDS, MetaTournament.MAX_ROUNDS, rounds -> {
                    if (rounds != null) {
                        chooseCut(pack, custom, rounds);
                    }
                });
            }
        });
    }

    private void chooseCut(final MetaDeckPack pack, final String event, final int rounds) {
        final List<String> cuts = new ArrayList<>();
        cuts.add(Forge.getLocalizer().getMessage("lblTourneyNoCut"));
        cuts.add(Forge.getLocalizer().getMessage("lblTourneyTop", 4));
        if (MetaTournament.playersFor(rounds) > 8) {
            cuts.add(Forge.getLocalizer().getMessage("lblTourneyTop", 8));
        }
        GuiChoose.oneOrNone(Forge.getLocalizer().getMessage("lblTourneyChooseCut"), cuts, cut -> {
            if (cut != null) {
                chooseFormat(pack, event, rounds, cuts.indexOf(cut) * 4);
            }
        });
    }

    private void chooseFormat(final MetaDeckPack pack, final String event, final int rounds, final int cut) {
        GuiChoose.oneOrNone(Forge.getLocalizer().getMessage("lblTourneyChooseFormat"), pack.getFormats(false), format -> {
            if (format == null) {
                return;
            }
            final List<String> lengths = Arrays.asList(Forge.getLocalizer().getMessage("lblTourneyBestOf", 1), Forge.getLocalizer().getMessage("lblTourneyBestOf", 3));
            GuiChoose.oneOrNone(Forge.getLocalizer().getMessage("lblTourneyChooseLength"), lengths, length -> {
                if (length != null) {
                    chooseDeck(event, format, rounds, cut, lengths.indexOf(length) == 0 ? 1 : 3);
                }
            });
        });
    }

    private void chooseDeck(final String event, final String format, final int rounds, final int cut, final int games) {
        FDeckChooser.promptForDeck(Forge.getLocalizer().getMessage("lblSelectYourDeck"), GameType.Gauntlet, false, deck -> { //the chooser for Constructed is only filled by the lobby
            if (deck == null) {
                return;
            }
            final GameFormat rules = FModel.getFormats().get(format);
            String problem = GameType.Constructed.getDeckFormat().getDeckConformanceProblem(deck);
            if (problem == null && rules != null) {
                problem = rules.getDeckConformanceProblem(deck);
            }
            if (problem == null) {
                enter(event, format, rounds, cut, games, deck);
                return;
            }
            FOptionPane.showConfirmDialog(Forge.getLocalizer().getMessage("lblTourneyIllegalDeck", format, problem), result -> {
                if (result) {
                    enter(event, format, rounds, cut, games, deck);
                }
            });
        });
    }

    private void enter(final String event, final String format, final int rounds, final int cut, final int games, final Deck deck) {
        MetaTournament.start(event, format, rounds, cut, games, deck);
        refresh();
    }
}
