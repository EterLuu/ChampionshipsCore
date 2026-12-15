package ink.ziip.championshipscore.games.dodgebolt.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.finale.FinaleArena;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

/** One complete, non-scoring best-of-five Dodgebolt final. */
public final class DodgeboltSlot extends ArenaSlot<DodgeboltConfig> implements FinaleArena {
    public DodgeboltSlot(RuntimePlugin plugin, DodgeboltConfig config) {
        super(plugin, GameTypeEnum.Dodgebolt, config, DodgeboltSession::new);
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
        if (tied)
            CoreMessages.sendAdminInfo(requester, EventMessages.SCHEDULE_FINALE_DODGEBOLT_TIE_SEED);
        CoreMessages.sendAdminSuccess(
                requester,
                (forcePartialRoster
                                ? EventMessages.SCHEDULE_FINALE_DODGEBOLT_SCHEDULED_FORCED
                                : EventMessages.SCHEDULE_FINALE_DODGEBOLT_SCHEDULED)
                        .replace("%right%", right.getColoredName())
                        .replace("%left%", left.getColoredName())
                        .replace("%map%", area));
        CoreMessages.sendMessageToAllPlayers(
                MessageTemplate.render(
                        EventMessages.SCHEDULE_FINALE_DODGEBOLT_ANNOUNCEMENT,
                        Map.of(
                                "%right%",
                                right.getColoredName(),
                                "%left%",
                                left.getColoredName(),
                                "%first%",
                                higherSeed.getColoredName())));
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
        return forced
                ? EventMessages.SCHEDULE_FINALE_DODGEBOLT_FORCED_START_FAILED
                : EventMessages.SCHEDULE_FINALE_DODGEBOLT_START_FAILED;
    }

    @Override
    public boolean requiresSeed() {
        return true;
    }

    @Override
    public void prepareSeed(ChampionshipTeam seed) {
        firstRoundArrowTeam = seed;
    }

    @Override
    public boolean startFinalists(
            ChampionshipTeam right, ChampionshipTeam left, Set<UUID> partialRoster) {
        if (right == null || left == null || partialRoster == null) return false;
        var admitted = DodgeboltRoster.select(right.getMembers(), left.getMembers(), partialRoster);
        return admitted.isPresent()
                && tryStartGame(List.of(right, left), List.copyOf(admitted.get().ids()));
    }

    private DodgeboltSession session() {
        return (DodgeboltSession) activeSession();
    }

    @Override
    public boolean forceChampion(ChampionshipTeam team) {
        var live = session();
        return live != null && live.forceChampion(team);
    }

    @Override
    public boolean pauseMatch() {
        var live = session();
        return live != null && live.pauseMatch(null);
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

    private ChampionshipTeam firstRoundArrowTeam;

    ChampionshipTeam takeSeed() {
        var seed = firstRoundArrowTeam;
        firstRoundArrowTeam = null;
        return seed;
    }

    @Override
    protected int telemetryRound() {
        var live = session();
        return live == null
                ? super.telemetryRound()
                : Math.max(super.telemetryRound(), live.getRoundNumber());
    }

    @Override
    public boolean eliminate(Player player, boolean arrowHit) {
        var live = session();
        return live != null && live.eliminate(player, arrowHit);
    }

    @Override
    public boolean stopMatch() {
        var live = session();
        return live != null && live.stopMatch();
    }
}
