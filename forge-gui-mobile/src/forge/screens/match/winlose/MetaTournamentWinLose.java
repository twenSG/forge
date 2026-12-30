package forge.screens.match.winlose;

import forge.Forge;
import forge.game.GameView;
import forge.gamemodes.tournament.MetaTournament;
import forge.gui.FThreads;
import forge.gui.util.SOptionPane;
import forge.localinstance.skin.FSkinProp;
import forge.player.GamePlayerUtil;

/** The Win/Lose handler for a match of a {@link MetaTournament}. */
public class MetaTournamentWinLose extends ControlWinLose {
    public MetaTournamentWinLose(final ViewWinLose view0, final GameView lastGame) {
        super(view0, lastGame);
    }

    @Override
    public void showRewards() {
        final ViewWinLose view = getView();
        view.getBtnRestart().setEnabled(false); //disabled buttons are left out of the layout
        if (!lastGame.isMatchOver()) {
            MetaTournament.get().gameEnded(); //so that the player can leave now and go on later
            return;
        }
        view.getBtnContinue().setEnabled(false);
        view.getBtnQuit().setText(Forge.getLocalizer().getMessage("lblTourneyBack"));

        final int won = lastGame.getGamesWonBy(GamePlayerUtil.getGuiPlayer());
        final MetaTournament tournament = MetaTournament.get();
        final String event = tournament.getEvent();
        final MetaTournament.Outcome outcome = tournament.finishMatch(lastGame.isMatchWonBy(GamePlayerUtil.getGuiPlayer()), won,
                Math.max(0, lastGame.getNumPlayedGamesInMatch() + 1 - won));
        final FSkinProp icon = outcome.trophies().isEmpty() ? null : FSkinProp.ICO_QUEST_COIN;
        //dialogs cannot be shown from the UI thread
        FThreads.invokeInBackgroundThread(() -> SOptionPane.showMessageDialog(outcome.text(), event, icon));
    }
}
