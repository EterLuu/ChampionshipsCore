package ink.ziip.championshipscore.games.registry;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.SubArenaSupport;
import ink.ziip.championshipscore.core.game.venue.PartitionedGridVenue;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.params.provider.Arguments;

import java.util.*;
import java.util.function.ToIntFunction;
import java.util.stream.*;

/** Real slot selection and projected session input with no running Paper server. */
public final class PartitionedGridFixture implements AutoCloseable {
    public static Stream<Arguments> cases() {
        return Stream.of(2, 4, 5, 8, 12, 16)
                .flatMap(
                        teams ->
                                Stream.of("omitted", "auto", "all", "2,4")
                                        .map(option -> Arguments.of(teams, option)));
    }

    public final TestPlugin plugin = allocate(TestPlugin.class);
    private final Object previous = field(Bukkit.class, "server").get(null);
    public final World world =
            proxy(
                    World.class,
                    (self, m, args) ->
                            switch (m.getName()) {
                                case "getName" -> "grid";
                                case "equals" -> self == args[0];
                                case "hashCode" -> System.identityHashCode(self);
                                default -> throw new AssertionError(m.getName());
                            });
    public final List<ChampionshipTeam> teams = new ArrayList<>();
    public final List<UUID> players = new ArrayList<>();
    public final List<Integer> expected;
    private final String option;

    public PartitionedGridFixture(int count, String option) throws Exception {
        this(count, option, 4);
    }

    public PartitionedGridFixture(int count, String option, int size) throws Exception {
        this.option = option;
        expected =
                switch (option) {
                    case "all" -> List.of(0, 1, 2, 3);
                    case "2,4" -> List.of(1, 3);
                    default ->
                            switch (count) {
                                case 2, 4 -> List.of(0);
                                case 5, 8 -> List.of(0, 1);
                                case 12 -> List.of(0, 1, 2);
                                case 16 -> List.of(0, 1, 2, 3);
                                default -> throw new AssertionError(count);
                            };
                };
        for (int i = 0; i < count; i++) {
            var members = new LinkedHashSet<UUID>();
            for (int j = 0; j < size; j++) members.add(new UUID(i + 1, j + 1));
            players.addAll(members);
            teams.add(new ChampionshipTeam(i + 1, "team" + i, "red", "#ff5555", members, null) {});
        }
        var server =
                proxy(
                        Server.class,
                        (self, m, args) ->
                                switch (m.getName()) {
                                    case "getWorld" -> world;
                                    case "getScheduler" -> null;
                                    default -> throw new AssertionError(m.getName());
                                });
        set(plugin, "server", server);
        set(
                plugin,
                "pluginMeta",
                proxy(
                        io.papermc.paper.plugin.configuration.PluginMeta.class,
                        (p, m, a) -> "championshipscore"));
        set(plugin, "gameManager", allocate(GameManager.class));
        field(Bukkit.class, "server").set(null, server);
    }

    public <C extends BaseGameConfig> C configure(C config) throws Exception {
        set(config, "configuration", new YamlConfiguration());
        config.bindActiveRuntimeWorld("grid");
        return config;
    }

    public <C extends BaseGameConfig> SessionContext<C> request(ArenaSlot<C> slot)
            throws Exception {
        assertInstanceOf(PartitionedGridVenue.class, slot.venue());
        if (!option.equals("omitted")) slot.prepareArenaSelection(ArenaSelection.parse(option));
        var selection = InstanceFixture.pendingSelection(slot);
        var active = SubArenaSupport.resolve(slot, selection, teams.size());
        slot.validateSubArenas(active, teams.size());
        assertEquals(expected, active);
        var request = InstanceFixture.request(slot, teams, players);
        return new SessionContext<>(
                slot, request.config(), request.context(), teams, players, active, false);
    }

    public void assertBalanced(ToIntFunction<UUID> assignment) {
        var counts = new LinkedHashMap<Integer, Integer>();
        expected.forEach(i -> counts.put(i, 0));
        for (var team : teams) {
            var perTeam = new HashMap<Integer, Integer>();
            for (var id : team.getMembers()) {
                int arena = assignment.applyAsInt(id);
                assertTrue(expected.contains(arena));
                counts.merge(arena, 1, Integer::sum);
                perTeam.merge(arena, 1, Integer::sum);
            }
            assertEquals(expected.size(), perTeam.size());
            assertTrue(Collections.max(perTeam.values()) - Collections.min(perTeam.values()) <= 1);
        }
        assertEquals(
                Collections.nCopies(expected.size(), players.size() / expected.size()),
                List.copyOf(counts.values()));
    }

    @Override
    public void close() throws Exception {
        field(Bukkit.class, "server").set(null, previous);
    }
}
