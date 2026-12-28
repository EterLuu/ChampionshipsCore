package ink.ziip.championshipscore.core.game.instance;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class GameAudienceTest {
    @Test
    void outOfPlayRosterMembersHearOnlyArenaCuesAtSpectatorVolume() {
        Player active = player(),
                waiting = player(),
                outside = player(),
                nativeViewer = player(),
                dead = player();
        UUID activeId = active.getUniqueId(), waitingId = waiting.getUniqueId();
        var area = mock(SlotLifecycle.class);
        when(area.isGameplayParticipant(active)).thenReturn(true);
        when(area.isGameplayParticipant(dead)).thenReturn(true);
        when(dead.isDead()).thenReturn(true);
        doReturn(
                        new LinkedHashSet<>(
                                List.of(
                                        activeId,
                                        waitingId,
                                        nativeViewer.getUniqueId(),
                                        dead.getUniqueId())))
                .when(area)
                .getParticipantUniqueIds();
        doReturn(List.of(outside)).when(area).getOnlineSpectators();
        var audience = new GameAudience(area);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(activeId)).thenReturn(active);
            bukkit.when(() -> Bukkit.getPlayer(waitingId)).thenReturn(waiting);
            bukkit.when(() -> Bukkit.getPlayer(nativeViewer.getUniqueId()))
                    .thenReturn(nativeViewer);
            bukkit.when(() -> Bukkit.getPlayer(dead.getUniqueId())).thenReturn(dead);
            audience.participantSound(null, 1F, 1F);
            heard(active, 1F);
            silent(waiting);
            silent(outside);
            silent(nativeViewer);
            silent(dead);

            audience.arenaSound(null, .5F, 1F);
            heard(active, .5F);
            heard(nativeViewer, .5F * SoundCueProfile.SPECTATOR_SCALE);
            heard(dead, .5F * SoundCueProfile.SPECTATOR_SCALE);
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
