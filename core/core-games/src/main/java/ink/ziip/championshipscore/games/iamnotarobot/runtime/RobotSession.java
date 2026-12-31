package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.venue.TeamLaneVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkScene;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse.Room;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt;
import ink.ziip.championshipscore.games.iamnotarobot.model.JointDeck;
import ink.ziip.championshipscore.games.iamnotarobot.model.JointRigState.Phase;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderAssignment;
import ink.ziip.championshipscore.games.iamnotarobot.model.SliderDeck;
import ink.ziip.championshipscore.games.iamnotarobot.model.VerificationRun;
import ink.ziip.championshipscore.games.iamnotarobot.model.WarehouseCode;
import ink.ziip.championshipscore.games.iamnotarobot.presentation.RobotSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryInteractEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

public final class RobotSession extends MultiTeamMatchSession<RobotConfig> {
    final VerificationCourse course;
    private RobotSliderControls sliderControls;

    private RobotSliderControls sliderControls() {
        if (sliderControls == null) sliderControls = new RobotSliderControls(this);
        return sliderControls;
    }

    final RobotSampling sampling = new RobotSampling(this);

    private static final String MESSAGE_PREFIX = "games.IAmNotARobot.";

    record Lane(
            Vector origin,
            ChampionshipTeam team,
            List<UUID> members,
            int[] slots,
            RobotProps props,
            Warehouse warehouse,
            long generation,
            SliderAudience audience,
            List<SliderStation> sliders,
            SliderAssignment assignment,
            VerificationRun run,
            JointRig joint,
            ParkButtons park) {
        int slotOf(UUID id) {
            int idx = members.indexOf(id);
            return idx >= 0 && idx < slots.length ? slots[idx] : -1;
        }

        int warehouseSlot(UUID id) {
            return warehouse.roles.slot(id, slotOf(id));
        }
    }

    static int[] assignedSlots(int memberCount) {
        return switch (memberCount) {
            case 1 -> new int[] {1};
            case 2 -> new int[] {0, 1};
            case 3 -> new int[] {0, 1, 2};
            case 4 -> new int[] {0, 1, 2, 3};
            default -> throw new IllegalArgumentException("Invalid lane size");
        };
    }

    private record DigAttempt(JointRig rig, long epoch, int x, int y, int z) {}

    private final Map<UUID, DigAttempt> digs = new HashMap<>();
    private final List<Lane> lanes = new ArrayList<>();
    final Map<UUID, Room> announcedRooms = new HashMap<>();
    final List<Integer> sliderTimes = new ArrayList<>();
    private final List<Long> jointTimes = new ArrayList<>();
    private final SliderMaps maps;
    private SliderMaps.Edition edition;
    private World editionWorld;
    private int startTick, remaining;

    @Override
    public Location spectatorSpawn() {
        return config.getSpectatorSpawnPoint();
    }

    @Override
    public int remainingSeconds() {
        return remaining;
    }

    /** Read-only destinations for the lanes actually assigned to this run. */
    public Map<Integer, Location> spectatorLaneLocations() {
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world == null) return Map.of();
        Map<Integer, Location> result = new java.util.LinkedHashMap<>();

        for (int i = 0; i < lanes.size(); i++) {
            result.put(assignedLanes.get(i), config.laneView(assignedLanes.get(i), world));
        }
        return result;
    }

    public Location entrySpawn(Player player) {
        if (config.getIntroductionSpawnPoint() != null) return null;
        Lane lane = lane(player.getUniqueId());
        if (lane == null) return null;
        int slot = lane.slotOf(player.getUniqueId());
        if (slot < 0) return null;
        return location(lane.origin, course.tracks().get(slot).checkpointSpawn(0));
    }

    private Location location(Vector delta, ConfiguredLocation point) {
        return point.toVector()
                .add(delta)
                .toLocation(Bukkit.getWorld(slot.getWorldName()), point.yaw(), point.pitch());
    }

    public void teleportToEntries() {
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) recovery.beforeStart(player);
        }
    }

    private List<Integer> assignedLanes = List.of();

    @Override
    protected TeamLaneVenue createVenue() {
        var layout = (TeamLaneVenue) slot.venue();
        var assignment = layout.assign(teams(), activeSubArenas, slot.hasCapacityOverride());
        assignedLanes = teams().stream().map(assignment::get).toList();
        return layout;
    }

    @Override
    public boolean inside(Location at) {
        return venue().contains(at, assignedLanes);
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> points = new ArrayList<>();
        World world = Bukkit.getWorld(slot.getWorldName());

        for (int lane : assignedLanes) {
            var bounds = config.laneBounds(lane);
            bounds.addChunkOrigins(world, bounds.minBlockY(), points);
        }
        return points;
    }

    private final Deque<Runnable> setup = new ArrayDeque<>();

    @Override
    public void prepareArena() {
        editionWorld = Objects.requireNonNull(Bukkit.getWorld(slot.getWorldName()));
        edition = maps.acquire(editionWorld);
        var deck = new SliderDeck(edition.seed);
        sliderTimes.clear();
        jointTimes.clear();
        var joints = new JointDeck(new Random().nextLong());
        var challenge = WarehouseCode.draw(new Random());
        long generation = slot.captureGameGeneration();
        setup.clear();
        var pick = new ItemStack(Material.IRON_PICKAXE);
        setup.add(() -> Warehouse.configurePick(pick, challenge));

        for (int i = 0; i < teams().size(); i++) {
            var team = teams().get(i);
            Vector origin = config.laneDelta(assignedLanes.get(i));
            World world = Objects.requireNonNull(Bukkit.getWorld(slot.getWorldName()));
            var sweep = new SliderAudience(world, origin, edition, course.slider());
            var props = new RobotProps();
            var stations =
                    course.slider().stations().stream()
                            .map(
                                    h ->
                                            new SliderStation(
                                                    plugin, world, origin, h, deck, maps, edition,
                                                    sweep, props))
                            .toList();
            List<UUID> laneMembers = team.getMembers().stream().filter(this::contains).toList();
            var lane =
                    new Lane(
                            origin,
                            team,
                            laneMembers,
                            assignedSlots(laneMembers.size()),
                            props,
                            new Warehouse(world, origin, course, challenge, props),
                            slot.captureGameGeneration(),
                            sweep,
                            stations,
                            new SliderAssignment(),
                            new VerificationRun(laneMembers.size(), config.games().iAmNotARobot()),
                            new JointRig(
                                    world,
                                    origin,
                                    course.joint(),
                                    joints,
                                    maps.jointWork,
                                    props,
                                    this::elapsed),
                            new ParkButtons(new ParkScene(world, origin), props));
            lanes.add(lane);
            lane.joint.bind(
                    () -> sampling.liveJoint(lane),
                    () -> lane.members.stream().anyMatch(this::activeInWorld),
                    p -> jointPlayer(lane, p),
                    () -> ejectJoint(lane),
                    message -> {
                        for (UUID id : lane.members) {
                            Player p = Bukkit.getPlayer(id);
                            if (p != null && jointPlayer(lane, p))
                                CoreMessages.sendActionBar(p, LegacyText.component(message));
                        }
                    },
                    pass -> jointPassed(lane, pass),
                    () -> {
                        if (sampling.liveJoint(lane) && lane.run.completeJoint(elapsed())) {
                            sampling.removeJointTools(lane);
                            opened(lane, Room.JOINT);
                        }
                    });
            lane.joint.prepare(() -> preparingJoint(lane));
            setup.add(() -> resetGates(lane));
            lane.warehouse.prepare(
                    setup, pick, Collections.frequency(assignedLanes, assignedLanes.get(i)) > 1);
        }
        if (!lanes.isEmpty()) setup.add(new ParkSetup());
        remaining = config.getTimer();
        queuePreparation(generation, setup, () -> true);
    }

    private final class ParkSetup implements Runnable {
        private final ParkSurvey survey =
                new ParkSurvey(course.park(), course.joint().exit(), lanes.getFirst().park.scene);
        private ButtonHunt hunt;

        @Override
        public void run() {
            if (hunt == null) {
                if (survey.scan())
                    hunt =
                            new ButtonHunt(
                                    survey,
                                    course.park().spawns(),
                                    new Random(),
                                    button ->
                                            lanes.stream()
                                                    .allMatch(l -> l.park.scene.supports(button)));
            } else {
                var draw = hunt.advance();
                if (draw != null) {
                    for (var lane : lanes) setup.addLast(() -> lane.park.prepare(draw));
                    return;
                }
            }
            setup.addLast(this);
        }
    }

    @Override
    public void prepareBout(int bout) {
        recovery.setMode(GameMode.ADVENTURE);
        var positions = new ArrayDeque<Runnable>();
        for (UUID id : participants()) {
            positions.add(
                    () -> {
                        var player = Bukkit.getPlayer(id);
                        if (player != null) restoreLane(player);
                    });
        }
        positions.add(
                () -> {
                    audience.preparation(text("start-preparation"));
                    startFinalCountdown(
                            5,
                            text("name", slot.getGameTypeEnum().toString()),
                            GameMessages.GAME_START_TITLE,
                            GameMessages.GAME_START_SUBTITLE,
                            this::begin);
                });
        // Manual starts can skip the introduction entirely.
        queuePreparation(
                slot.captureGameGeneration(),
                positions,
                () -> setup.isEmpty() && lanes.stream().allMatch(l -> l.joint.prepared()));
    }

    private void queuePreparation(long generation, Deque<Runnable> steps, BooleanSupplier ready) {
        BooleanSupplier current =
                () ->
                        generation == slot.captureGameGeneration()
                                && !slot.isDisposed()
                                && stage() == GameStageEnum.PREPARATION;
        maps.work.add(
                current,
                () -> {
                    if (!current.getAsBoolean()) return true;
                    if (!ready.getAsBoolean()) return false;
                    try {
                        steps.removeFirst().run();
                    } catch (RuntimeException failure) {
                        slot.failCurrentRun(failure);
                        return true;
                    }
                    return steps.isEmpty();
                },
                16,
                false);
    }

    private void begin() {
        for (var lane : lanes) startGate(lane, true);
        startTick = Bukkit.getCurrentTick();
        roundTasks()
                .repeat(
                        GameStageEnum.PROGRESS,
                        1L,
                        2L,
                        () -> {
                            int tick = elapsed();
                            if (expired(tick)) {
                                finishBout();
                                return;
                            }
                            maps.publishIfReady(edition);
                            int seconds = config.getTimer() - tick / 20;
                            if (seconds != remaining || tick < 3) {
                                remaining = seconds;
                                timerBar.show(
                                        text(
                                                "timer",
                                                ink.ziip.championshipscore.core.presentation.text
                                                        .CoreMessages.bossBarTime(remaining)),
                                        remaining,
                                        config.getTimer());
                            }
                            for (var lane : lanes) sampling.sample(lane, tick);
                            if (lanes.stream().allMatch(l -> l.run.finished())) finishBout();
                        });
    }

    int elapsed() {
        return Bukkit.getCurrentTick() - startTick;
    }

    private boolean expired(int tick) {
        return tick >= config.getTimer() * 20;
    }

    private boolean running() {
        return !slot.isDisposed() && stage() == GameStageEnum.PROGRESS;
    }

    Lane lane(UUID id) {
        for (var lane : lanes) if (lane.members.contains(id)) return lane;
        return null;
    }

    boolean admitted(Player p) {
        return slot.isCurrentParticipantConnection(slot.captureGameGeneration(), p)
                && isGameplayParticipant(p)
                && p.isOnline()
                && !p.isDead();
    }

    boolean inWorld(Player p) {
        return p.getWorld().getName().equals(slot.getWorldName());
    }

    List<UUID> requiredMembers(Lane lane) {
        return lane.members.stream()
                .filter(this::contains)
                .filter(id -> lane.run.room() != Room.SLIDER || activeInWorld(id))
                .filter(
                        id ->
                                !plugin.getGameManager()
                                        .getSpectatorManager()
                                        .isExcludedFromGameplay(id))
                .toList();
    }

    int required(Lane lane) {
        return requiredMembers(lane).size();
    }

    boolean isWarehouseBlock(Player p, Block block) {
        if (block == null) return false;
        Lane lane = lane(p.getUniqueId());
        if (lane == null || lane.run.room() != Room.WAREHOUSE) return false;
        Material type = block.getType();
        return type == Material.CHEST || type == Material.TRAPPED_CHEST || type == Material.BARREL;
    }

    boolean warehousePlayer(Lane lane, Player p) {
        return liveLane(lane)
                && lane.run.room() == Room.WAREHOUSE
                && lane.run.begun()
                && admitted(p)
                && inWorld(p);
    }

    Lane containerLane(Player player, Inventory inventory) {
        var own = lane(player.getUniqueId());
        if (own != null && own.warehouse.location(inventory) != null) return own;
        for (var other : lanes) if (other.warehouse.location(inventory) != null) return other;
        return null;
    }

    private boolean canUse(Lane lane, Player p, Location loc) {
        int slot = lane.warehouseSlot(p.getUniqueId());
        return slot >= 0 && warehousePlayer(lane, p) && lane.warehouse.canOpen(p, slot, loc);
    }

    boolean openWarehouse(Player p, Block b) {
        Lane lane = lane(p.getUniqueId());
        return b != null
                && lane != null
                && lane.warehouse.container(b.getLocation())
                && canUse(lane, p, b.getLocation());
    }

    void inventoryOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        Lane lane = containerLane(p, e.getInventory());
        if (lane != null && !canUse(lane, p, lane.warehouse.location(e.getInventory())))
            e.setCancelled(true);
    }

    void inventoryInteract(InventoryInteractEvent e) {
        Inventory inv = e.getInventory();
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Lane lane = containerLane(p, inv);
        if (lane == null) return;
        if (inv.getHolder() instanceof Chest || !canUse(lane, p, lane.warehouse.location(inv)))
            e.setCancelled(true);
        else lane.warehouse.inventoryChanged();
    }

    boolean canMine(Player p, Block b) {
        Lane lane = lane(p.getUniqueId());
        if (b == null
                || !warehousePlayer(lane, p)
                || b.getWorld() != p.getWorld()
                || p.getLocation().distanceSquared(b.getLocation().add(.5, .5, .5)) > 36)
            return false;
        int slot = lane.warehouseSlot(p.getUniqueId());
        return WarehouseRoom.miner(slot)
                && lane.warehouse.inRole(p, slot)
                && lane.warehouse.mineable(b) != null;
    }

    void breakBlock(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (slot.notAreaPlayer(p)) return;
        Block b = e.getBlock();
        DigAttempt attempt = digs.remove(p.getUniqueId());
        Lane lane = lane(p.getUniqueId());
        if (attempt != null
                && lane != null
                && attempt.rig() == lane.joint
                && attempt.epoch() == lane.joint.state.epoch()
                && attempt.x() == b.getX()
                && attempt.y() == b.getY()
                && attempt.z() == b.getZ()
                && canDigJoint(p, b)) {
            e.setDropItems(false);
            e.setExpToDrop(0);
            return;
        }
        e.setCancelled(true);
        if (canMine(p, b)) lane(p.getUniqueId()).warehouse.mine(p, b.getType());
    }

    private boolean preparingJoint(Lane lane) {
        return lane.generation == slot.captureGameGeneration()
                && lanes.contains(lane)
                && !slot.isDisposed()
                && lane.run.room().ordinal() < Room.JOINT.ordinal()
                && stage() != GameStageEnum.WAITING
                && stage() != GameStageEnum.END;
    }

    boolean liveLane(Lane lane) {
        return lane != null
                && running()
                && !expired(elapsed())
                && lane.generation == slot.captureGameGeneration()
                && lanes.contains(lane);
    }

    boolean jointPlayer(Lane lane, Player p) {
        return sampling.liveJoint(lane)
                && admitted(p)
                && inWorld(p)
                && lane.members.contains(p.getUniqueId());
    }

    boolean beginDigJoint(Player player, Block block) {
        digs.remove(player.getUniqueId());
        if (!canDigJoint(player, block)) return false;
        Lane lane = lane(player.getUniqueId());
        digs.put(
                player.getUniqueId(),
                new DigAttempt(
                        lane.joint,
                        lane.joint.state.epoch(),
                        block.getX(),
                        block.getY(),
                        block.getZ()));
        return true;
    }

    boolean canDigJoint(Player p, Block block) {
        Lane lane = lane(p.getUniqueId());
        return lane != null && jointPlayer(lane, p) && lane.joint.canDig(p, block);
    }

    boolean interactJoint(Player p, Block block, BlockFace face) {
        Lane lane = lane(p.getUniqueId());
        return lane != null
                && jointPlayer(lane, p)
                && (lane.joint.press(p, block, elapsed()) || lane.joint.fill(p, block, face));
    }

    boolean interactPark(Player player, Block block) {
        Lane lane = lane(player.getUniqueId());
        if (block == null
                || lane == null
                || lane.run.room() != Room.PARK
                || !lane.run.begun()
                || !liveLane(lane)
                || !admitted(player)
                || !inWorld(player)) return false;
        if (!lane.park.press(block, player, sampling.presentMembers(lane), elapsed())) return false;
        if (lane.park.complete() && lane.run.completePark(elapsed())) {
            removeSamples(lane);
            opened(lane, Room.PARK);
        }
        return true;
    }

    private void removeSamples(Lane lane) {
        for (UUID id : lane.members) {
            var player = Bukkit.getPlayer(id);
            if (player != null) lane.park.remove(player);
        }
    }

    private void ejectJoint(Lane lane) {
        if (!sampling.liveJoint(lane)) return;
        for (UUID id : lane.members) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && jointPlayer(lane, p)) ejectJointPlayer(lane, p);
        }
    }

    void ejectJointPlayer(Lane lane, Player p) {
        Phase phase = lane.joint.state.phase();
        if (!jointPlayer(lane, p) || (phase != Phase.CARVING && phase != Phase.TESTING)) return;
        var box = p.getBoundingBox();
        Vector o = lane.origin;
        if (course.joint().sweep().overlaps(box.shift(-o.getX(), -o.getY(), -o.getZ()))) {
            teleport(
                    p,
                    course.joint()
                            .ejectTarget(p.getX() - o.getX())
                            .add(o)
                            .toLocation(Bukkit.getWorld(slot.getWorldName())));
            CoreMessages.sendActionBar(p, LegacyText.component(text("joint-eject")));
        }
    }

    private void stripLane(Lane lane) {
        for (UUID id : lane.members) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) RobotProps.strip(player);
        }
    }

    void worldChanged(Player player) {
        digs.remove(player.getUniqueId());
        Lane lane = lane(player.getUniqueId());
        if (inWorld(player)) {
            if (lane == null) RobotProps.strip(player);
            else lane.props.stripForeign(player);
        } else if (lane != null) {
            lane.joint.operatorLeft(player.getUniqueId());
            sampling.leaveStations(lane, player);
            lane.joint.tools.remove(player);
            lane.park.remove(player);
            lane.warehouse.clearPlayer(player);
        }
    }

    private void jointPassed(Lane lane, JointRig.Pass pass) {
        int total = jointTimes.size();
        String rank =
                total == 0
                        ? text("joint-first")
                        : text(
                                "joint-percent",
                                100L
                                        * jointTimes.stream()
                                                .filter(t -> t > pass.duration())
                                                .count()
                                        / total);
        jointTimes.add(pass.duration());
        teamMessage(
                lane,
                text(
                        "joint-result",
                        pass.player(),
                        pass.round(),
                        String.format(Locale.ROOT, "%.1f", pass.duration() / 20.0),
                        rank));
    }

    boolean activeInWorld(UUID id) {
        Player p = Bukkit.getPlayer(id);
        return p != null && admitted(p) && inWorld(p);
    }

    void opened(Lane lane, Room cleared) {
        gate(lane, cleared, true);
        if (cleared == Room.SLIDER) retireSliders(lane);
        if (cleared == Room.JOINT) lane.joint.retire();
        if (cleared == Room.WAREHOUSE) {
            // Frames queue at the warehouse exit so the walls are ready when the team arrives.
            for (var station : lane.sliders)
                station.prebuild(() -> liveLane(lane) && lane.run.room() == Room.SLIDER);
        }
        roomCleared(lane, cleared);
    }

    void roomCleared(Lane lane, Room cleared) {
        long order = lanes.stream().filter(other -> other.run.time(cleared) != null).count();
        var pill =
                CoreMessages.pill(
                        "games.IAmNotARobot.room-cleared",
                        Map.of("room", cleared.ordinal(), "order", order));
        forTeam(
                lane.team,
                player -> {
                    CoreMessages.pushToast(player, "room", pill);
                    player.playSound(
                            player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .26f, 1.12f);
                    UUID id = player.getUniqueId();
                    roundTasks()
                            .later(
                                    GameStageEnum.PROGRESS,
                                    3,
                                    () -> {
                                        if (Bukkit.getPlayer(id) == player
                                                && (isGameplayParticipant(id)
                                                        || slot.isManagedSpectator(player)))
                                            player.playSound(
                                                    player.getLocation(),
                                                    Sound.BLOCK_NOTE_BLOCK_CHIME,
                                                    .26f,
                                                    1.3f);
                                    });
                });
    }

    private void announceRoom(Player player, Room room) {
        if (room != Room.ENTRY
                && room != Room.PARK
                && room != Room.SLIDER
                && announcedRooms.put(player.getUniqueId(), room) != room)
            CoreMessages.sendActionBar(player, text(key(room)));
    }

    static String seconds(int ticks) {
        return String.format(Locale.ROOT, "%.2f", ticks / 20.0);
    }

    void teamMessage(Lane lane, String message) {
        for (UUID id : lane.members) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && contains(id)) p.sendMessage(LegacyText.component(message));
        }
    }

    void jointChunkUnloading(Chunk chunk) {
        if (!chunk.getWorld().getName().equals(slot.getWorldName())) return;
        for (Lane lane : lanes) {
            if (!sampling.liveJoint(lane)) continue;
            if (course.joint().chunkInBounds(chunk.getX(), chunk.getZ(), lane.origin))
                lane.joint.suspend();
        }
    }

    void forgetMaps(Player viewer) {
        maps.forget(viewer);
        Lane lane = lane(viewer.getUniqueId());
        if (lane != null && !inWorld(viewer)) {
            lane.joint.tools.remove(viewer);
            lane.park.remove(viewer);
        }
    }

    /**
     * A cleared hall is never used again by this team: drop its map frames, pieces and labels now
     * instead of tracking and healing them until the match ends.
     */
    private void retireSliders(Lane lane) {
        lane.audience.retire();
        for (var station : lane.sliders) station.reset();
    }

    private void resetLaneBlocks(Lane lane) {
        retireSliders(lane);
        resetGates(lane);
    }

    private void resetGates(Lane lane) {
        startGate(lane, false);
        for (Room room : List.of(Room.ENTRY, Room.WAREHOUSE, Room.SLIDER, Room.JOINT, Room.PARK))
            gate(lane, room, false);
    }

    private void startGate(Lane lane, boolean open) {
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world != null) course.setStartGate(world, lane.origin, open);
    }

    void releaseHandle(Player p) {
        sliderControls().releaseHandle(p);
    }

    void gate(Lane lane, Room room, boolean open) {
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world == null) return;
        course.setGate(world, lane.origin, room, open);
    }

    public boolean hasLane(UUID id) {
        return lane(id) != null;
    }

    public String roomName(UUID id) {
        var lane = lane(id);
        return lane == null
                ? "—"
                : LegacyText.plainText(text(lane.run.finished() ? "done" : key(lane.run.room())));
    }

    static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static String text(String key, Object... args) {
        return MessageConfig.codeText(MESSAGE_PREFIX + key, args);
    }

    static void tell(Player p, String key, Object... args) {
        p.sendMessage(LegacyText.component(text(key, args)));
    }

    private void restoreEntryPosition(Player player, Lane lane, int slot) {
        EntryTrack track = course.tracks().get(slot);
        teleport(
                player,
                location(
                        lane.origin,
                        lane.run.arrived(slot)
                                ? track.finishSpawn()
                                : track.checkpointSpawn(lane.run.checkpoint(slot))));
    }

    void resetToCheckpoint(Player player, Lane lane, int slot) {
        restoreEntryPosition(player, lane, slot);
        player.playSound(
                player.getLocation(),
                Sound.BLOCK_NOTE_BLOCK_BASS,
                SoundCategory.PLAYERS,
                0.55f,
                0.9f);
    }

    void restoreLane(Player p) {
        var lane = lane(p.getUniqueId());
        if (lane == null || !admitted(p)) return;
        sampling.leaveStations(lane, p);
        lane.joint.tools.remove(p);
        lane.park.remove(p);
        p.setGameMode(GameMode.ADVENTURE);
        int slot = lane.slotOf(p.getUniqueId());
        if (slot < 0) return;
        Room room = lane.run.room();
        if (room == Room.ENTRY) {
            restoreEntryPosition(p, lane, slot);
        } else {
            if (room != Room.WAREHOUSE) lane.warehouse.clearPlayer(p);
            ConfiguredLocation spawn =
                    lane.run.finished()
                            ? course.sprint().finishSpawns().get(slot)
                            : course.restoreSpawn(
                                    room,
                                    room == Room.WAREHOUSE
                                            ? lane.warehouseSlot(p.getUniqueId())
                                            : slot);
            teleport(p, location(lane.origin, spawn));
            if (room == Room.WAREHOUSE) {
                lane.run.enterPuzzleRooms(slot);
                sampling.equipMiner(lane, p, lane.warehouseSlot(p.getUniqueId()));
                if (lane.run.begun()) sampling.sendUnoccupiedConsoleClues(lane, List.of(p));
            } else if (jointPlayer(lane, p)) lane.joint.tools.give(p);
            else if (room == Room.PARK && lane.run.begun() && liveLane(lane)) lane.park.welcome(p);
        }
        if (lane.run.finished()) tell(p, "done");
        else if (room == Room.ENTRY && lane.run.arrived(slot)) tell(p, "wait-entry");
        else announceRoom(p, room);
    }

    private void teleport(Player player, Location destination) {
        player.teleport(destination);
        plugin.getMovementAuthority().setVelocity(player, new Vector(0, 0, 0), 5);
        player.setFallDistance(0);
    }

    @Override
    public void handlePlayerJoin(Player p) {
        Lane lane = lane(p.getUniqueId());
        if (lane == null) RobotProps.strip(p);
        else lane.props.stripForeign(p);
        if (slot.isManagedSpectator(p)) {
            slot.handleSpectatorJoin(p);
            return;
        }
        slot.scheduleGameplayAction(p, () -> restoreLane(p), 1L);
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        var p = event.getPlayer();
        var lane = lane(p.getUniqueId());
        var current = Bukkit.getPlayer(p.getUniqueId());
        if (current != null && current != p) return;
        announcedRooms.remove(p.getUniqueId(), Room.SLIDER);
        digs.remove(p.getUniqueId());
        if (lane != null) {
            sampling.leaveStations(lane, p);
            lane.joint.tools.remove(p);
            lane.park.remove(p);
            lane.warehouse.clearPlayer(p);
            lane.joint.operatorLeft(p.getUniqueId());
            if (lane.run.room() == Room.JOINT
                    && lane.members.stream()
                            .filter(id -> !id.equals(p.getUniqueId()))
                            .noneMatch(this::activeInWorld)) {
                lane.joint.suspend();
                sampling.removeJointTools(lane);
            }
        }
        timerBar.remove(p);
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        var p = event.getEntity();
        event.getDrops().removeIf(RobotProps::prop);
        if (!isGameplayParticipant(p)) return;
        var lane = lane(p.getUniqueId());
        if (Bukkit.getPlayer(p.getUniqueId()) != p) return;
        digs.remove(p.getUniqueId());
        if (lane != null) {
            lane.joint.operatorLeft(p.getUniqueId());
            lane.props.died(p, event.getDrops(), event.getKeepInventory());
            sampling.leaveStations(lane, p);
        }
        slot.scheduleParticipantRespawn(
                p,
                () -> {
                    if (isGameplayParticipant(p) && !recovery.beforeStart(p)) restoreLane(p);
                });
    }

    @Override
    public Optional<Map<UUID, Double>> provisionalScores() {
        if (stage() != GameStageEnum.PROGRESS) return Optional.empty();
        Map<UUID, Double> scores = new HashMap<>();
        distributeScores(scores::put, (lane, points) -> {});
        return Optional.of(scores);
    }

    private void distributeScores(
            java.util.function.BiConsumer<UUID, Double> credit,
            java.util.function.BiConsumer<Lane, Integer> totals) {
        var field = lanes.stream().map(Lane::run).toList();
        for (var lane : lanes) {
            int points = lane.run.points(field);
            if (points > 0)
                for (var id : lane.members)
                    credit.accept(id, (double) points / lane.members.size());
            totals.accept(lane, points);
        }
    }

    @Override
    protected void beforeSettlement() {
        digs.clear();

        maps.release(edition, editionWorld);
        editionWorld = null;
        edition = null;

        distributeScores(this::addPlayerPoints, settledScores::put);
    }

    @Override
    public void onSettlementStarted() {
        for (var lane : lanes) {
            retireSliders(lane);
            lane.park.reset();
            removeSamples(lane);
            lane.joint.interrupt();
            sampling.removeJointTools(lane);
            lane.warehouse.finish(lane.members);
            stripLane(lane);
        }
        super.onSettlementStarted();
    }

    @Override
    protected void publishResult() {
        settledScores.forEach((lane, points) -> teamMessage(lane, text("result", points)));
        audience.end(text("end"), text("end-hint"));
        audience.message(slot.getTeamPointsRank());
    }

    @Override
    public void resetArena() {
        setup.clear();
        digs.clear();
        maps.release(edition, editionWorld);
        editionWorld = null;
        edition = null;
        for (var lane : lanes) {
            lane.park.reset();
            removeSamples(lane);
            lane.joint.interrupt();
            sampling.removeJointTools(lane);
            lane.warehouse.reset(lane.members);
            stripLane(lane);
            resetLaneBlocks(lane);
        }
        lanes.clear();
        sliderTimes.clear();
        jointTimes.clear();
        announcedRooms.clear();
        remaining = 0;
    }

    @Override
    protected void onClose() {
        resetArena();
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        return spectatorLaneLocations();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        RobotSidebar.contribute(this, sidebar);
    }

    private final RobotEvents bindings = new RobotEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    private final Map<Lane, Integer> settledScores = new LinkedHashMap<>();

    public RobotSession(SessionContext<RobotConfig> request, SliderMaps maps) {
        super(request);
        this.maps = maps;
        this.course = config.getCourse();
    }
}
