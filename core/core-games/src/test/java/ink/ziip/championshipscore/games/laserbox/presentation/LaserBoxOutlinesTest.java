package ink.ziip.championshipscore.games.laserbox.presentation;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.util.glow.GlowingEntities;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class LaserBoxOutlinesTest {
    private final GlowingEntities glow = mock(GlowingEntities.class);
    private final Player red = player();
    private final Player redMate = player();
    private final Player blue = player();
    private final List<Player> everyone = List.of(red, redMate, blue);
    private final Set<Player> reds = Set.of(red, redMate);
    private LaserBoxOutlines outlines;

    @BeforeEach
    void open() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "glowingEntities", glow);
        outlines = new LaserBoxOutlines(plugin);
    }

    @Test
    void onlyTeammatesAreOutlinedAndLaterSyncsRepeatTheFlags() {
        sync();
        verify(glow).setGlowing(redMate, red);
        verify(glow).setGlowing(red, redMate);
        verifyNoMoreInteractions(glow);
        sync();
        verify(glow).refreshGlowing(redMate, red);
        verify(glow).refreshGlowing(red, redMate);
        verifyNoMoreInteractions(glow);
    }

    @Test
    void fallenTeammatesLoseTheirOutlineAndRegainItAfterRespawning() {
        sync();
        outlines.sync(everyone, (viewer, target) -> reds.contains(viewer) && target == red);
        verify(glow).unsetGlowing(redMate, red);
        verify(glow, never()).unsetGlowing(red, redMate);
        sync();
        verify(glow, times(2)).setGlowing(redMate, red);
    }

    @Test
    void clearingReleasesOnlyPlayersWhoAreStillConnected() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(red.getUniqueId())).thenReturn(red);
            bukkit.when(() -> Bukkit.getPlayer(redMate.getUniqueId())).thenReturn(redMate);
            sync();
            outlines.clear();
            verify(glow).unsetGlowing(redMate, red);
            verify(glow).unsetGlowing(red, redMate);
            sync();
            outlines.forget(redMate.getUniqueId());
            clearInvocations(glow);
            outlines.clear();
            verifyNoInteractions(glow);
        }
    }

    private void sync() {
        outlines.sync(everyone, (viewer, target) -> reds.contains(viewer) == reds.contains(target));
    }

    private static Player player() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }
}
