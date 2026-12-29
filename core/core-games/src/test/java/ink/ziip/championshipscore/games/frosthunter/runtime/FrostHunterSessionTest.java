package ink.ziip.championshipscore.games.frosthunter.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.frosthunter.model.HuntRound;
import ink.ziip.championshipscore.games.frosthunter.presentation.HuntItems;
import ink.ziip.championshipscore.spi.game.*;
import ink.ziip.championshipscore.support.MessageConfigurations;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.mockito.*;

import java.util.*;

@ExtendWith(ConfigurationStateExtension.class)
class FrostHunterSessionTest {
    @BeforeEach
    void messages() throws Exception {
        MessageConfigurations.defaults();
    }

    static final class Match implements AutoCloseable {
        final ArenaSlot<FrostHunterConfig> slot = mock(ArenaSlot.class, RETURNS_DEEP_STUBS);
        final FrostHunterConfig map = mock(FrostHunterConfig.class);
        final Map<UUID, Player> online = new LinkedHashMap<>();
        final List<ChampionshipTeam> teams = new ArrayList<>();
        final FrostHunterSession session;
        final FrostHunterEvents events;
        final HuntGates gates = mock(HuntGates.class);
        final HuntField field = mock(HuntField.class);
        final World world = mock(World.class);
        final MockedStatic<Bukkit> server;
        final Location spawn = new Location(world, 10, 64, 20);

        Match(int count, int seats) throws Exception {
            when(map.games()).thenReturn(GamesConfig.defaults());
            when(map.getTimer()).thenReturn(180);
            when(map.getAreaPos1()).thenReturn(new Vector(0, 50, 0));
            when(map.getBorderCenter()).thenReturn(spawn);
            when(map.getInitialSize()).thenReturn(168d);
            when(world.getMinHeight()).thenReturn(-64);
            when(world.getMaxHeight()).thenReturn(320);
            doReturn(map).when(slot).getGameConfig();
            when(slot.getExecutionContext())
                    .thenReturn(GameExecutionContext.forRunMode(GameRunMode.GAME));
            when(slot.currentRun().isCurrent()).thenReturn(true);
            when(slot.sessionResources().phases().current()).thenReturn(GameStageEnum.PROGRESS);
            when(slot.isGameplayParticipant(any(UUID.class)))
                    .thenAnswer(c -> online.containsKey(c.getArgument(0)));
            when(slot.isGameplayParticipant(any(Player.class)))
                    .thenAnswer(c -> online.containsValue(c.getArgument(0)));
            var respawns = slot.recoveryMechanic();
            doAnswer(
                            c -> {
                                Player player = c.getArgument(0);
                                java.util.function.BooleanSupplier move = c.getArgument(1);
                                if (move.getAsBoolean()) {
                                    player.setGameMode(c.getArgument(2));
                                    c.<Runnable>getArgument(3).run();
                                }
                                return null;
                            })
                    .when(respawns)
                    .restore(any(), any(), any(), any());
            for (int t = 0; t < count; t++) {
                var ids = new LinkedHashSet<UUID>();
                for (int i = 0; i < seats; i++) {
                    var id = new UUID(t, i);
                    ids.add(id);
                    var player = mock(Player.class, RETURNS_DEEP_STUBS);
                    when(player.getUniqueId()).thenReturn(id);
                    when(player.getWorld()).thenReturn(world);
                    when(player.teleport(any(Location.class))).thenReturn(true);
                    when(player.getLocation()).thenAnswer(c -> spawn.clone());
                    when(player.getY()).thenReturn(64d);
                    online.put(id, player);
                }
                teams.add(new ChampionshipTeam(t, "Team " + t, "red", "#ff0000", ids, null) {});
            }
            session =
                    new FrostHunterSession(
                            InstanceFixture.request(slot, teams, List.copyOf(online.keySet())));
            when(slot.activeSession()).thenReturn(session);
            when(map.getSpectatorSpawnPoint()).thenReturn(spawn);
            doReturn(
                            new ink.ziip.championshipscore.core.game.venue.SingleArenaVenue(
                                    List.of(spawn), spawn, at -> true))
                    .when(slot)
                    .venue();
            set(session, "gates", gates);
            set(session, "field", field);
            set(field, "borders", mock(HuntBorders.class));
            set(field, "signals", mock(HuntSignals.class));
            set(field, "ice", mock(FrozenPlayers.class));
            set(field, "outlines", mock(HuntOutlines.class));
            var seatsById = new HashMap<UUID, Location>();
            online.keySet().forEach(id -> seatsById.put(id, spawn));
            set(session, "seats", seatsById);
            events =
                    (FrostHunterEvents)
                            ink.ziip.championshipscore.support.TestObjects.field(
                                            FrostHunterSession.class, "bindings")
                                    .get(session);
            server = mockStatic(Bukkit.class);
            server.when(() -> Bukkit.getPlayer(any(UUID.class)))
                    .thenAnswer(c -> online.get(c.getArgument(0)));
        }

        Player player(int team) {
            return online.get(new UUID(team, 0));
        }

        void quit(Player player) {
            var e = mock(PlayerQuitEvent.class);
            when(e.getPlayer()).thenReturn(player);
            session.handlePlayerQuit(e);
            online.remove(player.getUniqueId());
        }

        void reconnect(Player p) {
            online.put(p.getUniqueId(), p);
            session.handlePlayerJoin(p);
        }

        HuntRound hunt() {
            session.clock().synchronize(0);
            session.step();
            return session.round();
        }

        void pick(Player user, Player victim) {
            var event = mock(PrePlayerAttackEntityEvent.class);
            when(event.getPlayer()).thenReturn(user);
            when(event.getAttacked()).thenReturn(victim);
            events.attack(event);
            verify(event).setCancelled(true);
        }

        EntityShootBowEvent shoot(Player user, Player victim) {
            var arrow = mock(Arrow.class);
            when(arrow.getUniqueId()).thenReturn(UUID.randomUUID());
            var shot = mock(EntityShootBowEvent.class);
            when(shot.getEntity()).thenReturn(user);
            when(shot.getHand()).thenReturn(EquipmentSlot.HAND);
            when(shot.getProjectile()).thenReturn(arrow);
            events.bow(shot);
            if (victim != null) {
                var hit = mock(ProjectileHitEvent.class);
                when(hit.getEntity()).thenReturn(arrow);
                when(hit.getHitEntity()).thenReturn(victim);
                events.hit(hit);
                events.hit(hit);
                verify(arrow).remove();
            }
            return shot;
        }

        @Override
        public void close() {
            server.close();
        }
    }

    @Test
    void countdownFollowsHiddenIntroductionLandingAndARejectedMoveAborts() throws Exception {
        try (var m = new Match(2, 1)) {
            var player = m.player(0);
            when(m.map.getTeamSpawnPoints()).thenReturn(Collections.nCopies(2, null));
            when(m.map.seats(anyInt())).thenReturn(List.of(m.spawn));
            when(m.slot.isGameplayParticipant(player)).thenReturn(false, true);
            var respawns = m.slot.recoveryMechanic();
            doAnswer(
                            c -> {
                                assertFalse(m.session.isGameplayParticipant(player));
                                assertTrue(
                                        c.<java.util.function.BooleanSupplier>getArgument(1)
                                                .getAsBoolean());
                                c.<Runnable>getArgument(3).run();
                                return null;
                            })
                    .when(respawns)
                    .restore(eq(player), any(), eq(GameMode.ADVENTURE), any());
            when(m.slot.getGameTypeEnum()).thenReturn(GameTypeEnum.FrostHunter);
            m.session.prepareBout(0);
            verify(m.field.borders).apply(player, false);
            verify(m.slot)
                    .countdown(eq(m.session), eq(5), anyString(), anyString(), anyString(), any());
        }
        try (var m = new Match(2, 1)) {
            var player = m.player(0);
            when(player.teleport(m.spawn)).thenReturn(false);
            m.session.handlePlayerJoin(player);
            verify(m.slot).abortAndReset();
            verify(m.field.borders, never()).apply(any(), anyBoolean());
        }
    }

    @Test
    void peaceReturnAndAttendanceCutoff() throws Exception {
        try (var m = new Match(3, 1)) {
            var absent = m.player(0);
            var returning = m.player(1);
            m.quit(absent);
            m.quit(returning);
            m.reconnect(returning);
            var landing = inOrder(returning);
            landing.verify(returning).teleport(m.spawn);
            landing.verify(returning).setGameMode(GameMode.ADVENTURE);
            verify(m.shoot(returning, null)).setCancelled(true);
            assertNull(m.session.round());
            var round = m.hunt();
            verify(m.gates).openOuter();
            assertFalse(round.ring().order().contains(0));
            assertTrue(round.alive(returning.getUniqueId()));
            verify(m.field).equip(returning, m.teams.get(1));
            m.reconnect(absent);
            verify(m.slot.recoveryMechanic()).sideline(absent, SidelineReason.ELIMINATED, m.spawn);
            m.session.beforeSettlement();
            verify(m.slot, never())
                    .addSharedTeamPoints(
                            eq(m.teams.get(0)), anyCollection(), anyDouble(), anyString());
        }
    }

    @Test
    void frozenAndHealthyQuitAtSameTickEndAfterOneRecheck() throws Exception {
        try (var m = new Match(2, 1)) {
            var round = m.hunt();
            var freezer = m.player(0);
            var victim = m.player(1);
            m.shoot(freezer, victim);
            assertTrue(round.frozen(victim.getUniqueId()));
            m.quit(victim);
            m.quit(freezer);
            assertTrue(round.ring().order().isEmpty());
            m.reconnect(victim);
            verify(m.slot.recoveryMechanic()).sideline(victim, SidelineReason.ELIMINATED, m.spawn);
            for (int i = 0; i < 19; i++) m.session.step();
            verify(m.slot, never()).settle(any(), any(), any());
            m.session.step();
            verify(m.slot).settle(eq(m.session), any(), any());
            verify(m.slot).addPlayerPoints(eq(freezer.getUniqueId()), eq(28d), anyString());
            verify(m.slot, never())
                    .addPlayerPoints(eq(victim.getUniqueId()), anyDouble(), anyString());
            for (var team : m.teams)
                verify(m.slot)
                        .addSharedTeamPoints(eq(team), anyCollection(), eq(296d), anyString());
        }
    }

    @Test
    void wrongTeamLocksReleaseAndUnrelatedPickDoesNotConsumeCooldown() throws Exception {
        try (var m = new Match(5, 2);
                var items = mockStatic(HuntItems.class)) {
            items.when(() -> HuntItems.pick(any())).thenReturn(true);
            var game = m.hunt();
            var ring = game.ring().order();
            var shooter = m.player(ring.getFirst());
            var wrong = m.player(ring.get(2));
            m.shoot(shooter, wrong);
            verify(shooter).setCooldown(Material.BOW, 100);
            verify(m.shoot(shooter, null)).setCancelled(true);
            assertFalse(game.frozen(wrong.getUniqueId()));
            game.coldFreeze(wrong.getUniqueId());
            m.pick(shooter, wrong);
            verify(shooter, never()).setCooldown(eq(Material.DIAMOND_PICKAXE), anyInt());
            var ally = m.online.get(new UUID(ring.getFirst(), 1));
            game.coldFreeze(ally.getUniqueId());
            m.pick(shooter, ally);
            verify(m.field).thaw(ally, game, false);
            verify(shooter).setCooldown(Material.DIAMOND_PICKAXE, 300);
            var legal = m.player(ring.get(1));
            game.coldFreeze(legal.getUniqueId());
            m.pick(shooter, legal);
            assertTrue(game.alive(legal.getUniqueId()));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pickFinishesEitherRingNeighbourAndEliminationSidelinesOnce(boolean hunter)
            throws Exception {
        try (var m = new Match(5, 1);
                var items = mockStatic(HuntItems.class)) {
            items.when(() -> HuntItems.pick(any())).thenReturn(true);
            var game = m.hunt();
            int team = hunter ? game.ring().hunter(0) : game.ring().prey(0);
            var target = m.player(team);
            m.shoot(m.player(0), target);
            m.pick(m.player(0), target);
            assertFalse(game.alive(target.getUniqueId()));
            m.session.step();
            m.session.step();
            verify(m.slot.recoveryMechanic()).sideline(target, SidelineReason.ELIMINATED, m.spawn);
            verify(m.slot).addPlayerPoints(eq(m.player(0).getUniqueId()), eq(28d), anyString());
            verify(m.slot).addPlayerPoints(eq(m.player(0).getUniqueId()), eq(12d), anyString());
        }
    }

    @Test
    void chainOfRemovalsRetargetsAndOvertimeRejectsPick() throws Exception {
        try (var m = new Match(5, 1);
                var items = mockStatic(HuntItems.class)) {
            items.when(() -> HuntItems.pick(any())).thenReturn(true);
            var game = m.hunt();
            var ring = game.ring().order();
            var survivor = m.player(ring.getFirst());
            var target = m.player(ring.get(3));
            for (int i = 1; i <= 2; i++) {
                var removed = m.player(ring.get(i));
                m.session.removeRuntimePlayers(Set.of(removed.getUniqueId()));
                verify(m.field).clear(removed);
            }
            assertEquals(ring.get(3), game.ring().prey(ring.getFirst()));
            m.session.clock().synchronize(0);
            m.session.step();
            assertEquals(HuntTimeline.Phase.OVERTIME, m.session.clock().phase());
            verify(m.field).overtime(anyLong(), anyCollection());
            game.coldFreeze(target.getUniqueId());
            m.pick(survivor, target);
            assertTrue(game.alive(target.getUniqueId()));
            assertEquals(0, game.pickCooldown(survivor.getUniqueId()));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 12, 16})
    void settlementUsesEntireRosterAndOneSummary(int count) throws Exception {
        try (var m = new Match(count, 3)) {
            var absent = m.online.remove(new UUID(0, 2));
            m.hunt();
            m.session.beforeSettlement();
            m.session.publishResult();
            var totals = ArgumentCaptor.forClass(Double.class);
            verify(m.slot, times(count))
                    .addSharedTeamPoints(
                            any(), argThat(ids -> ids.size() == 3), totals.capture(), anyString());
            assertEquals(
                    switch (count) {
                        case 2 -> 592;
                        case 12 -> 1976;
                        default -> 2112;
                    },
                    totals.getAllValues().stream().mapToDouble(Double::doubleValue).sum(),
                    1e-8);
            verify(m.slot, times(count * 3 - 1)).addPlayerPoints(any(), eq(20d), anyString());
            verify(m.slot, never())
                    .addPlayerPoints(eq(absent.getUniqueId()), anyDouble(), anyString());
            verify(m.slot.audience()).message(anyString());
        }
    }

    @Test
    void viewerWorldJoinRespawnAndExitCallbacks() throws Exception {
        try (var m = new Match(2, 1)) {
            var p = m.player(0);
            var viewer = new FrostHunterEvents.Viewers(m.session);
            var event = mock(PlayerChangedWorldEvent.class);
            when(event.getPlayer()).thenReturn(p);
            viewer.world(event);
            var join = mock(PlayerJoinEvent.class);
            when(join.getPlayer()).thenReturn(p);
            viewer.join(join);
            var respawn = mock(com.destroystokyo.paper.event.player.PlayerPostRespawnEvent.class);
            when(respawn.getPlayer()).thenReturn(p);
            viewer.respawn(respawn);
            verify(m.field, times(3)).reapply(p);
            when(m.slot.isManagedSpectator(p)).thenReturn(true);
            m.session.showSpectatorOverlay(p);
            verify(m.field.borders).apply(p, false);
            m.session.clearSpectatorOverlay(p);
            verify(m.field.borders).clear(p);
            m.session.onClose();
            viewer.world(event);
            verify(m.field, times(3)).reapply(p);
        }
    }
}
