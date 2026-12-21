package ink.ziip.championshipscore.games.minehunt.execution;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntReplayEngine;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.junit.jupiter.api.Test;

import java.util.*;

class RemoteMineHuntSlotTest {
    @Test
    void resultMustMatchFrozenSidesAndCurrentAdmission() throws Exception {
        var r = UUID.randomUUID();
        var h = UUID.randomUUID();
        var id = UUID.randomUUID();
        var payload =
                new MineHuntManifestPayload(
                        MineHuntSettings.defaults(), Set.of(r), Set.of(h), Map.of());
        var manifest =
                new MatchManifest(
                        13,
                        id,
                        1,
                        100,
                        "world-1",
                        MatchRunMode.DAILY,
                        0,
                        "config",
                        payload,
                        WorldBorderSpec.defaults(GameType.MINEHUNT),
                        List.of(
                                new TeamSnapshot(1, "R", "RED", "#ff0000", List.of(r)),
                                new TeamSnapshot(2, "H", "GREEN", "#00ff00", List.of(h))),
                        List.of(
                                new PlayerSnapshot(r, "run", ParticipantRole.PLAYER, 1),
                                new PlayerSnapshot(h, "hunt", ParticipantRole.PLAYER, 2)),
                        null);
        var result =
                new MineHuntReplayEngine(payload.runners(), payload.hunters())
                        .death(r, h, 1543)
                        .orElseThrow();
        var foreign =
                MatchMessages.event(
                        id,
                        1,
                        1,
                        MatchEventType.FINISHED,
                        result.attributes(),
                        java.time.Clock.systemUTC());
        var slot = allocate(RemoteMineHuntSlot.class);
        set(slot, "matchId", id);
        set(slot, "epoch", 1L);
        assertThrows(IllegalArgumentException.class, () -> slot.acceptResult(foreign, manifest));
        assertNull(slot.settlement());
        slot.acceptResult(foreign.withSlot("minehunt"), manifest);
        assertEquals(result, slot.settlement());
        assertEquals(1L, slot.getPlayerMetrics(h).get("hunterEliminations"));
        assertEquals(1L, slot.getPlayerMetrics(h).get("hunterWins"));
        var team = mock(ChampionshipTeam.class);
        when(team.getMembers()).thenReturn(Set.of(h));
        assertEquals(1, slot.getTeamScore(team));
        when(team.getMembers()).thenReturn(Set.of(r));
        assertEquals(0, slot.getTeamScore(team));
    }
}
