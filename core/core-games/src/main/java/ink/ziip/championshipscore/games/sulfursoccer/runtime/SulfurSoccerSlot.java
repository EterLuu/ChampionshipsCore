package ink.ziip.championshipscore.games.sulfursoccer.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.core.finale.FinaleArena;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.command.CommandSender;

import java.util.*;
import java.util.logging.Level;

/** A timed first-to-N finale, using native cube physics and alternating penalties on a tie. */
public final class SulfurSoccerSlot extends ArenaSlot<SulfurSoccerConfig> implements FinaleArena {
    public SulfurSoccerSlot(RuntimePlugin plugin, SulfurSoccerConfig config) {
        super(plugin, GameTypeEnum.SulfurSoccer, config, SulfurSoccerSession::new);
    }

    @Override
    public void announceFinalists(
            CommandSender requester,
            String area,
            ChampionshipTeam right,
            ChampionshipTeam left,
            ChampionshipTeam higherSeed,
            boolean tied,
            boolean forcePartialRoster) {
        SulfurScoreDisplay.announceFinalists(
                requester, area, right, left, higherSeed, tied, forcePartialRoster);
    }

    @Override
    public List<String> finaleIntroduction() {
        return plugin.getConfigurationManager()
                .getGameIntroductions()
                .scheduleIntroduction(getGameTypeEnum());
    }

    @Override
    public List<String> finaleRules() {
        return plugin.getConfigurationManager()
                .getGameIntroductions()
                .schedulePoints(getGameTypeEnum());
    }

    @Override
    public String finaleStartFailure(boolean forced) {
        return SulfurSoccerMessages.SULFUR_SOCCER_START_FAILED;
    }

    private SulfurSoccerSession session() {
        return (SulfurSoccerSession) activeSession();
    }

    @Override
    public boolean forceChampion(ChampionshipTeam team) {
        var live = session();
        return live != null && live.forceChampion(team);
    }

    @Override
    public boolean pauseMatch() {
        var live = session();
        return live != null && live.pauseMatch();
    }

    @Override
    public boolean resumeMatch() {
        var live = session();
        return live != null && live.resumeMatch();
    }

    @Override
    public boolean restartCurrentRound() {
        var live = session();
        return live != null && live.restartCurrentRound();
    }

    @Override
    public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
        if (getGameStageEnum() != GameStageEnum.WAITING
                || !hasSupportedRoster(right)
                || !hasSupportedRoster(left)) return false;
        try {
            getGameConfig().validate();
            SulfurSoccerSession.concreteMaterial(right.getColorName());
            SulfurSoccerSession.concreteMaterial(left.getColorName());
        } catch (IllegalArgumentException failure) {
            logGame(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.SulfurSoccer.area.try-start-game-1"),
                    failure.getMessage());
            return false;
        }
        return super.tryStartGame(right, left);
    }

    private static boolean hasSupportedRoster(ChampionshipTeam team) {
        // GameManager validates live attendance before admitting a finale.
        return team != null && !team.getMembers().isEmpty() && team.getMembers().size() <= 4;
    }

    void transition(SulfurSoccerSession owner, GameStageEnum stage) {
        if (owner == activeSession() && owner.current()) transitionTo(stage);
    }
}
