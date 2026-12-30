package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.venue.TeamLaneVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.JointPlaza;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SprintStadium;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse.Room;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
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
    private RobotSliderControls sliderControls;

    private RobotSliderControls sliderControls() {
        if (sliderControls == null) sliderControls = new RobotSliderControls(this);
        return sliderControls;
    }

    final RobotSampling sampling = new RobotSampling(this);

    private static final String MESSAGE_PREFIX = "games.IAmNotARobot.";

    record Lane(
            Vector origin,
            Vector entryOrigin,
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
            JointRig joint) {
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
        Location configured = config.getSpectatorSpawnPoint();
        if (configured != null && configured.isWorldLoaded()) return configured;
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world == null) return null;
        return laneView(
                world,
                lanes.isEmpty() ? VerificationCourse.GRID.origin(0) : lanes.getFirst().origin);
    }

    private static Location laneView(World world, Vector origin) {
        return origin.clone()
                .add(new Vector(9.5, VerificationCourse.HEIGHT, 5.5))
                .toLocation(world);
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
            result.put(assignedLanes.get(i), laneView(world, lanes.get(i).origin));
        }
        return result;
    }

    public Location entrySpawn(Player player) {
        if (config.getIntroductionSpawnPoint() != null) return null;
        Lane lane = lane(player.getUniqueId());
        if (lane == null) return null;
        int slot = lane.slotOf(player.getUniqueId());
        if (slot < 0) return null;
        return lane.entryOrigin
                .clone()
                .add(EntryTrack.forSlot(slot).checkpointSpawn(0))
                .toLocation(Bukkit.getWorld(this.slot.getWorldName()));
    }

    public void teleportToEntries() {
        // The external viewer anchor is up in the air. Give every competitor the safe starting
        // position of their own lane while the rules are shown, not a fall from that anchor.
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

        for (int team = 0; team < teams().size(); team++) {
            int index = assignedLanes.get(team);
            // Preload the standalone Stage 0 city block (lanes + flanking streets/buildings) and
            // the warehouse and downstream puzzle rooms.
            Vector entryOrigin = EntryTrack.origin(index);
            for (int x = EntryTrack.MIN_X; x < EntryTrack.MIN_X + EntryTrack.WIDTH; x += 16) {
                for (int z = EntryTrack.MIN_Z; z < 0; z += 16)
                    points.add(entryOrigin.clone().add(new Vector(x, 1, z)).toLocation(world));
                points.add(entryOrigin.clone().add(new Vector(x, 1, -5)).toLocation(world));
            }
            points.add(
                    entryOrigin
                            .clone()
                            .add(new Vector(EntryTrack.MIN_X + EntryTrack.WIDTH - 1, 1, -60))
                            .toLocation(world));
            Vector origin = VerificationCourse.GRID.origin(index);
            for (Vector offset : JointPlaza.preloadPoints())
                points.add(origin.clone().add(offset).toLocation(world));
            for (Vector offset : SprintStadium.preloadPoints())
                points.add(origin.clone().add(offset).toLocation(world));
            for (int cx = (SliderHall.MIN_X >> 4);
                    cx <= ((SliderHall.MIN_X + SliderHall.WIDTH - 1) >> 4);
                    cx++)
                for (int cz = SliderHall.MIN_Z >> 4; cz <= SliderHall.END_Z >> 4; cz++)
                    points.add(
                            origin.clone().add(new Vector(cx * 16, 1, cz * 16)).toLocation(world));
            for (int x = WarehouseRoom.STRUCT_MIN_X;
                    x < WarehouseRoom.STRUCT_MIN_X + WarehouseRoom.STRUCT_WIDTH;
                    x += 16)
                for (int z : List.of(WarehouseRoom.MIN_Z, WarehouseRoom.END_Z))
                    points.add(origin.clone().add(new Vector(x, 1, z)).toLocation(world));
            points.add(
                    origin.clone()
                            .add(
                                    new Vector(
                                            WarehouseRoom.STRUCT_MIN_X
                                                    + WarehouseRoom.STRUCT_WIDTH
                                                    - 1,
                                            1,
                                            WarehouseRoom.END_Z))
                            .toLocation(world));
            for (int x :
                    List.of(
                            WarehouseRoom.MIN_X,
                            1,
                            VerificationCourse.WIDTH - 2,
                            WarehouseRoom.MAX_X))
                for (int z = WarehouseRoom.MIN_Z; z < VerificationCourse.LENGTH + 15; z += 16)
                    points.add(
                            origin.clone()
                                    .add(
                                            new Vector(
                                                    x,
                                                    1,
                                                    Math.min(z, VerificationCourse.LENGTH - 1)))
                                    .toLocation(world));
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
            Vector origin = VerificationCourse.GRID.origin(assignedLanes.get(i));
            World world = Objects.requireNonNull(Bukkit.getWorld(slot.getWorldName()));
            var sweep = new SliderAudience(world, origin, edition);
            var props = new RobotProps();
            var stations =
                    Arrays.stream(SliderHall.values())
                            .map(
                                    h ->
                                            new SliderStation(
                                                    plugin, world, origin, h, deck, maps, edition,
                                                    sweep, props))
                            .toList();
            List<UUID> laneMembers = team.getMembers().stream().filter(this::contains).toList();
            var lane =
                    new Lane(
                            VerificationCourse.GRID.origin(assignedLanes.get(i)),
                            EntryTrack.origin(assignedLanes.get(i)),
                            team,
                            laneMembers,
                            assignedSlots(laneMembers.size()),
                            props,
                            new Warehouse(
                                    Objects.requireNonNull(Bukkit.getWorld(slot.getWorldName())),
                                    VerificationCourse.GRID.origin(assignedLanes.get(i)),
                                    challenge,
                                    props),
                            slot.captureGameGeneration(),
                            sweep,
                            stations,
                            new SliderAssignment(),
                            new VerificationRun(laneMembers.size(), config.games().iAmNotARobot()),
                            new JointRig(
                                    world, origin, joints, maps.jointWork, props, this::elapsed));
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
        remaining = config.getTimer();
        queuePreparation(generation, setup, () -> true);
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
        if (JointPlaza.intersectsSweep(
                box.getMinX() - o.getX(),
                box.getMinY() - o.getY(),
                box.getMinZ() - o.getZ(),
                box.getMaxX() - o.getX(),
                box.getMaxY() - o.getY(),
                box.getMaxZ() - o.getZ())) {
            teleportRelative(p, o, JointPlaza.ejectTarget(p.getX() - o.getX()));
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
        if (cleared == Room.SLIDER) retireSliderHall(lane);
        if (cleared == Room.JOINT) lane.joint.retire();
        if (cleared == Room.WAREHOUSE) {
            // Frames queue at the warehouse exit so the walls are ready when the team arrives.
            // Waiting for hall entry left them blank for 1.4-2.1 s in the 8-lane iso test.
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
            int x = chunk.getX() - (lane.origin.getBlockX() >> 4);
            int z = chunk.getZ() - (lane.origin.getBlockZ() >> 4);
            if (JointPlaza.chunkInBounds(x, z)) lane.joint.suspend();
        }
    }

    void forgetMaps(Player viewer) {
        maps.forget(viewer);
        Lane lane = lane(viewer.getUniqueId());
        if (lane != null && !inWorld(viewer)) lane.joint.tools.remove(viewer);
    }

    /**
     * A cleared hall is never used again by this team: drop its map frames, pieces and labels now
     * instead of tracking and healing them until the match ends.
     */
    private void retireSliderHall(Lane lane) {
        lane.audience.retire();
        for (var station : lane.sliders) station.reset();
    }

    private void resetLaneBlocks(Lane lane) {
        retireSliderHall(lane);
        resetGates(lane);
    }

    private void resetGates(Lane lane) {
        startGate(lane, false);
        for (Room room : List.of(Room.ENTRY, Room.WAREHOUSE, Room.SLIDER, Room.JOINT))
            gate(lane, room, false);
    }

    private void startGate(Lane lane, boolean open) {
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world != null) EntryTrack.setStartGate(world, lane.entryOrigin, open);
    }

    void releaseHandle(Player p) {
        sliderControls().releaseHandle(p);
    }

    void gate(Lane lane, Room room, boolean open) {
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world == null) return;
        VerificationCourse.setGate(world, lane.origin, room, open);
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
        EntryTrack track = EntryTrack.forSlot(slot);
        teleportRelative(
                player,
                lane.entryOrigin,
                lane.run.arrived(slot)
                        ? track.finishSpawn()
                        : track.checkpointSpawn(lane.run.checkpoint(slot)));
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
        p.setGameMode(GameMode.ADVENTURE);
        int slot = lane.slotOf(p.getUniqueId());
        if (slot < 0) return;
        Room room = lane.run.room();
        if (room == Room.ENTRY) {
            restoreEntryPosition(p, lane, slot);
        } else {
            if (room != Room.WAREHOUSE) lane.warehouse.clearPlayer(p);
            Vector spawn =
                    lane.run.finished()
                            ? new Vector(7.5 + slot, 1, VerificationCourse.FINISH + 3.5)
                            : room.restoreSpawn(
                                    room == Room.WAREHOUSE
                                            ? lane.warehouseSlot(p.getUniqueId())
                                            : slot);
            teleportRelative(p, lane.origin, spawn);
            if (room == Room.WAREHOUSE) {
                lane.run.enterPuzzleRooms(slot);
                sampling.equipMiner(lane, p, lane.warehouseSlot(p.getUniqueId()));
                if (lane.run.begun()) sampling.sendUnoccupiedConsoleClues(lane, List.of(p));
            } else if (jointPlayer(lane, p)) lane.joint.tools.give(p);
        }
        if (lane.run.finished()) tell(p, "done");
        else if (room == Room.ENTRY && lane.run.arrived(slot)) tell(p, "wait-entry");
        else announceRoom(p, room);
    }

    private void teleportRelative(Player player, Vector origin, Vector offset) {
        player.teleport(
                origin.clone().add(offset).toLocation(Bukkit.getWorld(slot.getWorldName())));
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
            retireSliderHall(lane);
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
    }
}
