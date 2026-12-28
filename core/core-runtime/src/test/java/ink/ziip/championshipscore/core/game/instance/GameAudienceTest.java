package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class GameAudienceTest {
    @Test
    void outOfPlayRosterMembersHearOnlyArenaCuesAtSpectatorVolume() throws Exception {
        Player active = player(), waiting = player(), outside = player();
        UUID activeId = active.getUniqueId(), waitingId = waiting.getUniqueId();
        var presence = mock(ActorPresenceRegistry.class);
        when(presence.isSpectating(waitingId)).thenReturn(true);
        var games = mock(GameManager.class);
        when(games.presence()).thenReturn(presence);
        var plugin = mock(RuntimePlugin.class);
        when(plugin.getGameManager()).thenReturn(games);
        var area = mock(SlotLifecycle.class);
        set(area, "plugin", plugin);
        doReturn(new LinkedHashSet<>(List.of(activeId, waitingId)))
                .when(area)
                .getParticipantUniqueIds();
        doReturn(List.of(outside)).when(area).getOnlineSpectators();
        var audience = new GameAudience(area);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(activeId)).thenReturn(active);
            bukkit.when(() -> Bukkit.getPlayer(waitingId)).thenReturn(waiting);
            audience.participantSound(null, 1F, 1F);
            heard(active, 1F);
            silent(waiting);
            silent(outside);

            audience.arenaSound(null, .5F, 1F);
            heard(active, .5F);
            heard(waiting, .5F * SoundCueProfile.SPECTATOR_SCALE);
            heard(outside, .5F * SoundCueProfile.SPECTATOR_SCALE);
        }
    }

    private static Player player() {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }

    private static void heard(Player player, float volume) {
        verify(player)
                .playSound(
                        nullable(org.bukkit.Location.class), (Sound) isNull(), eq(volume), eq(1F));
    }

    private static void silent(Player player) {
        verify(player, never())
                .playSound(
                        nullable(org.bukkit.Location.class),
                        (Sound) isNull(),
                        anyFloat(),
                        anyFloat());
    }
}
