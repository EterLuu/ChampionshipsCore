package ink.ziip.championshipscore.integration;

import com.google.gson.Gson;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;

/** Standalone test plugin. Never included in the Core artifact. */
public final class SuiteObserver extends JavaPlugin implements Listener {
    private ChampionshipsCore core;
    private final Gson gson = new Gson();
    private final Map<String, Integer> counts = new TreeMap<>();
    private final Set<UUID> watched = new HashSet<>();
    private HappyGhast ghast;
    private Mob mob;
    private Location origin;
    private double travel;
    private Player external, internal, shooter, victim;
    private int remaining;
    private final List<org.bukkit.block.Block> platform = new ArrayList<>();
    private Location platformStart;
    private int age;
    private Location shooterHome, victimHome;
    private Player pilot;

    private boolean permanentlyInvulnerable(Player p) {
        try {
            var handle = p.getClass().getMethod("getHandle").invoke(p);
            return (boolean)
                    handle.getClass().getMethod("isPermanentlyInvulnerable").invoke(handle);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Paper permanent invulnerability flag unavailable", e);
        }
    }

    private void clearPlatform() {
        for (var b : platform) if (b.getType() == Material.GLASS) b.setType(Material.AIR, false);
        platform.clear();
        platformStart = null;
    }

    @Override
    public void onEnable() {
        if (!Boolean.getBoolean("cc.test.suite"))
            throw new IllegalStateException("Isolated tests only");
        core = JavaPlugin.getPlugin(ChampionshipsCore.class);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
    }

    private void count(String key) {
        counts.merge(key, 1, Integer::sum);
    }

    private ActorPresence actor(Player p) {
        return core.getGameManager().presence().presenceOf(p.getUniqueId());
    }

    private boolean leased(Player p) {
        return p != null && core.getTestSessionManager().hasTestLease(p.getName());
    }

    private boolean spectator(Entity e) {
        return e instanceof Player p && actor(p).spectating();
    }

    private Player bot(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (!leased(p)) throw new IllegalArgumentException("Expected online leased bot " + name);
        return p;
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!leased(p)) continue;
            var a = actor(p);
            if (a.spectating()) {
                if (a.external() || a.competitor()) watched.add(p.getUniqueId());
                count(
                        a.role()
                                + "."
                                + (a.held()
                                        ? "HELD_INTERMISSION"
                                        : a.area().getGameStageEnum().name()));
                if (p.getGameMode() != GameMode.SPECTATOR) count("wrongMode");
            } else if (a.role() == ActorPresence.Role.LOBBY_IDLE
                    && watched.contains(p.getUniqueId())) {
                count("returnedTicks");
                if (p.isInvulnerable()) count("genericProtection");

                if (p.getGameMode() != GameMode.ADVENTURE
                        || p.getAllowFlight()
                        || p.isFlying()
                        || !p.isCollidable()
                        || permanentlyInvulnerable(p)
                        || !p.getWorld().getName().equals("world")) {
                    count("dirtyLobby");
                    if (counts.get("dirtyLobby") <= 12)
                        getLogger().warning(p.getName() + " " + gson.toJson(state(p)));
                }
            }
        }
        if (remaining <= 0) return;
        remaining--;
        age++;
        if (!external.isOnline()
                || !internal.isOnline()
                || !actor(external).external()
                || actor(internal).role() != ActorPresence.Role.COMPETITOR_SPECTATING) {
            count("lostPair");
            cleanup();
            return;
        }
        if (ghast != null && ghast.isValid()) {
            Location back = ghast.getLocation();
            travel = Math.max(travel, back.distance(origin));
            back.setY(ghast.getBoundingBox().getMaxY() + .05);
            if (external.teleport(back) && internal.teleport(back)) count("backTicks");
            if (ghast.getPassengers().contains(pilot)) count("ridden");
            if (remaining == 0) {
                var session = actor(shooter).area().activeSession();
                try {
                    var field = session.getClass().getDeclaredField("mounts");
                    field.setAccessible(true);
                    var mounts = field.get(session);
                    var credits = mounts.getClass().getDeclaredField("happyGhastKillCredits");
                    credits.setAccessible(true);
                    ghast.damage(1000, victim);
                    if (ghast.isDead()) count("mountKilled");
                    var map = (Map<?, ?>) credits.get(mounts);
                    if (map.containsKey(internal.getUniqueId())
                            || map.containsKey(external.getUniqueId())) count("viewerCredit");
                    if (map.containsKey(pilot.getUniqueId())) count("pilotCredit");
                } catch (ReflectiveOperationException e) {
                    count("creditUnavailable");
                }
            }
            if (ghast.getPassengers().stream().anyMatch(this::spectator)) count("passenger");
            try {
                var handle = ghast.getClass().getMethod("getHandle").invoke(ghast);
                if (Boolean.TRUE.equals(
                        handle.getClass().getMethod("isOnStillTimeout").invoke(handle)))
                    count("still");
            } catch (ReflectiveOperationException failure) {
                count("unknownStill");
            }
        }
        if (mob != null && mob.isValid()) {
            if (age == 31 && platformStart != null) shooter.teleport(platformStart);
            var front = mob.getLocation();
            front.setPitch(0);
            front.add(front.getDirection().multiply(1.5));
            if (external.teleport(front) && internal.teleport(front)) count("mobTicks");
            // A perched dragon uses a phase-specific nearest-player scan, not Mob#getTarget.
            if (mob instanceof EnderDragon dragon) {
                var phase = dragon.getPhase();
                if (age <= 30 && phase != EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET)
                    count("prematureAttack");
                if (phase == EnderDragon.Phase.ROAR_BEFORE_ATTACK && age > 30) {
                    if (shooter.getGameMode() == GameMode.SURVIVAL
                            && shooter.getLocation().distanceSquared(origin) < 100
                            && dragon.getWorld().getPlayers().stream()
                                    .noneMatch(
                                            p ->
                                                    p != shooter
                                                            && !spectator(p)
                                                            && p.getLocation()
                                                                            .distanceSquared(origin)
                                                                    <= 400))
                        count("dragonAcquired");
                }
            }
            if (spectator(mob.getTarget())) count("aggro");
            if (mob.getTarget() == shooter) count("pursuit");
            if (age <= 30 && mob.getTarget() == null) count("alone");
            if (mob.getTarget() != null && mob.getTarget() != shooter) count("otherTarget");
            travel = Math.max(travel, mob.getLocation().distance(origin));
        }
        if (remaining == 0) cleanup();
    }

    @Override
    public void onDisable() {
        cleanup();
        clearPlatform();
    }

    private void cleanup() {
        if (ghast != null && pilot != null && ghast.getPassengers().contains(pilot))
            ghast.removePassenger(pilot);
        pilot = null;
        if (mob != null) mob.remove();
        mob = null;
        ghast = null;
        remaining = 0;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void target(EntityTargetEvent e) {
        if (e.getEntity() == mob && spectator(e.getTarget())) count("targetEvent");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void hit(ProjectileHitEvent e) {
        if (e.getEntity().getShooter() != shooter || shooter == null) return;
        if (spectator(e.getHitEntity())) count("blocked");
        if (e.getHitEntity() == victim) count(e.getEntityType().name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent e) {
        if (spectator(e.getEntity()) || spectator(e.getDamager())) count("spectatorDamage");
        if (e.getEntity() == victim && e.getFinalDamage() > 0) {
            if (e.getDamager() == shooter) {
                count("melee");
                counts.put("meleeMilliDamage", (int) Math.round(1000 * e.getFinalDamage()));
            }
            if (e.getDamager() instanceof Arrow arrow && arrow.getShooter() == shooter) {
                count("arrowDamage");
                counts.put("arrowMilliDamage", (int) Math.round(1000 * e.getFinalDamage()));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void broken(BlockBreakEvent e) {
        if (spectator(e.getPlayer())) count("spectatorBlock");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(BlockPlaceEvent e) {
        if (spectator(e.getPlayer())) count("spectatorBlock");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && spectator(p))
            count("spectatorLaunch");
    }

    private Map<String, Object> state(Player p) {
        var a = actor(p);
        var s = a.area();
        var l = p.getLocation();
        var data = new LinkedHashMap<String, Object>();
        data.put("id", p.getEntityId());
        data.put("role", a.role());
        data.put("held", a.held());
        data.put("mode", p.getGameMode());
        data.put("world", p.getWorld().getName());
        data.put("xyz", new double[] {l.getX(), l.getY(), l.getZ()});
        data.put("menu", p.getOpenInventory().getTopInventory().getType().name());
        data.put("slot", p.getInventory().getHeldItemSlot());
        data.put("hp", p.getHealth());
        data.put("level", p.getLevel());
        data.put("permanent", permanentlyInvulnerable(p));
        data.put("flight", p.getAllowFlight());
        data.put("flying", p.isFlying());
        data.put("invulnerable", p.isInvulnerable());
        data.put("collidable", p.isCollidable());
        data.put("night", p.hasPotionEffect(PotionEffectType.NIGHT_VISION));
        data.put("speed", p.getFlySpeed());
        data.put(
                "kit",
                Arrays.stream(p.getInventory().getContents())
                        .map(i -> i == null ? "" : i.getType().name())
                        .toList());
        if (s != null) {
            if (a.external()) {
                var games = core.getGameManager();
                var routing = games.getSpectatorManager().routes();
                data.put(
                        "routes",
                        games.getSpectatableInstances().stream()
                                .filter(area -> routing.viewers(area).contains(p.getUniqueId()))
                                .map(area -> area.getCopyIndex() + 1)
                                .toList());
            }
            data.put("copy", s.getCopyIndex() + 1);
            data.put("stage", s.getGameStageEnum());
            data.put("map", s.getGameConfig().getAreaName());
            data.put("arena", s.getWorldName());
            data.put("points", s.getPlayerPointsSnapshot().getOrDefault(p.getUniqueId(), 0.0));
        }
        return data;
    }

    private Object probe(String[] args) {
        switch (args[0]) {
            case "reset" -> {
                cleanup();
                clearPlatform();
                counts.clear();
                watched.clear();
                travel = 0;
                return true;
            }
            case "counts" -> {
                return Map.of(
                        "tick",
                        Bukkit.getCurrentTick(),
                        "counts",
                        counts,
                        "distance",
                        travel,
                        "remaining",
                        remaining,
                        "round",
                        core.getRankManager().getRound());
            }
            case "strict" -> {
                return core.getConfigurationManager()
                        .getCCConfig()
                        .snapshot()
                        .gameplay()
                        .strictSpectatorRule();
            }
            case "state" -> {
                return state(bot(args[1]));
            }
            case "roster" -> {
                var result = new TreeMap<String, String>();
                for (Player p : Bukkit.getOnlinePlayers())
                    if (leased(p)) result.put(p.getName(), actor(p).role().name());
                return result;
            }
            case "topology" -> {
                var games = core.getGameManager();
                var area = actor(bot(args[1])).area();
                if (area == null) throw new IllegalStateException("Missing active venue");
                var copies =
                        games.getSpectatableInstances().stream()
                                .filter(s -> s.getGameTypeEnum() == area.getGameTypeEnum())
                                .filter(s -> !s.getParticipantUniqueIds().isEmpty())
                                .toList();
                return Map.of(
                        "active",
                        area.getSelectedArenaIndices(area.subArenaCount()),
                        "playable",
                        area.playableSubArenaIndices(),
                        "copies",
                        copies.stream().map(s -> s.getCopyIndex() + 1).toList(),
                        "seats",
                        copies.stream().mapToInt(s -> s.getParticipantUniqueIds().size()).sum());
            }
            case "near" -> {
                var p = bot(args[1]);
                var area = actor(p).area();
                if (area == null) return false;
                return area.getParticipantUniqueIds().stream()
                        .map(Bukkit::getPlayer)
                        .filter(Objects::nonNull)
                        .anyMatch(
                                other ->
                                        area.isGameplayParticipant(other)
                                                && other.getWorld() == p.getWorld()
                                                && other.getLocation()
                                                                .distanceSquared(p.getLocation())
                                                        < 16);
            }
            case "clean" -> {
                cleanup();
                clearPlatform();
                return true;
            }
            case "bingo-viewer" -> {
                var p = bot(args[1]);
                var area = actor(p).area();
                if (area == null
                        || area.getGameTypeEnum() != GameTypeEnum.Bingo
                        || !area.isGameplayParticipant(p))
                    throw new IllegalStateException("Local Bingo player required");
                core.getGameManager().getSpectatorManager().enterParticipantSpectator(p, area);
                return actor(p).spectating();
            }
            case "combat" -> {
                var target = bot(args[1]);
                var area = actor(target).area();
                if (area == null) throw new IllegalStateException("No active match");
                for (Player attacker : Bukkit.getOnlinePlayers()) {
                    if (!leased(attacker)
                            || actor(attacker).area() != area
                            || !area.isGameplayParticipant(attacker)
                            || Objects.equals(
                                    core.getTeamManager().getTeamByPlayer(attacker),
                                    core.getTeamManager().getTeamByPlayer(target))) continue;
                    double before =
                            area.getPlayerPointsSnapshot()
                                    .getOrDefault(attacker.getUniqueId(), 0.0);
                    switch (area.getGameTypeEnum()) {
                        case BattleBox -> {
                            double hp = target.getHealth();
                            target.damage(3, attacker);
                            if (target.getHealth() >= hp) continue;
                        }
                        case FrostbiteFrenzy -> {
                            var game = area.activeSession();
                            try {
                                var method =
                                        game.getClass()
                                                .getDeclaredMethod(
                                                        "freeze", UUID.class, Player.class);
                                method.setAccessible(true);
                                if (!(boolean) method.invoke(game, attacker.getUniqueId(), target))
                                    continue;
                            } catch (ReflectiveOperationException e) {
                                throw new IllegalStateException(e);
                            }
                        }
                        default -> throw new IllegalArgumentException("Unsupported combat fixture");
                    }
                    target.kickPlayer("combat disconnect");
                    return Map.of(
                            "attacker",
                            Integer.parseInt(attacker.getName().substring(7)),
                            "before",
                            before);
                }
                throw new IllegalStateException("No eligible opponent");
            }
            case "death" -> {
                bot(args[1]).setHealth(0);
                return true;
            }
            case "void" -> {
                var p = bot(args[1]);
                var l = p.getLocation();
                l.setY(-70);
                return p.teleport(l);
            }
        }
        if (args.length < 5) throw new IllegalArgumentException("Missing test seats");
        external = bot(args[1]);
        internal = bot(args[2]);
        shooter = bot(args[3]);
        victim = bot(args[4]);
        var a = actor(shooter);
        if (!actor(external).external()
                || actor(internal).role() != ActorPresence.Role.COMPETITOR_SPECTATING
                || a.role() != ActorPresence.Role.COMPETITOR_ALIVE
                || actor(victim).role() != a.role()
                || actor(external).area() != a.area()
                || actor(internal).area() != a.area()
                || actor(victim).area() != a.area()
                || Objects.equals(
                        core.getTeamManager().getTeamByPlayer(shooter),
                        core.getTeamManager().getTeamByPlayer(victim)))
            throw new IllegalStateException(
                    "Need two viewers and opposing competitors in one arena");
        cleanup();
        travel = 0;
        age = 0;
        Location l = shooter.getLocation();
        switch (args[0]) {
            case "platform" -> {
                if (!a.area().usesConsumableWorld()
                        && (a.area().getGameTypeEnum() != GameTypeEnum.Bingo
                                || !l.getWorld().getName().equals("bingo")))
                    throw new IllegalArgumentException("Consumable worlds only");

                platformStart =
                        a.area()
                                .getSpectatorSpawnLocation()
                                .clone()
                                .toBlockLocation()
                                .add(20.5, 23, 20.5);
                if (a.area().getGameTypeEnum() == GameTypeEnum.Bingo) {
                    platformStart = l.clone().toBlockLocation().add(0.5, 0, 0.5);
                    platformStart.setY(l.getWorld().getMaxHeight() - 18);
                }
                shooterHome = platformStart.clone().add(0, -29, 0);
                victimHome = shooterHome.clone().add(1, 0, 0);
                for (var home : List.of(shooterHome, victimHome)) {
                    var b = home.clone().add(0, -1, 0).getBlock();
                    if (!b.getType().isAir())
                        throw new IllegalStateException("Waiting spot occupied");
                    b.setType(Material.GLASS, false);
                    platform.add(b);
                }
                for (int x = -3; x <= 3; x++)
                    for (int z = -4; z <= 14; z++) {
                        var block = platformStart.clone().add(x, -1, z).getBlock();
                        if (!block.getType().isAir())
                            throw new IllegalStateException("Platform occupied");
                        block.setType(Material.GLASS, false);
                        platform.add(block);
                    }
                return shooter.teleport(platformStart);
            }
            case "back" -> {
                ghast =
                        l.getWorld().getEntitiesByClass(HappyGhast.class).stream()
                                .min(
                                        Comparator.comparingDouble(
                                                g ->
                                                        g.getLocation()
                                                                .distanceSquared(
                                                                        shooter.getLocation())))
                                .orElseThrow();
                origin = ghast.getLocation();
                pilot = bot(args[5]);
                if (actor(pilot).area() != a.area()
                        || !a.area().isGameplayParticipant(pilot)
                        || !ghast.addPassenger(pilot))
                    throw new IllegalStateException("Mount not available to team pilot");
                remaining = 120;
                return Map.of(
                        "id",
                        ghast.getEntityId(),
                        "position",
                        Map.of("x", origin.getX(), "y", origin.getY(), "z", origin.getZ()));
            }
            case "zombie", "stray", "blaze", "ender_dragon" -> {
                if (platformStart == null) throw new IllegalStateException("Platform missing");
                boolean dragonTrial = args[0].equals("ender_dragon");
                if (dragonTrial && !a.area().usesConsumableWorld())
                    throw new IllegalStateException("Dragon requires disposable world");
                origin = platformStart.clone().add(0, dragonTrial ? 3 : 0, 9);
                shooter.teleport(shooterHome);
                victim.teleport(victimHome);
                mob =
                        (Mob)
                                l.getWorld()
                                        .spawnEntity(
                                                origin,
                                                EntityType.valueOf(
                                                        args[0].toUpperCase(Locale.ROOT)));
                mob.setRemoveWhenFarAway(false);
                mob.setRotation(180, 0);
                mob.setVisualFire(false);
                if (mob instanceof EnderDragon dragon) {
                    dragon.setPhase(EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET);
                } else
                    mob.getEquipment()
                            .setHelmet(new org.bukkit.inventory.ItemStack(Material.IRON_HELMET));
                remaining = 120;
                return mob.getEntityId();
            }
            case "line" -> {
                if (platformStart != null) l = platformStart.clone();
                l.setYaw(0);
                if (platformStart == null) {
                    l = l.clone().add(2, 0, 0);
                    for (int z = 0; z <= 3; z++) {
                        var at = l.clone().add(0, 0, z);
                        if (!at.getBlock().isPassable() || !at.add(0, 1, 0).getBlock().isPassable())
                            throw new IllegalStateException("Obstructed shooting lane");
                    }
                }
                l.setPitch(6);
                return shooter.teleport(l)
                        && external.teleport(l.clone().add(0, 0, 1.95))
                        && internal.teleport(l.clone().add(0, 0, 1.95))
                        && victim.teleport(l.clone().add(0, 0, 2.45));
            }
            case "arrow" -> {
                shooter.launchProjectile(Arrow.class, new Vector(0, 0, 1.4));
                return true;
            }
            case "ender_pearl" -> {
                shooter.launchProjectile(EnderPearl.class, new Vector(0, 0, 1.4));
                return true;
            }
            case "snowball" -> {
                shooter.launchProjectile(Snowball.class, new Vector(0, 0, 1.4));
                return true;
            }
            default -> throw new IllegalArgumentException("Unknown scenario");
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof RemoteConsoleCommandSender
                || sender instanceof ConsoleCommandSender)) return false;
        try {
            sender.sendMessage(gson.toJson(probe(args)));
        } catch (RuntimeException e) {
            sender.sendMessage(gson.toJson(Map.of("error", e.toString())));
        }
        return true;
    }
}
