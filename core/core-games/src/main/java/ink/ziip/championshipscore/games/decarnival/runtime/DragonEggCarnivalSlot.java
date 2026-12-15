package ink.ziip.championshipscore.games.decarnival.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.finale.FinaleArena;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.CommandSender;

import java.util.*;
import java.util.List;
import java.util.Map;

public final class DragonEggCarnivalSlot extends ArenaSlot<DragonEggCarnivalConfig>
        implements FinaleArena {
    public DragonEggCarnivalSlot(RuntimePlugin plugin, DragonEggCarnivalConfig config) {
        super(plugin, GameTypeEnum.DragonEggCarnival, config, DragonEggCarnivalSession::new);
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
        CoreMessages.sendAdminSuccess(
                requester,
                MessageTemplate.render(
                        EventMessages.SCHEDULE_FINALE_DRAGON_EGG_SCHEDULED,
                        Map.of(
                                "%right%",
                                right.getColoredName(),
                                "%left%",
                                left.getColoredName(),
                                "%map%",
                                area)));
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
        return EventMessages.SCHEDULE_FINALE_DRAGON_EGG_START_FAILED;
    }

    private DragonEggCarnivalSession session() {
        return (DragonEggCarnivalSession) activeSession();
    }

    @Override
    public boolean forceChampion(ChampionshipTeam team) {
        var live = session();
        return live != null && live.forceChampion(team);
    }
}
