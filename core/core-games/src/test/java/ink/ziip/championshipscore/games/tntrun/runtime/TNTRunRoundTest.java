package ink.ziip.championshipscore.games.tntrun.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.games.tntrun.presentation.TNTRunSidebar;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.scheduler.*;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

import java.util.*;
import java.util.logging.Logger;

/** Start position, early finish and tied placement without a running server. */
@ExtendWith(ConfigurationStateExtension.class)
class TNTRunRoundTest {
    private static final double SPAWN_Y = 70;
    private Object previous;
    private final Map<UUID, Player> online = new HashMap<>();
    private final List<Runnable> later = new ArrayList<>();
    private final World world = mock(World.class);
    private Area area;

    @BeforeEach
    void open() throws Exception {
        previous = field(Bukkit.class, "server").get(null);
        var task = mock(BukkitTask.class);
        var scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTaskLater(any(), any(Runnable.class), anyLong()))
                .thenAnswer(
                        call -> {
                            assertEquals(1L, call.<Long>getArgument(2));
                            later.add(call.getArgument(1));
                            return task;
                        });
        var server = mock(Server.class);
        when(server.getPlayer(any(UUID.class))).thenAnswer(c -> online.get(c.getArgument(0)));
        when(server.getScheduler()).thenReturn(scheduler);
        field(Bukkit.class, "server").set(null, server);
        var plugin = allocate(TestPlugin.class);
        set(plugin, "server", server);
        var games = allocate(GameManager.class);
        set(games, "spectatorManager", new SpectatorManager(plugin, games));
        set(plugin, "gameManager", games);
        area = InstanceFixture.isolated(Area.class, allocate(Slot.class));
        InstanceFixture.plugin(area, plugin);
        InstanceFixture.configure(area, allocate(TNTRunConfig.class));
        set(area.slot(), "scheduler", scheduler);
        set(area, "deathPlayer", new ArrayList<UUID>());
        set(area, "nonStarters", new HashSet<UUID>());
        set(area, "playerSpawnLocations", new HashMap<UUID, Location>());
        ((Slot) area.slot()).points = new HashMap<>();
        area.returned = new ArrayList<>();
        InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
    }

    @AfterEach
    void close() throws Exception {
        field(Bukkit.class, "server").set(null, previous);
    }

    @ParameterizedTest
    @CsvSource({"0,0", "1,100", "2,85", "3,67", "4,50", "6,33", "64,3"})
    void survivorsSplitTheBonusesOfThePlacesTheyShare(int survivors, int share) {
        assertEquals(share, TNTRunSession.survivorShare(List.of(100, 70, 30), survivors));
    }

    @Test
    void lastPlayersOutTakeOnlyThePlacesBelowTheSurvivors() throws Exception {
        var ids = roster(5);
        area.getDeathPlayer().addAll(ids.subList(0, 3));
        area.calculatePoints();
        var points = ((Slot) area.slot()).points;
        assertEquals(Map.of(ids.get(3), 85D, ids.get(4), 85D, ids.get(2), 30D), points);

        points.clear();
        area.getDeathPlayer().clear();
        area.calculatePoints();
        assertEquals(Set.copyOf(ids), points.keySet());
        assertEquals(Set.of(40D), Set.copyOf(points.values()));

        points.clear();
        area.getDeathPlayer().addAll(ids);
        area.calculatePoints();
        assertEquals(Map.of(ids.get(4), 100D, ids.get(3), 70D, ids.get(2), 30D), points);
    }

    @Test
    void outcomeLinesNameTheTowerHeightAndTime() throws Exception {
        TNTRunConfig config = area.slot().getGameConfig();
        set(config, "configuration", new YamlConfiguration());
        config.bindActiveRuntimeWorld("arena");
        config.setCopies(3);
        config.setCopySize(new Vector(16, 96, 16));
        config.setCopyLayoutOrigin(new Vector(-8, 0, -8));
        config.setCopyLayoutStep(new Vector(128, 0, 0));
        set(area, "activeSubArenas", List.of(0, 2));
        set(area, "roundSeconds", 180);
        InstanceFixture.remaining(area.slot(), 15);
        var first = player(SPAWN_Y - 52.5, false);
        var third = player(SPAWN_Y, false);
        when(first.getName()).thenReturn("first");
        when(third.getName()).thenReturn("third");
        when(third.getLocation()).thenReturn(new Location(world, 256, SPAWN_Y, 0));
        var lines = new ArrayList<String>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setFilter(
                entry -> {
                    lines.add(entry.getMessage());
                    return false;
                });
        set(area.slot().plugin(), "logger", logger);
        area.calculatePoints();
        assertEquals(2, lines.size());
        String expected = "玩家=%s uuid=%s 状态=存活 | 用时=165秒 副本=%d 高度=%d 落雨=true 剩余存活=2";
        assertTrue(
                lines.get(0).contains(expected.formatted("first", first.getUniqueId(), 1, 17)),
                lines.get(0));
        assertTrue(
                lines.get(1).contains(expected.formatted("third", third.getUniqueId(), 3, 70)),
                lines.get(1));
    }

    @Test
    void theRoundEndsOneTickAfterOnlyOnePlayerIsLeft() throws Exception {
        var ids = roster(4);
        area.addDeathPlayer(ids.get(0));
        area.addDeathPlayer(ids.get(1));
        assertTrue(later.isEmpty());
        area.addDeathPlayer(ids.get(2));
        assertFalse(area.addDeathPlayer(ids.get(2)));
        assertEquals(1, later.size());
        assertEquals(0, area.ends);
        later.getFirst().run();
        assertEquals(1, area.ends);
    }

    @Test
    void playersFallingInTheSameTickAreAllRankedBeforeTheEnd() throws Exception {
        var ids = roster(3);
        ids.forEach(area::addDeathPlayer);
        assertEquals(1, later.size());
        later.getFirst().run();
        assertEquals(1, area.ends);
        assertEquals(ids, area.getDeathPlayer());
        assertEquals(0, area.getSurvivedPlayerNums());
    }

    @Test
    void removedPlayersAlsoDecideTheRoundButOnlyDuringPlay() throws Exception {
        var ids = roster(3);
        area.addDeathPlayer(ids.getFirst());
        InstanceFixture.roster(area, ids.subList(0, 2));
        assertEquals(1, area.getSurvivedPlayerNums());
        InstanceFixture.stage(area.slot(), GameStageEnum.COUNTDOWN);
        area.checkCompletion();
        assertTrue(later.isEmpty());
        InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
        area.checkCompletion();
        assertEquals(1, later.size());
    }

    @Test
    void onlyPlayersOffTheTopFloorReturnWhenPlayBegins() throws Exception {
        area.floorY = (int) SPAWN_Y - 1;
        var standing = player(SPAWN_Y, false);
        var jumping = player(SPAWN_Y + 1.25, false);
        var gliding = player(SPAWN_Y + 3, true);
        var fallen = player(SPAWN_Y - 30, false);
        var offEdge = player(SPAWN_Y - 2, false);
        when(offEdge.getLocation()).thenReturn(new Location(world, 90, SPAWN_Y - 2, 0));
        var eliminated = player(SPAWN_Y - 30, false);
        area.getDeathPlayer().add(eliminated.getUniqueId());
        invoke("returnStrays");
        assertEquals(List.of(gliding, fallen, offEdge), area.returned);
        verify(gliding).setGliding(false);
        for (var kept : List.of(standing, jumping, eliminated))
            verify(kept, never()).setFallDistance(anyFloat());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameStageEnum.class,
            names = {"PREPARATION", "COUNTDOWN"})
    void leavingTheTopFloorBeforeTheStartReturnsThePlayerAtOnce(GameStageEnum stage)
            throws Exception {
        InstanceFixture.stage(area.slot(), stage);
        var events = new TNTRunEvents(area);
        var near = player(SPAWN_Y - 4, false);
        var fallen = player(SPAWN_Y - 4.1, false);
        for (var person : List.of(near, fallen))
            events.handleRoutedPlayerMoveLow(
                    new PlayerMoveEvent(person, person.getLocation(), person.getLocation()));
        assertEquals(List.of(fallen), area.returned);
        assertTrue(area.getDeathPlayer().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"180,45", "135,0", "134,44", "90,0", "51,1", "20,0", "19,-1", "0,-1"})
    void sidebarCountsDownToEachOfTheFourRains(int remaining, int expected) throws Exception {
        roster(2);
        InstanceFixture.remaining(area.slot(), remaining);
        assertEquals(expected, area.secondsUntilRain());
        var sidebar = mock(SidebarContribution.class);
        TNTRunSidebar.contribute(area, sidebar);
        if (expected < 0) verify(sidebar).omit("tntrun.rain-countdown");
        else verify(sidebar).put("tntrun.rain-countdown", Integer.toString(expected));
        InstanceFixture.stage(area.slot(), GameStageEnum.END);
        assertEquals(-1, area.secondsUntilRain());
    }

    private List<UUID> roster(int size) throws Exception {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < size; i++) ids.add(new UUID(1, i));
        InstanceFixture.roster(area, ids);
        return ids;
    }

    private Player player(double y, boolean gliding) throws Exception {
        var id = UUID.randomUUID();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getLocation()).thenReturn(new Location(world, 0, y, 0));
        when(player.isGliding()).thenReturn(gliding);
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        online.put(id, player);
        var ids = new ArrayList<>(area.participants());
        ids.add(id);
        InstanceFixture.roster(area, ids);
        area.getPlayerSpawnLocations().put(id, new Location(world, 0, SPAWN_Y, 0));
        return player;
    }

    private void invoke(String name) throws Exception {
        var method = TNTRunSession.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(area);
    }

    private static final class Slot extends ArenaSlot<TNTRunConfig> {
        Map<UUID, Double> points;

        Slot() {
            super(null, null, null, null);
        }

        @Override
        public boolean notAreaPlayer(Player player) {
            return false;
        }

        @Override
        public boolean isIntroductionPhase() {
            return false;
        }

        @Override
        public boolean notInArea(Location at) {
            return false;
        }

        @Override
        public void addPlayerPoints(UUID id, double amount, String reason) {
            points.merge(id, amount, Double::sum);
        }
    }

    private static final class Area extends TNTRunSession {
        List<Player> returned;
        int ends;
        int floorY;

        Area() {
            super(null);
        }

        @Override
        public Block getBlockUnderLocation(Location at, double bias) {
            boolean floor = at.getX() < 50 && at.getBlockY() - 1 <= floorY && floorY <= at.getY();
            return floor ? mock(Block.class) : null;
        }

        @Override
        public void teleportPlayerToSpawnPoint(Player player) {
            returned.add(player);
        }

        @Override
        protected void beforeSettlement() {
            ends++;
            try {
                set(slot, "activeSession", null);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }
    }
}
