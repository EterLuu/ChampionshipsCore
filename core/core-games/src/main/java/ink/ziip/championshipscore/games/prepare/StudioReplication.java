package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * The desired count can change many times before the old physical extent is cleared. Keep the
 * latter, and any pending source resize, through draft save/reopen.
 */
public final class StudioReplication {
    private static final String EXTENT = "prepare.replica-extent";
    private static final String SOURCE = "prepare.replica-source";
    private final PrepareSession session;
    private final BaseGameConfig config;
    private int builtCount;

    void recordCount() {
        builtCount = physicalCount();
    }

    StudioReplication(PrepareSession session) {
        this.session = session;
        config = session.getTarget().config();
        recordCount();
    }

    public static boolean supports(GameTypeEnum game) {
        return switch (game) {
            case BattleBox,
                    LaserBox,
                    ParkourTag,
                    TNTRun,
                    HotyCodyDusky,
                    LaserShowdown,
                    FrostbiteShowdown,
                    BuildMart,
                    CraftingFeast,
                    IAmNotARobot ->
                    true;
            default -> false;
        };
    }

    public boolean supported() {
        return supports(session.getGameType());
    }

    public ReplicationMode mode() {
        return config instanceof FourArenaConfig four && four.isPrebuilt()
                        || config instanceof HotyCodyDuskyConfig hot
                                && hot.isPrebuilt()
                                && !pendingSweep(hot)
                ? ReplicationMode.PREBUILT
                : ReplicationMode.GENERATED;
    }

    public boolean generated() {
        return supported() && mode() == ReplicationMode.GENERATED;
    }

    public int maxCount() {
        return switch (session.getGameType()) {
            case LaserShowdown, FrostbiteShowdown -> 4;
            case IAmNotARobot -> VerificationCourse.MAX_LANES;
            case CraftingFeast, BuildMart -> 16;
            default -> 64;
        };
    }

    public int count() {
        return switch (config) {
            case FourArenaConfig ignored -> 4;
            case BattleBoxConfig c -> c.getCopyCount();
            case LaserBoxConfig c -> c.getCopyCount();
            case ParkourTagConfig c -> c.getCopyCount();
            case TNTRunConfig c -> c.getCopies();
            case HotyCodyDuskyConfig c -> c.getCopies();
            case BuildMartConfig c -> c.getBaseCount();
            case CraftingFeastConfig c -> c.getRestaurants();
            case RobotConfig c -> c.getLanes();
            default -> 1;
        };
    }

    public int physicalCount() {
        return count() + (config instanceof BuildMartConfig ? 1 : 0);
    }

    public int previousCount() {
        var yaml = config.getConfiguration();
        return yaml == null ? builtCount : yaml.getInt(EXTENT, builtCount);
    }

    public void changeCount(int requested) {
        if (config instanceof FourArenaConfig || !generated()) return;
        int value = Math.clamp(requested, 1, maxCount());
        if (value == count()) return;
        invalidate();
        switch (config) {
            case BattleBoxConfig c -> c.setCopyCount(value);
            case LaserBoxConfig c -> c.setCopyCount(value);
            case ParkourTagConfig c -> c.setCopyCount(value);
            case TNTRunConfig c -> c.setCopies(value);
            case HotyCodyDuskyConfig c -> {
                if (value == 1 && c.getCopySpawn() == null && !c.getSpawnPoints().isEmpty())
                    c.setCopySpawn(c.runtimePoint(c.getSpawnPoints().getFirst()));
                c.setCopies(value);
                if (value == 1 && !pendingSweep(c)) useSingleArena(c);
            }
            case BuildMartConfig c -> c.setBaseCount(value);
            case CraftingFeastConfig c -> c.setRestaurants(value);
            case RobotConfig c -> {
                if (c.isPrepareWorldBuilt() && !c.beginLaneReplication(c.lanesToClear()))
                    throw new IllegalStateException(
                            MessageConfig.codeText("studio.games.IAmNotARobot.venue-state"));
                c.setLanes(value);
            }
            default -> throw new IllegalStateException();
        }
        session.markDirty();
    }

    private void useSingleArena(HotyCodyDuskyConfig hot) {
        if (hot.getCopySpawn() == null && !hot.getSpawnPoints().isEmpty())
            hot.setCopySpawn(hot.runtimePoint(hot.getSpawnPoints().getFirst()));
        if (hot.getAreaPos1() != null && hot.getAreaPos2() != null)
            hot.prepareCopyGrid(StudioRegion.of(hot.getAreaPos1(), hot.getAreaPos2()).size());
        clearPending();
    }

    public void toggleMode() {
        boolean enable = !generated();
        if (config instanceof FourArenaConfig c) {
            if (enable) {
                c.usePrebuiltArenas();
                c.setTemplateCaptured(true);
            } else c.usePrebuiltArenas();
        } else if (config instanceof HotyCodyDuskyConfig hot) {
            if (hot.getCopySpawn() == null && !hot.getSpawnPoints().isEmpty())
                hot.setCopySpawn(hot.runtimePoint(hot.getSpawnPoints().getFirst()));
            if (enable) {
                var source = source();
                if (source != null) {
                    hot.setAreaPos1(source.min());
                    hot.setAreaPos2(source.max());
                }
                int n = Math.max(2, hot.getCopies());
                hot.setCopies(n);
                hot.setCopyBounds(new java.util.ArrayList<>());
                // Never clear a hand-built row on conversion.
                config.getConfiguration().set(EXTENT, 1);
            } else {
                changeCount(1);
                return;
            }
        } else return;
        if (enable) invalidate();
        else clearPending();
        session.markDirty();
    }

    public StudioRegion source() {
        var doc = config.getConfiguration();
        if (doc != null && doc.contains(SOURCE))
            return StudioRegion.of(
                    VectorConfig.read(doc.get(SOURCE + ".min")),
                    VectorConfig.read(doc.get(SOURCE + ".max")));
        return switch (config) {
            case FourArenaConfig c -> StudioRegion.of(c.getArenaMin(), c.getArenaMax());
            case HotyCodyDuskyConfig hot
                    when !hot.getCopyBounds().isEmpty()
                            && hot.getCopyBounds().size() == hot.getCopies() -> {
                var first = hot.getCopyBoxes().getFirst();
                yield StudioRegion.of(first.getMin(), first.getMax().subtract(new Vector(1, 1, 1)));
            }
            case BuildMartConfig c ->
                    StudioRegion.sized(c.getBaseSourceOrigin(), c.getBaseSchematicSize());
            case CraftingFeastConfig c -> StudioRegion.sized(c.getCopyOrigin(), c.getCopySize());
            case RobotConfig ignored ->
                    StudioRegion.sized(
                            VerificationCourse.VENUE_GRID.origin(0), VerificationCourse.VENUE_SIZE);
            default -> StudioRegion.of(config.getAreaPos1(), config.getAreaPos2());
        };
    }

    public void selectSource(Vector a, Vector b) {
        var region = StudioRegion.of(a, b);
        var min = region.min();
        var max = region.max();
        switch (config) {
            case FourArenaConfig c -> {
                if (!c.isPrebuilt() || c.getArenaMin() == null && !c.isPrepareWorldBuilt())
                    c.setTemplateBounds(min, max);
                else {
                    c.setArenaMin(min);
                    c.setArenaMax(max);
                }
            }
            case BattleBoxConfig c -> {
                c.setAreaPos1(min);
                c.setAreaPos2(max);
            }
            case LaserBoxConfig c -> {
                c.setAreaPos1(min);
                c.setAreaPos2(max);
            }
            case ParkourTagConfig c -> {
                c.setAreaPos1(min);
                c.setAreaPos2(max);
            }
            case TNTRunConfig c -> {
                c.setAreaPos1(min);
                c.setAreaPos2(max);
            }
            case HotyCodyDuskyConfig c -> {
                c.setAreaPos1(min);
                c.setAreaPos2(max);
                if (!c.getCopyBounds().isEmpty()) {
                    var boxes = new java.util.ArrayList<>(c.getCopyBounds());
                    boxes.set(
                            0,
                            java.util.Map.of(
                                    "pos1",
                                    VectorConfig.toMap(min),
                                    "pos2",
                                    VectorConfig.toMap(max)));
                    c.setCopyBounds(boxes);
                } else if (c.getCopies() == 1 && !pendingSweep(c)) useSingleArena(c);
            }
            case BuildMartConfig c -> stageSource(region);
            case CraftingFeastConfig c -> stageSource(region);
            default -> throw new IllegalStateException();
        }
        if (count() < 1) changeCount(config instanceof HotyCodyDuskyConfig ? 2 : 1);
        invalidate();
        session.markDirty();
    }

    private void stageSource(StudioRegion region) {
        VectorConfig.write(config.getConfiguration(), SOURCE + ".min", region.min());
        VectorConfig.write(config.getConfiguration(), SOURCE + ".max", region.max());
    }

    public void invalidate() {
        if (!generated()) return;
        var doc = config.getConfiguration();
        if (doc != null && !doc.contains(EXTENT))
            doc.set(EXTENT, config.isPrepareWorldBuilt() ? builtCount : 1);
        session.setStamped(false);
    }

    private void clearPending() {
        var doc = config.getConfiguration();
        doc.set(EXTENT, null);
        doc.set(SOURCE, null);
    }

    public boolean needsSync() {
        if (!generated()) return false;
        if (physicalCount() != builtCount
                || !config.isPrepareWorldBuilt()
                || count() < 1
                || config.getConfiguration() != null && config.getConfiguration().contains(EXTENT))
            return true;
        if (config instanceof FourArenaConfig c) return !c.isCopyLayoutCurrent();
        if (config instanceof RobotConfig c) return !c.isLaneLayoutReady();
        var source = source();
        if (source == null) return true;
        var prior = previousLayout();
        return prior == null
                || !source.size().equals(prior.size())
                || !source.min().equals(prior.grid().origin(0));
    }

    private record Layout(ArenaGrid grid, Vector size) {}

    private Layout previousLayout() {
        return switch (config) {
            case BattleBoxConfig c -> new Layout(c.getCopyGrid(), c.getCopySize());
            case LaserBoxConfig c -> new Layout(c.getCopyGrid(), c.getCopySize());
            case ParkourTagConfig c -> new Layout(c.getCopyGrid(), c.getCopySize());
            case TNTRunConfig c -> new Layout(c.getCopyGrid(), c.getCopySize());
            case HotyCodyDuskyConfig c -> new Layout(c.getCopyGrid(), c.getCopySize());
            case BuildMartConfig c -> new Layout(c.getBaseGrid(), c.getBaseSchematicSize());
            case CraftingFeastConfig c -> new Layout(c.grid(), c.getCopySize());
            default -> null;
        };
    }

    public static void syncReplicas(PrepareSession session, Player player) throws IOException {
        var replication = session.replication();
        if (!replication.generated()) return;
        var target = session.getTarget();
        if (!target.canSaveMap() || !session.correctWorld(player))
            throw new IOException(MessageConfig.codeText("studio.template.failure"));
        replication.sync(player.getWorld(), player);
    }

    void syncInEditor(org.bukkit.World world) throws IOException {
        if (!(session.getTarget() instanceof TemplateEditorTarget target)
                || !target.owns(world)
                || !target.canSaveMap()
                || !generated()
                || !(config instanceof CraftingFeastConfig
                        || config instanceof HotyCodyDuskyConfig))
            throw new IOException("Invalid editor for headless replication");
        sync(world, null);
    }

    private void sync(org.bukkit.World world, Player player) throws IOException {
        var region = source();
        if (region == null)
            throw new IOException(MessageConfig.codeText("studio.four-arenas.boundary-missing"));
        if (count() < 1) changeCount(config instanceof HotyCodyDuskyConfig ? 2 : 1);
        if (count() > maxCount() || previousCount() > maxCount() + 1)
            throw new IOException("replication.count");
        invalidate();
        if (!config.markPrepareDirty())
            throw new IOException(MessageConfig.codeText("studio.template.failure"));
        if (!(config instanceof RobotConfig)) {
            var file =
                    switch (config) {
                        case BuildMartConfig c -> c.getBaseSchematicFile();
                        case CraftingFeastConfig c -> c.restaurantSchematicFile();
                        default -> new File(config.mapSchematicsDir(), "arena.schem");
                    };
            Files.createDirectories(file.toPath().getParent());
            var edits = session.getPlugin().getWorldEditManager();

            var old = previousLayout();
            if (old != null && old.size() != null && previousCount() > 1) {
                var sourceBox =
                        org.bukkit.util.BoundingBox.of(
                                region.min(), region.min().clone().add(region.size()));
                if (ArenaPreparer.copyBoxes(old.grid(), previousCount(), old.size()).stream()
                        .skip(1)
                        .anyMatch(sourceBox::overlaps))
                    throw new IOException(
                            MessageConfig.codeText("studio.four-arenas.source-overlap"));
            }
            edits.saveCuboidAsSchematic(world, region.min(), region.size(), file);
            if (!region.size().equals(edits.getSchematicDimensions(file)))
                throw new IOException(
                        MessageConfig.codeText("studio.four-arenas.template-mismatch"));
            if (config instanceof BuildMartConfig c) c.setBaseSourceOrigin(region.min());
            if (config instanceof CraftingFeastConfig c) {
                ArenaPreparer.clearAdditionalCopies(
                        session.getPlugin(), world, old.grid(), previousCount(), old.size());
                c.setCopyOrigin(region.min());
            }
        }
        var step = session.step("stamp");
        String feedback =
                player == null
                        ? ((ink.ziip.championshipscore.games.prepare.step.StampStep) step)
                                .stampInWorld(session, count())
                        : step.stamp(session, player, count());
        if (!session.isStamped()) throw new IOException(feedback);
        clearPending();
        if (!config.markPrepareDirty())
            throw new IOException(MessageConfig.codeText("studio.template.failure"));
    }

    private boolean pendingSweep(HotyCodyDuskyConfig hot) {
        return hot.getCopies() == 1 && hot.getCopyBounds().isEmpty() && previousCount() > 1;
    }

    static void invalidateImport(
            GameTypeEnum game, org.bukkit.configuration.file.YamlConfiguration yaml) {
        if (!supports(game)) return;
        yaml.set("prepare.world-built", false);
        yaml.set(EXTENT, null);
        yaml.set(SOURCE, null);
    }
}
