package ink.ziip.championshipscore.api.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.dodgebolt.runtime.DodgeboltArea;
import ink.ziip.championshipscore.api.game.manager.*;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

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
        var area = allocate(DodgeboltArea.class);
        set(core, "gameManager", games);
        set(area, "plugin", core);
        UUID admitted = UUID.randomUUID(), excluded = UUID.randomUUID();
        var team =
                new ChampionshipTeam(
                        1, "red", "red", "#ff0000", Set.of(admitted, excluded), null) {};
        set(area, "rightChampionshipTeam", team);
        var opponent = UUID.randomUUID();
        set(
                area,
                "roster",
                ink.ziip.championshipscore.api.game.dodgebolt.runtime.DodgeboltRoster.select(
                                team.getMembers(), Set.of(opponent), Set.of(admitted, opponent))
                        .orElseThrow());
        new ParticipantFixture(games).claim(area, admitted);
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
            area.recovery().setMode(GameMode.SURVIVAL);
            area.recovery().clearInventories();
            area.audience().participantSound(null, 1F, 1F);
            assertEquals(Set.of(admitted, opponent), area.audience().viewers());
            assertEquals(List.of("setGameMode", "clear", "playSound"), calls);
        } finally {
            server.set(null, previous);
        }
    }
}
