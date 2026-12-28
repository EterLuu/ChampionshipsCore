package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.games.dodgebolt.runtime.DodgeboltSession;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.*;

class ParticipantRecoveryTest {
    @Test
    void forcedFinaleCannotClearOrChangeAnExcludedTeammate() throws Exception {
        var core = allocate(ChampionshipsCore.class);
        var games = allocate(GameManager.class);
        var session = InstanceFixture.isolated(DodgeboltSession.class);
        var area = session.slot();
        set(core, "gameManager", games);
        set(area, "plugin", core);
        UUID admitted = UUID.randomUUID(), excluded = UUID.randomUUID();
        var team =
                new ChampionshipTeam(
                        1, "red", "red", "#ff0000", Set.of(admitted, excluded), null) {};
        set(session, "teams", List.of(team));
        var opponent = UUID.randomUUID();
        set(
                session,
                "seats",
                ink.ziip.championshipscore.games.dodgebolt.runtime.DodgeboltRoster.select(
                                team.getMembers(), Set.of(opponent), Set.of(admitted, opponent))
                        .orElseThrow());
        InstanceFixture.roster(session, Set.of(admitted, opponent));
        var roster = new ParticipantFixture(games);
        roster.claim(area, admitted);
        var spectators = new SpectatorManager(core, games);
        set(spectators, "loaded", true);
        set(games, "spectatorManager", spectators);
        var calls = new ArrayList<String>();
        var inventory =
                proxy(
                        PlayerInventory.class,
                        (p, m, a) -> {
                            calls.add(m.getName());
                            return null;
                        });
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> admitted;
                                    case "getInventory" -> inventory;
                                    case "isDead" -> false;
                                    case "getGameMode" -> GameMode.SURVIVAL;
                                    case "setGameMode", "playSound" -> {
                                        calls.add(m.getName());
                                        yield null;
                                    }
                                    default -> null;
                                });
        var server = field(Bukkit.class, "server");
        Object previous = server.get(null);
        try {
            server.set(
                    null,
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> {
                                            if (opponent.equals(a[0])) yield null;
                                            assertEquals(admitted, a[0]);
                                            yield player;
                                        }
                                        case "isPrimaryThread" -> true;
                                        default -> null;
                                    }));
            InstanceFixture.restoreMode(area, GameMode.SURVIVAL);
            area.recovery().clearInventories();
            area.audience().participantSound(null, 1F, 1F);
            assertEquals(Set.of(admitted, opponent), InstanceFixture.viewers(area));
            assertEquals(List.of("setGameMode", "clear", "playSound"), calls);
            roster.spectating(admitted, area, true);
            area.audience().participantSound(null, 1F, 1F);
            assertEquals(List.of("setGameMode", "clear", "playSound"), calls);
        } finally {
            server.set(null, previous);
        }
    }
}
