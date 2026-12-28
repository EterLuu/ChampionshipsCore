package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.block.*;
import org.bukkit.event.hanging.*;
import org.bukkit.event.player.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class RuntimeWorldProtectionListenerTest {
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
    final Player player = mock(Player.class);
    final World world = mock(World.class);
    final UUID id = UUID.randomUUID();
    final RuntimeWorldProtectionListener listener = new RuntimeWorldProtectionListener(plugin);

    @BeforeEach
    void setup() {
        when(player.getUniqueId()).thenReturn(id);
        when(player.getWorld()).thenReturn(world);
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        when(plugin.getGameManager().presence()).thenReturn(new ActorPresenceRegistry());
    }

    @ParameterizedTest
    @ValueSource(strings = {"inst_race_a_r1", "run_tgttos_123"})
    void blocksAdminChangesAndThrottlesWarnings(String name) {
        when(world.getName()).thenReturn(name);
        var breaking = mock(BlockBreakEvent.class);
        when(breaking.getPlayer()).thenReturn(player);
        listener.onBreak(breaking);
        verify(breaking).setCancelled(true);
        var place = mock(BlockPlaceEvent.class);
        when(place.getPlayer()).thenReturn(player);
        listener.onPlace(place);
        verify(place).setCancelled(true);
        var fill = mock(PlayerBucketFillEvent.class);
        when(fill.getPlayer()).thenReturn(player);
        listener.onFill(fill);
        verify(fill).setCancelled(true);
        var empty = mock(PlayerBucketEmptyEvent.class);
        when(empty.getPlayer()).thenReturn(player);
        listener.onEmpty(empty);
        verify(empty).setCancelled(true);
        var remove = mock(HangingBreakByEntityEvent.class);
        when(remove.getRemover()).thenReturn(player);
        listener.onHangingBreak(remove);
        verify(remove).setCancelled(true);
        var hang = mock(HangingPlaceEvent.class);
        when(hang.getPlayer()).thenReturn(player);
        listener.onHangingPlace(hang);
        verify(hang).setCancelled(true);
        for (String command :
                List.of(
                        "//set stone",
                        "/WE test",
                        "/worldedit test",
                        "/fawe test",
                        "/worldedit:/set stone")) command(command, true);
        command("/weather clear", false);
        var hint = MessageConfig.codeText("studio.readonly-world-hint");
        assertFalse(hint.isBlank());
        verify(player, times(1)).sendMessage(hint);
    }

    private void command(String command, boolean deny) {
        var event = mock(PlayerCommandPreprocessEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getMessage()).thenReturn(command);
        listener.onCommand(event);
        verify(event, times(deny ? 1 : 0)).setCancelled(true);
    }

    @Test
    void requiresLiveCompetitorInSameWorld() {
        when(world.getName()).thenReturn("inst_track");
        var area = mock(ArenaSlot.class);
        var actors = mock(ActorPresenceRegistry.class);
        when(plugin.getGameManager().presence()).thenReturn(actors);
        when(actors.presenceOf(id))
                .thenReturn(
                        new ActorPresence(
                                ActorPresence.Role.COMPETITOR_ALIVE,
                                area,
                                null,
                                null,
                                null,
                                false,
                                null));
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        when(area.eventWorlds()).thenReturn(Set.of("inst_track"));
        when(area.isGameplayParticipant(player)).thenReturn(true);
        command("//set stone", false);
        when(world.getName()).thenReturn("run_other");
        command("//set stone", true);
        when(world.getName()).thenReturn("inst_track");
        when(area.isGameplayParticipant(player)).thenReturn(false);
        command("//set stone", true);
        when(area.isGameplayParticipant(player)).thenReturn(true);
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.END);
        command("//set stone", true);
        when(area.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        when(actors.presenceOf(id))
                .thenReturn(
                        new ActorPresence(
                                ActorPresence.Role.COMPETITOR_SPECTATING,
                                area,
                                null,
                                null,
                                null,
                                false,
                                SidelineReason.ELIMINATED));
        command("//set stone", true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"world", "edit_game_track", "draft_game_test"})
    void leavesEditingAndLobbyAlone(String name) {
        when(world.getName()).thenReturn(name);
        command("//set stone", false);
        var event = mock(BlockBreakEvent.class);
        when(event.getPlayer()).thenReturn(player);
        listener.onBreak(event);
        verify(event, never()).setCancelled(true);
    }
}
