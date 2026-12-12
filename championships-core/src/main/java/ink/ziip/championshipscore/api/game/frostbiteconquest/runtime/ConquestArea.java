package ink.ziip.championshipscore.api.game.frostbiteconquest.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.event.SingleGameEndEvent;
import ink.ziip.championshipscore.api.game.arena.PlayerDecoy;
import ink.ziip.championshipscore.api.game.frostbite.mechanics.FrostbiteFrozenEquipment;
import ink.ziip.championshipscore.api.game.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.api.game.frostbiteconquest.mechanics.ConquestSupplies;
import ink.ziip.championshipscore.api.game.frostbiteconquest.mechanics.ConquestWorks;
import ink.ziip.championshipscore.api.game.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.api.game.frostbiteconquest.model.ConquestRound.State;
import ink.ziip.championshipscore.api.game.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.api.game.frostbiteconquest.presentation.ConquestFloorPlan;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.*;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.DurationText;

import org.bukkit.*;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

public final class ConquestArea extends BaseMultiTeamGameInstance {
    private ConquestWorks works;
    private ConquestRound round;
    private final ConquestFloorPlan floorPlan = new ConquestFloorPlan();
    private List<Location> supplyPads = List.of();
    private ConquestSupplies supplies;

    private record Decoy(Mannequin entity, UUID owner, int expires) {}

    private final Map<UUID, Decoy> decoys = new HashMap<>();
    private final Map<UUID, Integer> scoutUntil = new HashMap<>();
    private List<Location> spawns = List.of(), objectives = List.of();
    private List<ChampionshipTeam> teams = List.of();
    private List<List<UUID>> members = List.of();
    private final String[] pointLabels = new String[13];
    private Map<Integer, String> captureActions = Map.of();
    private List<String> rankingRows = List.of();
    private int tick;
    private double openingRadius;

    public int roundNumber() {
        return isFormalEventRun() ? Math.max(1, plugin.getScheduleManager().getConquestRound()) : 1;
    }

    private final Map<Integer, org.bukkit.entity.TextDisplay> markers = new HashMap<>();
    private BukkitTask clock;

    public ConquestArea(
            ChampionshipsCore plugin, ConquestConfig config, boolean draft, String name) {
        super(plugin, GameTypeEnum.FrostbiteConquest, new ConquestHandler(plugin), config);
        config.setAreaName(name);
        getGameHandler().setArea(this);
        if (draft) {
            getGameHandler().register();
            setGameStageEnum(GameStageEnum.WAITING);
        }
    }

    public void preloadMap() {
        loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    private boolean rosterFits(List<ChampionshipTeam> teams) {
        return teams != null
                && teams.size() >= 2
                && teams.size() <= 16
                && teams.stream().allMatch(t -> t != null && t.getMembers().size() <= 4);
    }

    @Override
    public boolean tryStartGame(List<ChampionshipTeam> teams) {
        return rosterFits(teams) && super.tryStartGame(teams);
    }

    @Override
    public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
        return rosterFits(teams)
                && players != null
                && teams.stream()
                        .noneMatch(team -> Collections.disjoint(team.getMembers(), players))
                && super.tryStartGame(teams, players);
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        var c = getGameConfig();
        spawns = new ArrayList<>(c.locations(c.getSpawnPoints(), 16));
        objectives = c.locations(c.getObjectives(), 13);
        var core = objectives.get(12);
        List<Location> all = new ArrayList<>(spawns);
        var bounds = ConquestFloorPlan.Bounds.from(c, core);
        openingRadius =
                Math.max(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ()) / 2.0;
        supplyPads = c.supplyLocations();
        all.addAll(supplyPads);
        all.addAll(objectives);
        all.add(getSpectatorSpawnLocation());
        ConquestFloorPlan.Bounds.from(c, core).addPreloadLocations(core.getWorld(), all);
        return all;
    }

    @Override
    public void startGamePreparation() {
        setGameStageEnum(GameStageEnum.PREPARATION);
        startGameIntroduction(this::prepare);
    }

    private void prepare() {
        teams =
                gameTeams.stream()
                        .sorted(Comparator.comparingInt(ChampionshipTeam::getId))
                        .toList();
        members =
                teams.stream()
                        .map(
                                t ->
                                        t.getMembers().stream()
                                                .filter(gamePlayers::contains)
                                                .sorted()
                                                .toList())
                        .toList();
        try {
            var teamIds = teams.stream().map(ChampionshipTeam::getId).toList();
            round = new ConquestRound(members, teamIds);
            updateRanking();
            supplies = new ConquestSupplies(plugin, supplyPads);
            var core = objectives.get(12);
            works = new ConquestWorks(core);
            works.closePit();
            floorPlan.prepare(core, ConquestFloorPlan.Bounds.from(getGameConfig(), core));
            tick = 0;
            resetPlayerHealthFoodEffectLevelInventory();
            changeGameModelForAllGamePlayers(GameMode.ADVENTURE);
            for (UUID id : gamePlayers) {
                Player p = Bukkit.getPlayer(id);
                round.connect(id, p != null, 0);
                if (p != null) spawn(p);
            }
            startFinalCountdown(
                    GameMessages.GAME_FROSTBITE_CONQUEST,
                    MessageConfig.codeText("conquest.start"),
                    MessageConfig.codeText("conquest.start-subtitle"),
                    () -> {
                        createMarkers();
                        var current = round;
                        clock =
                                scheduler.runTaskTimer(
                                        plugin,
                                        () -> {
                                            if (round == current && inProgress()) step();
                                        },
                                        1L,
                                        1L);
                    });
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Cannot prepare Frostbite Conquest", failure);
            abortAndReset();
        }
    }

    private void createMarkers() {
        for (int i = 0; i < objectives.size(); i++) {
            Location center =
                    objectives.get(i).clone().add(i == 12 ? 4 : 0, i == 12 ? 1.8 : 3.8, 0);
            org.bukkit.entity.TextDisplay label =
                    center.getWorld()
                            .spawn(
                                    center,
                                    org.bukkit.entity.TextDisplay.class,
                                    d -> {
                                        d.setPersistent(false);
                                        d.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
                                        d.setSeeThrough(false);
                                    });
            markers.put(i, label);
            if (round.open(i, tick)) works.showBeacon(i, objectives.get(i), null);
        }
    }

    private void equipment(Player p) {
        var team = teams.get(round.seat(p.getUniqueId()).team);
        p.getInventory().clear();
        p.getInventory().setHelmet(team.getHelmet());
        p.getInventory().setLeggings(team.getLeggings());
        p.getInventory().setHeldItemSlot(0);
        floorPlan.equip(p);
    }

    private void spawn(Player p) {
        plugin.getGameManager().getSpectatorManager().resumeParticipant(p, this);
        p.setGameMode(GameMode.ADVENTURE);
        if (!isGameplayParticipant(p)) return;
        var team = round.seat(p.getUniqueId()).team;
        Location dest = spawns.get(round.start(team));
        int member = members.get(team).indexOf(p.getUniqueId());
        Location pad = dest.clone().add(member % 2, 0, member / 2);
        if (!pad.getBlock().isPassable()
                || !pad.clone().add(0, 1, 0).getBlock().isPassable()
                || !pad.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) pad = dest;
        removeDecoys(d -> d.owner().equals(p.getUniqueId()));
        p.teleport(pad);
        p.setFallDistance(0);
        clearIce(p);
        clearSpeed(p);
        equipment(p);
        if (round.seat(p.getUniqueId()).returns() > 0)
            p.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.respawned")));
    }

    private boolean inProgress() {
        return round != null && getGameStageEnum() == GameStageEnum.PROGRESS;
    }

    boolean inventoryLocked(Player p) {
        return member(p) && isGameplayParticipant(p);
    }

    boolean member(Player p) {
        return round != null && !notAreaPlayer(p);
    }

    private boolean eligible(Player p) {
        return inProgress()
                && member(p)
                && isGameplayParticipant(p)
                && p.getWorld().getName().equals(getWorldName());
    }

    private boolean acting(Player p) {
        return eligible(p) && round.seat(p.getUniqueId()).canAct(tick);
    }

    void hit(Player from, Player to) {
        if (!acting(from) || !eligible(to) || from == to) return;
        if (team(from) == team(to)) {
            thaw(to);
            return;
        }
        if (!acting(to) || round.seat(to.getUniqueId()).heated(tick)) return;
        round.freeze(to.getUniqueId(), tick);
        if (supplies.kind(to.getInventory().getItem(0)) == ConquestSupply.EMBER) {
            round.rescue(to.getUniqueId(), tick);
            clearIce(to);
            equipment(to);
            iceEffect(to, Sound.BLOCK_AMETHYST_CLUSTER_PLACE);
            to.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.thawed")));
            return;
        }
        removeDecoys(d -> d.owner().equals(to.getUniqueId()));
        clearSpeed(to);
        FrostbiteFrozenEquipment.apply(to.getInventory());
        to.setVelocity(new org.bukkit.util.Vector());
        updateColdVisual(to, round.seat(to.getUniqueId()));
        to.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SLOWNESS,
                        ConquestRound.HYPOTHERMIA_TICKS,
                        255,
                        false,
                        false));
        to.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.WEAKNESS,
                        ConquestRound.HYPOTHERMIA_TICKS,
                        255,
                        false,
                        false));
        to.getWorld()
                .spawnParticle(
                        Particle.SNOWFLAKE,
                        to.getLocation().add(0, 1.5, 0),
                        50,
                        .25,
                        .45,
                        .25,
                        .08);
        iceEffect(to, Sound.BLOCK_AMETHYST_CLUSTER_BREAK);
        to.sendTitle(
                MessageConfig.codeText("conquest.frozen"),
                MessageConfig.codeText("conquest.rescue"),
                0,
                20,
                5);
    }

    private int team(Player p) {
        return round.seat(p.getUniqueId()).team;
    }

    private List<Player> participants() {
        return gamePlayers.stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(this::eligible)
                .toList();
    }

    private boolean thaw(Player p) {
        if (!eligible(p)) return false;
        boolean frozen = round.seat(p.getUniqueId()).state() == State.FROZEN;
        if (!round.rescue(p.getUniqueId(), tick)) return false;
        p.setFreezeTicks(0);
        if (frozen) {
            clearIce(p);
            equipment(p);
        }
        iceEffect(p, Sound.BLOCK_AMETHYST_CLUSTER_PLACE);
        p.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.thawed")));
        return true;
    }

    private void clearSpeed(Player p) {
        var speed = p.getPotionEffect(PotionEffectType.SPEED);
        if (speed != null && speed.getAmplifier() == 2 && speed.getDuration() <= 240)
            p.removePotionEffect(PotionEffectType.SPEED);
    }

    private void clearIce(Player p) {
        p.setFreezeTicks(0);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.WEAKNESS);
    }

    private void iceEffect(Player p, Sound sound) {
        Location location = p.getLocation().add(0, 1.3, 0);
        p.getWorld()
                .spawnParticle(
                        Particle.BLOCK,
                        location,
                        45,
                        .45,
                        .6,
                        .45,
                        .08,
                        Material.ICE.createBlockData());
        p.getWorld().playSound(location, sound, 1, 1);
    }

    void use(Player p) {
        if (!acting(p)) return;
        var supply = supplies.held(p);
        if (supply == null
                || supply == ConquestSupply.ICE_BOW
                || supply == ConquestSupply.HOT_SHOT
                || supply == ConquestSupply.EMBER) return;
        if (p.hasCooldown(supply.material)) return;
        boolean used =
                switch (supply) {
                    case ICE_BOW, HOT_SHOT, EMBER -> false;
                    case SPEED -> {
                        p.addPotionEffect(
                                new PotionEffect(PotionEffectType.SPEED, 240, 2, true, false));
                        yield true;
                    }
                    case WHOABALL -> {
                        var ball =
                                p.launchProjectile(
                                        org.bukkit.entity.Snowball.class,
                                        p.getEyeLocation().getDirection().multiply(1.4));
                        shots.put(ball.getUniqueId(), p.getUniqueId());
                        yield true;
                    }
                    case MYSTERY -> {
                        supplies.giveRandom(p, ConquestSupply.MYSTERY);
                        yield true;
                    }
                    case HOT_ROD -> {
                        round.warm(p.getUniqueId(), tick + 70);
                        p.setFreezeTicks(0);
                        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1, .75f);
                        yield true;
                    }
                    case SCOUT -> scout(p);
                    case PHOENIX -> phoenix(p);
                    case DECOY -> deployDecoy(p);
                };
        if (used && (supply == ConquestSupply.PHOENIX || supply == ConquestSupply.MYSTERY)) return;
        if (used) supplies.consume(p);
        else p.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.no-target")));
        p.setCooldown(supply.material, used ? 12 : 6);
    }

    private final Map<UUID, UUID> shots = new HashMap<>();

    boolean useRangedSupply(Player p) {
        if (!acting(p)) return false;
        var supply = supplies.held(p);
        if (supply == ConquestSupply.HOT_SHOT)
            supplies.prepareHotShot(p.getInventory().getItemInMainHand());
        return supply == ConquestSupply.ICE_BOW || supply == ConquestSupply.HOT_SHOT;
    }

    void bowShot(EntityShootBowEvent event, Player p) {
        if (!acting(p)
                || event.getHand() != EquipmentSlot.HAND
                || p.getInventory().getHeldItemSlot() != 0) {
            event.setCancelled(true);
            return;
        }
        var supply = supplies.kind(event.getBow());
        var projectile = event.getProjectile();
        if (supply == ConquestSupply.ICE_BOW && projectile instanceof AbstractArrow arrow) {
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        } else if (supply != ConquestSupply.HOT_SHOT || !(projectile instanceof Firework)) {
            event.setCancelled(true);
            return;
        }
        shots.put(projectile.getUniqueId(), p.getUniqueId());
    }

    boolean ownsShot(Entity projectile) {
        return shots.containsKey(projectile.getUniqueId());
    }

    void impact(Entity projectile, Entity target) {
        UUID owner = shots.remove(projectile.getUniqueId());
        if (owner == null) return;
        Player p = Bukkit.getPlayer(owner);
        if (p != null && acting(p)) {
            if (projectile instanceof org.bukkit.entity.Firework) {
                Location end = projectile.getLocation();
                for (Player other : participants())
                    if (team(other) == team(p) && other.getLocation().distanceSquared(end) <= 25)
                        thaw(other);
                end.getWorld().spawnParticle(Particle.FIREWORK, end, 55, .7, .6, .7, .1);
            } else if (projectile instanceof org.bukkit.entity.Snowball) {
                var end = projectile.getLocation();
                end.getWorld().spawnParticle(Particle.SNOWFLAKE, end, 100, 2.5, .5, 2.5, .05);
                for (var other : participants())
                    if (team(other) != team(p) && other.getLocation().distanceSquared(end) <= 25)
                        hit(p, other);
            } else if (target instanceof Player other && eligible(other)) {
                if (team(other) != team(p)) hit(p, other);
            }
        }
        projectile.remove();
    }

    private boolean phoenix(Player p) {
        for (var other : participants())
            if (team(p) == team(other)
                    && p.getLocation().distanceSquared(other.getLocation()) <= 256) thaw(other);

        p.getWorld().spawnParticle(Particle.FLAME, p.getLocation(), 80, 3, 1, 3, .04);
        supplies.consume(p);
        round.lose(p.getUniqueId(), tick);
        returnOrSpectate(p);
        return true;
    }

    private boolean onSite(Location pos, int site) {
        var center = objectives.get(site);
        return Math.abs(pos.getY() - center.getY()) <= 2
                && horizontal(pos, center) <= Math.pow(ConquestRound.radius(site), 2);
    }

    private boolean scout(Player p) {
        int nearest = -1;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < objectives.size(); i++)
            if (round.open(i, tick)) {
                double d = p.getLocation().distanceSquared(objectives.get(i));
                if (d < best) {
                    nearest = i;
                    best = d;
                }
            }
        if (nearest < 0) return false;
        int found = 0;
        for (var other : participants())
            if (team(other) != team(p) && onSite(other.getLocation(), nearest)) {
                found++;
                other.addPotionEffect(
                        new PotionEffect(PotionEffectType.GLOWING, 200, 0, false, false));
                scoutUntil.put(other.getUniqueId(), tick + 200);
            }
        String label = siteName(nearest);
        String report = MessageConfig.codeText("conquest.scout-report", label, found);
        for (var other : participants()) if (team(other) == team(p)) other.sendMessage(report);
        // An empty scan is still information.
        return true;
    }

    private boolean deployDecoy(Player p) {
        var name = LegacyText.component(teams.get(team(p)).getColorCode() + p.getName());
        var model = PlayerDecoy.spawn(p, e -> PlayerDecoy.copyAppearance(p, e, name));
        decoys.put(
                model.getUniqueId(),
                new Decoy(model, p.getUniqueId(), tick + PlayerDecoy.LIFETIME_TICKS));
        return true;
    }

    boolean decoy(Entity entity) {
        return decoys.containsKey(entity.getUniqueId());
    }

    void hitDecoy(Player p, Entity target) {
        var decoy = decoys.get(target.getUniqueId());
        if (decoy == null || !acting(p) || tick >= decoy.expires()) return;
        var owner = Bukkit.getPlayer(decoy.owner());
        if (owner == null || !acting(owner) || team(p) == team(owner)) return;
        PlayerDecoy.mislead(p);
        decoys.remove(target.getUniqueId());
        target.remove();
    }

    private void removeDecoys(java.util.function.Predicate<Decoy> expired) {
        decoys.values()
                .removeIf(
                        d -> {
                            if (!expired.test(d)) return false;
                            d.entity().remove();
                            return true;
                        });
    }

    boolean blockedMove(Player p, Location from, Location to) {
        if (!eligible(p)) return false;
        if (round.seat(p.getUniqueId()).state() == State.FROZEN)
            return from.getWorld() != to.getWorld() || from.distanceSquared(to) > 0;
        return false;
    }

    private static double horizontal(Location a, Location b) {
        double x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
        return x * x + z * z;
    }

    private void step() {
        tick++;
        removeDecoys(d -> tick >= d.expires() || !d.entity().isValid());
        works.advance(tick - ConquestRound.CORE);
        double radius = ConquestRound.borderRadius(openingRadius, tick);
        List<UUID> losses = new ArrayList<>();
        for (UUID id : gamePlayers) {
            State state = round.seat(id).state();
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if ((state == State.ACTIVE || state == State.FROZEN) && !isGameplayParticipant(p)) {
                round.forfeit(id);
                continue;
            }
            if (!eligible(p)) continue;
            if (state == State.ACTIVE || state == State.FROZEN) {
                Location loc = p.getLocation(), core = objectives.get(12);
                boolean outside =
                        tick >= ConquestRound.SEAL && horizontal(loc, core) > radius * radius;
                if (tick >= ConquestRound.SEAL && tick % 10 == 0) showBoundary(p, core, radius);
                var seat = round.seat(id);
                boolean cooling = seat.cooling();
                round.updateExposure(id, outside, tick);
                if (cooling && !seat.cooling()) p.setFreezeTicks(0);
                if (loc.getY() < core.getY() - 4) {
                    round.lose(id, tick);
                    losses.add(id);
                } else if (seat.cooling()) {
                    updateColdVisual(p, seat);
                    if (tick % 4 == 0) {
                        if (tick % 20 != 0)
                            sendStatus(p, seat, "", captureActions.getOrDefault(seat.team, ""));
                        p.getWorld()
                                .spawnParticle(
                                        Particle.SNOWFLAKE, loc.add(0, 1.4, 0), 2, .25, .2, .25, 0);
                    }
                    if (state == State.FROZEN) p.setVelocity(new org.bukkit.util.Vector());
                } else if (round.seat(id).heated(tick) && tick % 2 == 0)
                    p.getWorld().spawnParticle(Particle.FLAME, loc.add(0, 1, 0), 1, .3, .5, .3, 0);
            }
        }
        round.advance(tick, losses::add);
        for (UUID id : losses) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.isDead() || !eligible(p)) continue;
            iceEffect(p, Sound.ENTITY_PLAYER_HURT_FREEZE);
            p.sendTitle(MessageConfig.codeText("conquest.hypothermia"), "", 0, 20, 5);
            returnOrSpectate(p);
        }
        supplies.refresh(tick);
        if (tick % 4 == 0)
            supplies.collect(
                    tick, participants().stream().filter(this::acting).toList(), this::team);
        if (tick % 20 != 0) return;
        var previousActions = captureActions;
        scoreObjectives();
        updateRanking();
        boolean prior = round.overtime();
        if (round.finished(tick)) {
            endGame();
            return;
        }
        Phase phase = phase();
        updateActions(
                phase,
                tick == phase.startTick && (phase != Phase.OVERTIME || !prior),
                previousActions);
        updateGameTimerBossBar(
                MessageConfig.codeText(
                        "conquest.boss-clock",
                        MessageConfig.codeText(phase.boss),
                        CoreMessages.bossBarTime(getTimer())),
                getTimer(),
                (round.overtime() ? ConquestRound.OVERTIME : ConquestRound.LIMIT) / 20);
    }

    private void updateColdVisual(Player p, ConquestRound.Seat seat) {
        int elapsed = ConquestRound.HYPOTHERMIA_TICKS - seat.coldRemaining(tick);
        p.setFreezeTicks(p.getMaxFreezeTicks() * elapsed / ConquestRound.HYPOTHERMIA_TICKS);
    }

    private void showBoundary(Player player, Location center, double radius) {
        Location pos = player.getLocation();
        if (Math.abs(Math.sqrt(horizontal(pos, center)) - radius) > 32) return;
        double angle = Math.atan2(pos.getZ() - center.getZ(), pos.getX() - center.getX());
        for (int i = -8; i <= 8; i++) {
            double a = angle + i / radius;
            for (int h = -2; h <= 4; h += 2)
                player.spawnParticle(
                        Particle.DUST,
                        center.getX() + radius * Math.cos(a),
                        pos.getY() + h,
                        center.getZ() + radius * Math.sin(a),
                        1,
                        0,
                        0,
                        0,
                        0,
                        new Particle.DustOptions(Color.RED, 1));
        }
    }

    private void returnOrSpectate(Player p) {
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) spawn(p);
        else spectate(p);
    }

    private void clearScout(UUID id) {
        Integer until = scoutUntil.remove(id);
        var p = Bukkit.getPlayer(id);
        if (until == null || until <= tick || p == null) return;
        var effect = p.getPotionEffect(PotionEffectType.GLOWING);
        if (effect != null && effect.getAmplifier() == 0 && effect.getDuration() <= 200)
            p.removePotionEffect(PotionEffectType.GLOWING);
    }

    @Override
    protected void applySpectatorGameMode(@NotNull Player player) {
        if (getGameStageEnum() != GameStageEnum.END && member(player)) floorPlan.equip(player);
    }

    private void spectate(Player p) {
        removeDecoys(d -> d.owner().equals(p.getUniqueId()));
        clearScout(p.getUniqueId());
        clearSpeed(p);
        clearIce(p);
        p.getInventory().clear();
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(p, this, getSpectatorSpawnLocation());
    }

    private enum Phase {
        OUTER(0, ConquestRound.SEAL, "conquest.boss-outer", "conquest.next-seal", null, null),
        INNER(
                ConquestRound.SEAL,
                ConquestRound.CORE,
                "conquest.boss-inner",
                "conquest.next-core",
                "conquest.seal",
                "conquest.phase-seal"),
        CENTRAL(
                ConquestRound.CORE,
                ConquestRound.FAST,
                "conquest.boss-core",
                "conquest.next-fast",
                "conquest.core-open",
                "conquest.phase-core"),
        FAST(
                ConquestRound.FAST,
                ConquestRound.LIMIT,
                "conquest.boss-fast",
                "conquest.next-limit",
                "conquest.fast",
                "conquest.phase-fast"),
        OVERTIME(
                ConquestRound.LIMIT,
                ConquestRound.LIMIT + ConquestRound.OVERTIME,
                "conquest.boss-overtime",
                "conquest.next-end",
                "conquest.overtime",
                "conquest.phase-overtime");
        final int startTick, endTick;
        final String boss, next, chat, action;

        Phase(int startTick, int endTick, String boss, String next, String chat, String action) {
            this.startTick = startTick;
            this.endTick = endTick;
            this.boss = boss;
            this.next = next;
            this.chat = chat;
            this.action = action;
        }
    }

    private Phase phase() {
        if (round.overtime()) return Phase.OVERTIME;
        if (tick >= ConquestRound.FAST) return Phase.FAST;
        if (tick >= ConquestRound.CORE) return Phase.CENTRAL;
        if (tick >= ConquestRound.SEAL) return Phase.INNER;
        return Phase.OUTER;
    }

    private int phaseSeconds() {
        return (phase().endTick - tick + 19) / 20;
    }

    private int nextEventSeconds() {
        return Math.min(getTimer(), phaseSeconds());
    }

    private String nextEventName() {
        return getTimer() < phaseSeconds()
                ? MessageConfig.codeText("conquest.next-end")
                : MessageConfig.codeText(phase().next);
    }

    public String nextEventLine() {
        return inProgress()
                ? nextEventName() + " " + DurationText.minutesSeconds(nextEventSeconds())
                : "—";
    }

    private void updateActions(Phase phase, boolean started, Map<Integer, String> previous) {
        String action = "";
        if (started && phase.chat != null) {
            sendMessageToAllGamePlayers("§b" + MessageConfig.codeText(phase.chat));
            action = "§b" + MessageConfig.codeText(phase.action);
        } else {
            int seconds = nextEventSeconds();
            if (seconds >= 1 && seconds <= 10)
                action = MessageConfig.codeText("conquest.countdown", nextEventName(), seconds);
        }
        for (UUID id : gamePlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !eligible(player)) continue;
            var seat = round.seat(id);
            String capture = captureActions.getOrDefault(seat.team, "");
            if (seat.cooling()
                    || !action.isEmpty()
                    || !capture.isEmpty()
                    || previous.containsKey(seat.team)) sendStatus(player, seat, action, capture);
        }
        if (!action.isEmpty()) sendActionBarToAllSpectators(action);
    }

    private void sendStatus(Player player, ConquestRound.Seat seat, String phase, String capture) {
        String status =
                seat.cooling()
                        ? MessageConfig.codeText(
                                seat.state() == State.FROZEN
                                        ? "conquest.frozen-countdown"
                                        : "conquest.border-countdown",
                                String.format(Locale.ROOT, "%.1f", seat.coldRemaining(tick) / 20.0))
                        : phase;
        if (!capture.isEmpty()) status = status.isEmpty() ? capture : status + " §7· " + capture;
        player.sendActionBar(LegacyText.component(status));
    }

    private String siteName(int site) {
        if (site < 8) return MessageConfig.codeText("conquest.outer-site", site + 1);
        if (site < 12) return MessageConfig.codeText("conquest.inner-site", site - 7);
        return MessageConfig.codeText("conquest.core");
    }

    private void scoreObjectives() {
        Map<Integer, StringJoiner> captured = new HashMap<>();
        int[][] counts = new int[13][teams.size()];
        for (UUID id : gamePlayers) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !eligible(p) || !round.seat(id).canCapture(tick)) continue;
            Location pos = p.getLocation();
            for (int site = 0; site < 13; site++) {
                if (round.open(site, tick) && onSite(pos, site))
                    counts[site][round.seat(id).team]++;
            }
        }
        for (int site = 0; site < 13; site++) {
            if (!round.open(site, tick)) {
                if (pointLabels[site] != null && markers.containsKey(site))
                    markers.get(site).text(null);
                works.closeBeacon(site);
                floorPlan.flag(site, null, null);
                pointLabels[site] = null;
                continue;
            }
            var control = round.capture(site, counts[site], tick);
            var owner = control.team() < 0 ? null : teams.get(control.team());
            floorPlan.flag(site, objectives.get(site), owner);
            works.showBeacon(site, objectives.get(site), owner);
            String name = siteName(site);
            if (owner != null)
                captured.computeIfAbsent(control.team(), ignored -> new StringJoiner("、"))
                        .add(name);
            String state =
                    control.team() < 0
                            ? Arrays.stream(counts[site]).sum() == 0
                                    ? MessageConfig.codeText("conquest.vacant")
                                    : MessageConfig.codeText("conquest.contested")
                            : teams.get(control.team()).getName()
                                    + " +"
                                    + control.rate()
                                    + (site < 12 && tick >= ConquestRound.CORE && teams.size() > 8
                                            ? "/2s"
                                            : "/s");
            String label = name + " " + state;
            if (!label.equals(pointLabels[site]) && markers.containsKey(site))
                markers.get(site).text(LegacyText.component("§b" + label));
            pointLabels[site] = label;
            Location center = objectives.get(site);
            center.getWorld()
                    .spawnParticle(
                            Particle.END_ROD, center.clone().add(0, 2.5, 0), 3, .3, .6, .3, 0);
        }
        Map<Integer, String> actions = new HashMap<>();
        captured.forEach(
                (team, names) ->
                        actions.put(
                                team,
                                MessageConfig.codeText("conquest.capturing", names.toString())));
        captureActions = actions;
    }

    private void updateRanking() {
        var ranked =
                java.util.stream.IntStream.range(0, teams.size())
                        .boxed()
                        .sorted(Comparator.comparingInt(round::score).reversed())
                        .toList();
        List<String> rows = new ArrayList<>();
        int rank = 0, lastScore = -1;
        for (int i = 0; i < ranked.size(); i++) {
            int team = ranked.get(i), score = round.score(team);
            if (score != lastScore) rank = i + 1;
            lastScore = score;
            String entry =
                    MessageConfig.codeText(
                            "conquest.rank-entry", rank, teams.get(team).getColoredName(), score);
            // A vanilla sidebar has 15 visible rows. Pair entries when all 16 teams play.
            if (ranked.size() > 15 && i % 2 == 1)
                rows.set(rows.size() - 1, rows.getLast() + "    " + entry);
            else rows.add(entry);
        }
        rankingRows = List.copyOf(rows);
    }

    public List<String> rankingRows() {
        return rankingRows;
    }

    public String playerState(UUID id) {
        var seat = round == null ? null : round.seat(id);
        if (seat == null) return MessageConfig.codeText("conquest.state-viewer");
        String key =
                switch (seat.state()) {
                    case FROZEN -> "conquest.state-frozen";
                    case ACTIVE ->
                            seat.cooling()
                                    ? "conquest.state-cold"
                                    : seat.heated(tick)
                                            ? "conquest.state-heated"
                                            : "conquest.state-active";
                    case QUEUED -> "conquest.state-queued";
                    case OUT -> "conquest.state-out";
                };
        return MessageConfig.codeText(key);
    }

    public String teamScore(UUID id) {
        return round == null || round.seat(id) == null
                ? "–"
                : String.valueOf(round.score(round.seat(id).team));
    }

    @Override
    public synchronized void endGame() {
        if (getGameStageEnum() == GameStageEnum.END || getGameStageEnum() == GameStageEnum.WAITING)
            return;
        if (!inProgress()) {
            stopClock();
            setGameStageEnum(GameStageEnum.END);
            beginPostGameSettlement();
            completePostGame(false);
            return;
        }
        stopClock();
        setGameStageEnum(GameStageEnum.END);
        if (isSettlementAllowed()) {
            for (int t = 0; t < members.size(); t++) {
                var ids = members.get(t);
                int total = round.score(t);
                for (UUID id : ids) if (total > 0) addPlayerPoints(id, (double) total / ids.size());
            }
            sendMessageToAllGamePlayers(getTeamPointsRank());
            addPlayerPointsToDatabase();
        }
        announceGameEnd(
                MessageConfig.codeText("conquest.title"), MessageConfig.codeText("conquest.end"));
        beginPostGameSettlement();

        publishGameEndEvent(new SingleGameEndEvent(this, List.copyOf(gameTeams)));
        finishPostGameAfterEndEvent();
    }

    private void stopClock() {
        if (works != null) works.restore();
        works = null;
        captureActions = Map.of();
        floorPlan.clearFlags();
        for (UUID id : gamePlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                floorPlan.remove(player);
                clearSpeed(player);
                if (round != null && round.seat(id).cooling()) player.setFreezeTicks(0);
                if (round != null && round.seat(id).state() == State.FROZEN) {
                    clearIce(player);
                    FrostbiteFrozenEquipment.clear(player.getInventory());
                }
            }
        }
        for (UUID id : shots.keySet()) {
            var projectile = Bukkit.getEntity(id);
            if (projectile != null) projectile.remove();
        }
        shots.clear();
        if (supplies != null) supplies.clear();
        decoys.values().forEach(d -> d.entity.remove());
        decoys.clear();
        for (var id : List.copyOf(scoutUntil.keySet())) clearScout(id);
        markers.values().forEach(org.bukkit.entity.Entity::remove);
        markers.clear();
        if (clock != null) clock.cancel();
        clock = null;
    }

    @Override
    public void resetArea() {
        stopClock();
        round = null;
        tick = 0;
        rankingRows = List.of();
        Arrays.fill(pointLabels, null);
        if (!isRoundTransitionPending()) preloadMap();
    }

    @Override
    public void dispose() {
        stopClock();
        round = null;
        floorPlan.dispose();
        super.dispose();
    }

    @Override
    public CompletableFuture<Boolean> abortAndReset() {
        if (!Bukkit.isPrimaryThread()) return super.abortAndReset();
        stopClock();
        if (isFormalEventRun())
            plugin.getScheduleManager().endGameSchedule(GameTypeEnum.FrostbiteConquest);
        return super.abortAndReset();
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent e) {
        if (!eligible(e.getEntity())) return;
        UUID id = e.getEntity().getUniqueId();
        round.lose(id, tick);
        e.getDrops().clear();
        e.setDroppedExp(0);
    }

    void onRespawn(PlayerRespawnEvent e) {
        if (!inProgress() || !member(e.getPlayer())) return;
        var seat = round.seat(e.getPlayer().getUniqueId());
        e.setRespawnLocation(
                seat.state() == State.ACTIVE
                        ? spawns.get(round.start(seat.team))
                        : getSpectatorSpawnLocation());
        Player p = e.getPlayer();
        scheduleParticipantRecovery(
                p,
                () -> {
                    if (!inProgress()) return;
                    if (round.seat(p.getUniqueId()).state() == State.ACTIVE) spawn(p);
                    else spectate(p);
                },
                1L);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (round != null && round.seat(id) != null) {
            removeDecoys(d -> d.owner().equals(id));
            floorPlan.remove(e.getPlayer());
            clearScout(id);
            round.connect(id, false, tick);
            clearIce(e.getPlayer());
            clearSpeed(e.getPlayer());
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (round == null
                || !isCurrentParticipantConnection(captureGameGeneration(), p)
                || getGameStageEnum() == GameStageEnum.END) return;
        round.connect(p.getUniqueId(), true, tick);
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) spawn(p);
        else spectate(p);
    }

    @Override
    public int getTimer() {
        return round == null ? 300 : round.remaining(tick);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().getSpectatorSpawnPoint();
    }

    @Override
    public ConquestHandler getGameHandler() {
        return (ConquestHandler) gameHandler;
    }

    @Override
    public ConquestConfig getGameConfig() {
        return (ConquestConfig) gameConfig;
    }

    @Override
    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }
}
