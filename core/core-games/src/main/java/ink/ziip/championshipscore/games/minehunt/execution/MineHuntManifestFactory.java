package ink.ziip.championshipscore.games.minehunt.execution;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.*;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.spi.game.*;

import java.util.*;

public final class MineHuntManifestFactory {
    private MineHuntManifestFactory() {}

    public static MineHuntManifestPayload payload(
            RuntimePlugin plugin, List<ChampionshipTeam> teams, boolean remote) {
        var cfg = GamesConfig.settings(plugin);
        var text = new LinkedHashMap<String, String>();
        if (remote)
            text.putAll(
                    ink.ziip.championshipscore.games.world.presentation.WorldPresentationFactory
                            .fields(plugin, GameTypeEnum.MineHunt, GameRunMode.DAILY));
        text.put("game.name", GameTypeEnum.MineHunt.toString());
        text.put("game.name-en", GameTypeEnum.MineHunt.englishName());
        text.put("minehunt.runner-start", MessageConfig.codeText("games.MineHunt.runner-start"));
        text.put("minehunt.hunter-start", MessageConfig.codeText("games.MineHunt.hunter-start"));
        text.put("minehunt.compass-name", MessageConfig.codeText("games.MineHunt.compass-name"));
        text.put(
                "minehunt.tier.very_close",
                MessageConfig.codeText("games.MineHunt.tier.very-close"));
        text.put("minehunt.tier.close", MessageConfig.codeText("games.MineHunt.tier.close"));
        text.put("minehunt.tier.far", MessageConfig.codeText("games.MineHunt.tier.far"));
        text.put("minehunt.tier.very_far", MessageConfig.codeText("games.MineHunt.tier.very-far"));
        text.put("minehunt.tier.extreme", MessageConfig.codeText("games.MineHunt.tier.extreme"));
        text.put(
                "minehunt.vertical.above", MessageConfig.codeText("games.MineHunt.vertical.above"));
        text.put(
                "minehunt.vertical.below", MessageConfig.codeText("games.MineHunt.vertical.below"));
        text.put(
                "minehunt.vertical.level", MessageConfig.codeText("games.MineHunt.vertical.level"));
        text.put("minehunt.stronghold", MessageConfig.codeText("games.MineHunt.stronghold"));
        text.put("minehunt.compass", MessageConfig.codeText("games.MineHunt.compass"));
        text.put("minehunt.unavailable", MessageConfig.codeText("games.MineHunt.unavailable"));
        text.put("minehunt.freeze", MessageConfig.codeText("games.MineHunt.freeze"));
        text.put("minehunt.released", MessageConfig.codeText("games.MineHunt.released"));
        text.put("minehunt.portal", MessageConfig.codeText("games.MineHunt.portal"));
        text.put("minehunt.live", MessageConfig.codeText("games.MineHunt.live"));
        text.put(
                "minehunt.sidebar.runners",
                MessageConfig.codeText("games.MineHunt.sidebar.runners"));
        text.put(
                "minehunt.sidebar.hunters",
                MessageConfig.codeText("games.MineHunt.sidebar.hunters"));
        text.put(
                "minehunt.sidebar.freeze", MessageConfig.codeText("games.MineHunt.sidebar.freeze"));
        text.put(
                "minehunt.sidebar.running",
                MessageConfig.codeText("games.MineHunt.sidebar.running"));
        text.put("minehunt.winner", MessageConfig.codeText("games.MineHunt.winner"));
        return new MineHuntManifestPayload(
                cfg.mineHunt().settings(),
                Set.copyOf(teams.getFirst().getMembers()),
                Set.copyOf(teams.getLast().getMembers()),
                text);
    }

    public static MatchManifest freeze(
            RuntimePlugin plugin, List<ChampionshipTeam> teams, String workerId, UUID matchId) {
        var payload = payload(plugin, teams, true);
        var factions = new ArrayList<TeamSnapshot>();
        var players = new ArrayList<PlayerSnapshot>();
        for (int i = 0; i < 2; i++) {
            var t = teams.get(i);
            var ids = t.getMembers().stream().sorted().toList();
            factions.add(
                    new TeamSnapshot(
                            i + 1,
                            MessageConfig.codeText(
                                    i == 0 ? "games.MineHunt.runner" : "games.MineHunt.hunter"),
                            t.getColorName(),
                            t.getColorCode(),
                            ids));
            for (var id : ids) {
                var player = plugin.getServer().getPlayer(id);
                if (player == null || !player.isOnline())
                    throw new IllegalStateException("Roster disconnected before launch");
                players.add(
                        new PlayerSnapshot(
                                id, player.getName(), ParticipantRole.PLAYER, i + 1, true, 0));
            }
        }
        var spec = GamesConfig.settings(plugin).mineHunt().borders();
        var hash =
                UUID.nameUUIDFromBytes(
                                (payload.settings().toString() + spec)
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .toString();
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                matchId,
                1,
                System.currentTimeMillis(),
                workerId,
                MatchRunMode.DAILY,
                0,
                hash,
                payload,
                spec,
                factions,
                players,
                null);
    }
}
