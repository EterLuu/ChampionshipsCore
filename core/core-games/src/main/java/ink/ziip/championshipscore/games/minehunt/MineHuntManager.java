package ink.ziip.championshipscore.games.minehunt;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.*;
import ink.ziip.championshipscore.core.daily.DailyGameAdapter;
import ink.ziip.championshipscore.core.game.slot.*;
import ink.ziip.championshipscore.core.game.world.LocalWorldGame;
import ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig;
import ink.ziip.championshipscore.games.minehunt.execution.*;
import ink.ziip.championshipscore.games.minehunt.runtime.MineHuntSlot;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldService;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.spi.game.*;
import ink.ziip.championshipscore.spi.game.world.*;

import org.bukkit.*;

import java.util.*;
import java.util.concurrent.*;

public final class MineHuntManager extends ArenaSlotManager<MineHuntConfig, MineHuntSlot>
        implements DailyGameAdapter, LocalWorldGame {
    private static final String MAP = "minehunt";
    private ManagedWorldService owner;
    private ManagedWorldSlot worlds;
    private MineHuntConfig config;
    private final boolean remote;

    public MineHuntManager(RuntimePlugin plugin) {
        super(plugin);
        remote = "REMOTE".equalsIgnoreCase(CCConfig.MINEHUNT_EXECUTION_MODE);
    }

    public GameTypeEnum game() {
        return GameTypeEnum.MineHunt;
    }

    public boolean remoteExecutionConfigured() {
        return remote;
    }

    @Override
    public void refreshMapInstances(String name) {
        if (MAP.equals(name) && worlds != null && config != null && config.worlds() != null) {
            var spec = GamesConfig.settings(plugin).mineHunt().borders();
            worlds.configure(spec);
            if (worlds.ready() && !plugin.getDailyManager().isGameRunning(game()))
                worlds.active().borders(spec);
        }
    }

    public MineHuntConfig getRemoteConfig(String name) {
        return remoteExecutionConfigured() && MAP.equals(name) ? config : null;
    }

    public void load() {
        var rules = GamesConfig.settings(plugin).mineHunt();
        if (!remote && "DAILY".equalsIgnoreCase(CCConfig.MODE)) {
            var service = plugin.getWorldManager().managedWorlds();
            if (service != owner) {
                worlds =
                        service.register(
                                GameType.MINEHUNT,
                                rules.borders(),
                                () -> ThreadLocalRandom.current().nextLong(),
                                MineHuntManager::configure);
                owner = service;
            }
            worlds.configure(rules.borders());
            if (worlds.active() == null) worlds.promote();
            config = new MineHuntConfig(plugin, worlds);
            registerMapInstances(MAP, List.of(new MineHuntSlot(plugin, config)));
        } else config = new MineHuntConfig(plugin, null);
    }

    private static void configure(World world) {
        world.setDifficulty(Difficulty.NORMAL);
        world.setGameRule(GameRules.KEEP_INVENTORY, false);
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        world.setGameRule(GameRules.SHOW_DEATH_MESSAGES, false);
        world.setGameRule(GameRules.LOCATOR_BAR, false);
        world.setGameRule(GameRules.SPECTATORS_GENERATE_CHUNKS, false);
        applyPhase(world, false);
    }

    public static void applyPhase(WorldTriad triad, boolean running) {
        for (World world : triad.worlds()) applyPhase(world, running);
        if (running) {
            var overworld = triad.overworld();
            overworld.setTime(0);
            overworld.setStorm(false);
            overworld.setThundering(false);
        }
    }

    private static void applyPhase(World world, boolean running) {
        world.setGameRule(GameRules.ADVANCE_TIME, running);
        world.setGameRule(GameRules.ADVANCE_WEATHER, running);
        world.setGameRule(GameRules.SPAWN_MOBS, running);
        world.setGameRule(GameRules.SPAWN_MONSTERS, running);
        world.setGameRule(GameRules.SPAWNER_BLOCKS_WORK, running);
        world.setGameRule(GameRules.RANDOM_TICK_SPEED, running ? 3 : 0);
        world.setPVP(running);
    }

    @Override
    public void unload() {
        super.unload();
        config = null;
    }

    @Override
    protected Set<String> registeredNames() {
        return config == null ? Set.of() : Set.of(MAP);
    }

    @Override
    protected MineHuntConfig registeredConfig(String name) {
        return MAP.equals(name) ? config : null;
    }

    @Override
    public boolean canEditMap(String name) {
        return false;
    }

    @Override
    public boolean deleteArea(String name) {
        return false;
    }

    @Override
    public boolean canRenameArea(String name) {
        return false;
    }

    protected boolean createAreaDraft(String name) {
        return false;
    }

    protected boolean loadAreaAfterRename(String name, String world) {
        return false;
    }

    public int availableSlots() {
        if (config == null || plugin.getDailyManager().isGameRunning(game())) return 0;
        var router = plugin.getGameManager().getWorldExecutionRouter();
        if (remote != (router.mode(game()) == WorldExecutionMode.REMOTE)) return 0;
        return router.canStart(new MineHuntStartRequest<>(UUID.randomUUID(), List.of())) ? 1 : 0;
    }

    public boolean localWorldReady() {
        var slot = getArea(MAP);
        return !remote
                && slot != null
                && slot.ready()
                && plugin.getGameManager().admission().isDailyCandidate(slot);
    }

    public CompletionStage<StartResult> start(Attempt attempt) {
        if (!attempt.active() || availableSlots() == 0 || attempt.teams().size() != 2)
            return CompletableFuture.completedFuture(null);
        var request = new MineHuntStartRequest<>(UUID.randomUUID(), attempt.teams());
        return plugin.getGameManager()
                .getWorldExecutionRouter()
                .start(request)
                .thenApply(
                        ok -> {
                            if (!ok || !attempt.active()) return null;
                            var slot =
                                    remote
                                            ? plugin.getGameManager()
                                                    .remoteWorlds()
                                                    .byMatchId(request.matchId())
                                            : getArea(MAP);
                            return slot == null ? null : new StartResult(MAP, slot);
                        });
    }

    public boolean startLocalWorld(
            WorldStartRequest<ChampionshipTeam> request,
            java.util.function.Predicate<ArenaSlot<?>> admit) {
        if (!(request instanceof MineHuntStartRequest<?>)
                || request.teams().size() != 2
                || !localWorldReady()) return false;
        var border = GamesConfig.settings(plugin).mineHunt().borders();
        worlds.configure(border);
        worlds.active().borders(border);
        return admit.test(getArea(MAP));
    }
}
