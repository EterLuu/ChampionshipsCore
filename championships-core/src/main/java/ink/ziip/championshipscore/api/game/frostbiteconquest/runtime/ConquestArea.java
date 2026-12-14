package ink.ziip.championshipscore.api.game.frostbiteconquest.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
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
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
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
import org.jetbrains.annotations.NotNull;

import java.util.*;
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
    private final Map<UUID, Integer> pendingRespawns = new HashMap<>();
    private final int[] previousOwners = new int[13];
    private Map<UUID, String> playerSiteActions = Map.of();
    private List<Location> spawns = List.of(), objectives = List.of();
    private List<ChampionshipTeam> teams = List.of();
    private List<List<UUID>> members = List.of();
    private final String[] pointLabels = new String[13];
    private Map<Integer, String> captureActions = Map.of();
    private List<String> rankingRows = List.of();
    private int tick;
    private double openingRadius;
    private static final int DEATH_RESPAWN_TICKS = 40;

    public int roundNumber() {
        return isFormalEventRun()
                ? Math.max(
                        1, plugin.getScheduleManager().roundNumber(GameTypeEnum.FrostbiteConquest))
                : 1;
    }

    private final Map<Integer, org.bukkit.entity.TextDisplay> markers = new HashMap<>();

    public ConquestArea(
            ChampionshipsCore plugin, ConquestConfig config, boolean draft, String name) {
        super(plugin, GameTypeEnum.FrostbiteConquest, new ConquestHandler(plugin), config);
        config.setAreaName(name);
        getGameHandler().setArea(this);
        if (draft) {
            getGameHandler().register();
            transitionTo(GameStageEnum.WAITING);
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
    protected void startFormalPreparation() {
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
            Arrays.fill(previousOwners, -1);
            pendingRespawns.clear();
            playerSiteActions = Map.of();
            floorPlan.prepare(
                    core, ConquestFloorPlan.Bounds.from(getGameConfig(), core), this::mapAllies);
            tick = 0;
            resetParticipants();
            setParticipantMode(GameMode.ADVENTURE);
            for (UUID id : gamePlayers) {
                Player p = Bukkit.getPlayer(id);
                round.connect(id, p != null, 0);
                if (p != null) spawn(p);
            }
            announceGamePreparation(MessageConfig.codeText("conquest.start-preparation"));
            startFinalCountdown(
                    GameMessages.GAME_FROSTBITE_CONQUEST,
                    MessageConfig.codeText("conquest.start"),
                    MessageConfig.codeText("conquest.start-subtitle"),
                    () -> {
                        createMarkers();
                        showBossBar(Phase.OUTER);
                        eachGameTick(1L, this::step);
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
        pendingRespawns.remove(p.getUniqueId());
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
        if (round.seat(p.getUniqueId()).returns() > 0) {
            p.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.respawned")));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f);
        }
    }

    private List<ConquestFloorPlan.AllyMarker> mapAllies(Player holder) {
        if (round == null || holder == null) return List.of();
        var seat = round.seat(holder.getUniqueId());
        if (seat == null || seat.team < 0 || seat.team >= members.size()) return List.of();
        List<ConquestFloorPlan.AllyMarker> allies = new ArrayList<>();
        for (UUID allyId : members.get(seat.team)) {
            if (allyId.equals(holder.getUniqueId()) || pendingRespawns.containsKey(allyId))
                continue;
            var allySeat = round.seat(allyId);
            if (allySeat == null
                    || (allySeat.state() != State.ACTIVE && allySeat.state() != State.FROZEN))
                continue;
            Player ally = Bukkit.getPlayer(allyId);
            if (ally != null && ally.isOnline() && isGameplayParticipant(ally)) {
                allies.add(
                        new ConquestFloorPlan.AllyMarker(ally, allySeat.state() == State.FROZEN));
            }
        }
        return allies;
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
            if (thaw(to)) {
                from.playSound(from.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7F, 1.35F);
                from.sendActionBar(
                        LegacyText.component(
                                MessageConfig.codeText(
                                        "ux-p2.conquest-thawed-ally", to.getName())));
            }
            return;
        }
        if (!acting(to)) return;
        if (round.seat(to.getUniqueId()).heated(tick)) {
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.55F, 1.2F);
            from.sendActionBar(
                    LegacyText.component(MessageConfig.codeText("ux-p2.conquest-heated-immune")));
            return;
        }
        round.freeze(to.getUniqueId(), tick);
        if (supplies.kind(to.getInventory().getItem(0)) == ConquestSupply.EMBER) {
            round.rescue(to.getUniqueId(), tick);
            clearIce(to);
            equipment(to);
            to.playEffect(EntityEffect.TOTEM_RESURRECT);
            to.getWorld()
                    .spawnParticle(
                            Particle.TOTEM_OF_UNDYING,
                            to.getLocation().add(0, 1, 0),
                            28,
                            .5,
                            .7,
                            .5,
                            .1);
            to.getWorld().playSound(to.getLocation(), Sound.ITEM_TOTEM_USE, 0.65f, 1.1f);
            to.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.ember-used")));
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.7f, 1.1f);
            return;
        }
        from.playSound(from.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.75f, 1.35f);
        from.sendActionBar(
                LegacyText.component(MessageConfig.codeText("conquest.freeze-hit", to.getName())));
        removeDecoys(d -> d.owner().equals(to.getUniqueId()));
        clearSpeed(to);
        FrostbiteFrozenEquipment.apply(to.getInventory());
        plugin.getMovementAuthority().setVelocity(to, new org.bukkit.util.Vector(), 5);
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
                LegacyText.translateColorCodes(MessageConfig.codeText("conquest.frozen")),
                LegacyText.translateColorCodes(MessageConfig.codeText("conquest.rescue")),
                0,
                20,
                5);
        notifyTeamAllyFrozen(to);
    }

    private void notifyTeamAllyFrozen(Player victim) {
        int victimTeam = team(victim);
        String nearestSite = nearestSiteLabel(victim.getLocation());
        String alert =
                MessageConfig.codeText("ux-p2.conquest-ally-frozen", victim.getName(), nearestSite);
        var component = LegacyText.component(alert);
        if (victimTeam < 0 || victimTeam >= members.size()) return;
        for (UUID allyId : members.get(victimTeam)) {
            if (allyId.equals(victim.getUniqueId())) continue;
            Player ally = Bukkit.getPlayer(allyId);
            if (ally != null && ally.isOnline()) {
                ally.sendMessage(component);
                ally.playSound(ally.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.6F, 1.35F);
            }
        }
    }

    private String nearestSiteLabel(Location pos) {
        int nearest = -1;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < objectives.size(); i++) {
            double d = horizontal(pos, objectives.get(i));
            if (d < best) {
                best = d;
                nearest = i;
            }
        }
        return nearest >= 0 && pointLabels[nearest] != null ? pointLabels[nearest] : "-";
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
        if (supply == ConquestSupply.EMBER) {
            p.sendActionBar(
                    LegacyText.component(MessageConfig.codeText("ux-p2.conquest-passive-item")));
            return;
        }
        if (supply == null || supply == ConquestSupply.ICE_BOW || supply == ConquestSupply.HOT_SHOT)
            return;
        if (p.hasCooldown(supply.material)) return;
        boolean used =
                switch (supply) {
                    case ICE_BOW, HOT_SHOT, EMBER -> false;
                    case SPEED -> {
                        p.addPotionEffect(
                                new PotionEffect(PotionEffectType.SPEED, 240, 2, true, false));
                        p.playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.4f);
                        yield true;
                    }
                    case WHOABALL -> {
                        var ball =
                                p.launchProjectile(
                                        org.bukkit.entity.Snowball.class,
                                        p.getEyeLocation().getDirection().multiply(1.4));
                        shots.put(ball.getUniqueId(), p.getUniqueId());
                        p.getWorld()
                                .playSound(
                                        p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.8f, 1.1f);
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
                    case SCOUT -> {
                        boolean ok = scout(p);
                        if (ok)
                            p.playSound(
                                    p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 1.25f);
                        yield ok;
                    }
                    case PHOENIX -> phoenix(p);
                    case DECOY -> {
                        boolean ok = deployDecoy(p);
                        if (ok)
                            p.getWorld()
                                    .playSound(
                                            p.getLocation(),
                                            Sound.ENTITY_ILLUSIONER_MIRROR_MOVE,
                                            0.8f,
                                            1.1f);
                        yield ok;
                    }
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
                if (team(other) == team(p)) thaw(other);
                else hit(p, other);
            }
        }
        projectile.remove();
    }

    private boolean phoenix(Player p) {
        int thawed = 0;
        for (var other : participants()) {
            if (other != p
                    && team(p) == team(other)
                    && round.seat(other.getUniqueId()).state() == State.FROZEN
                    && p.getLocation().distanceSquared(other.getLocation()) <= 256) {
                thaw(other);
                thawed++;
            }
        }
        if (thawed == 0) return false;
        Location loc = p.getLocation();
        World world = loc.getWorld();
        p.playHurtAnimation(0F);
        world.spawnParticle(Particle.FLAME, loc.clone().add(0, 1, 0), 24, 0.8, 0.6, 0.8, 0.05);
        world.spawnParticle(Particle.SMOKE, loc.clone().add(0, 1, 0), 10, 0.4, 0.5, 0.4, 0.02);
        world.playSound(loc, Sound.ENTITY_BLAZE_DEATH, 0.7f, 1.0f);
        supplies.consume(p);
        round.lose(p.getUniqueId(), tick);
        boolean returning = round.seat(p.getUniqueId()).state() == State.ACTIVE;
        audience()
                .message(
                        MessageConfig.codeText(
                                "conquest.phoenix-sacrifice",
                                CoreMessages.formatPlayerName(p),
                                thawed));
        p.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText(
                                returning
                                        ? "conquest.phoenix-title"
                                        : "conquest.phoenix-out-title")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText(
                                returning
                                        ? "conquest.phoenix-respawn-sub"
                                        : "conquest.phoenix-out-sub",
                                thawed)),
                0,
                35,
                10);
        enterDeathBeatOrSpectate(p, loc);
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
        if (!pendingRespawns.isEmpty()) {
            var it = pendingRespawns.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getValue() > tick) continue;
                it.remove();
                Player p = Bukkit.getPlayer(entry.getKey());
                if (p != null && round.seat(entry.getKey()).state() == State.ACTIVE) spawn(p);
            }
        }
        double radius = ConquestRound.borderRadius(openingRadius, tick);
        List<UUID> losses = new ArrayList<>();
        for (UUID id : gamePlayers) {
            if (pendingRespawns.containsKey(id)) continue;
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
                    if (state == State.FROZEN)
                        plugin.getMovementAuthority()
                                .setVelocity(p, new org.bukkit.util.Vector(), 5);
                } else if (round.seat(id).heated(tick) && tick % 2 == 0)
                    p.getWorld().spawnParticle(Particle.FLAME, loc.add(0, 1, 0), 1, .3, .5, .3, 0);
            }
        }
        round.advance(tick, losses::add);
        for (UUID id : losses) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.isDead() || !eligible(p)) continue;
            Location deathLoc = p.getLocation();
            p.playHurtAnimation(0F);
            World w = deathLoc.getWorld();
            w.spawnParticle(
                    Particle.BLOCK,
                    deathLoc.clone().add(0, 1, 0),
                    16,
                    .35,
                    .55,
                    .35,
                    0,
                    Material.PACKED_ICE.createBlockData());
            w.spawnParticle(
                    Particle.SNOWFLAKE, deathLoc.clone().add(0, 1, 0), 18, .45, .6, .45, .04);
            w.playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.65f, 0.95f);
            w.playSound(deathLoc, Sound.BLOCK_GLASS_BREAK, 0.55f, 0.75f);
            boolean returning = round.seat(id).state() == State.ACTIVE;
            audience()
                    .message(
                            MessageConfig.codeText(
                                    returning ? "conquest.downed-chat" : "conquest.eliminated-chat",
                                    CoreMessages.formatPlayerName(p)));
            p.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    returning ? "conquest.downed-title" : "conquest.hypothermia")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    returning
                                            ? "conquest.downed-sub"
                                            : "conquest.hypothermia-out-sub")),
                    0,
                    35,
                    10);
            Location core = objectives.get(12);
            Location spectateAt =
                    deathLoc.getY() < core.getY() - 4 ? getSpectatorSpawnLocation() : deathLoc;
            enterDeathBeatOrSpectate(p, spectateAt);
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
        showBossBar(phase);
    }

    private void showBossBar(Phase phase) {
        timerBar.show(
                MessageConfig.codeText(
                        "conquest.boss-clock",
                        MessageConfig.codeText(phase.boss),
                        CoreMessages.bossBarTime(getTimer())),
                getTimer(),
                (round != null && round.overtime() ? ConquestRound.OVERTIME : ConquestRound.LIMIT)
                        / 20);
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

    private void enterDeathBeatOrSpectate(Player p, Location deathLoc) {
        removeDecoys(d -> d.owner().equals(p.getUniqueId()));
        clearScout(p.getUniqueId());
        clearSpeed(p);
        clearIce(p);
        p.getInventory().clear();
        Location target = deathLoc != null ? deathLoc : getSpectatorSpawnLocation();
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) {
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(p, this, target);
            pendingRespawns.put(p.getUniqueId(), tick + DEATH_RESPAWN_TICKS);
        } else {
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(p, this, target);
        }
    }

    private void spectate(Player p) {
        enterDeathBeatOrSpectate(p, getSpectatorSpawnLocation());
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
            audience().message(MessageConfig.codeText(phase.chat));
            action = MessageConfig.codeText(phase.action);
            audience().title(MessageConfig.codeText(phase.boss), action);
            Sound phaseSound =
                    phase == Phase.FAST || phase == Phase.OVERTIME
                            ? Sound.EVENT_RAID_HORN
                            : Sound.BLOCK_BEACON_ACTIVATE;
            float phasePitch = phase == Phase.OVERTIME ? 1.2f : 1.0f;
            audience().participantSound(phaseSound, 0.7f, phasePitch);
        } else {
            int seconds = nextEventSeconds();
            if (seconds >= 1 && seconds <= 10) {
                action = MessageConfig.codeText("conquest.countdown", nextEventName(), seconds);
                audience()
                        .participantSound(
                                seconds <= 3
                                        ? Sound.BLOCK_NOTE_BLOCK_PLING
                                        : Sound.BLOCK_NOTE_BLOCK_HAT,
                                0.35f,
                                seconds <= 3 ? 1.3f : 1.0f);
            }
        }
        for (UUID id : gamePlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !eligible(player)) continue;
            var seat = round.seat(id);
            String personal = playerSiteActions.getOrDefault(id, "");
            String capture =
                    personal.isEmpty() ? captureActions.getOrDefault(seat.team, "") : personal;
            if (seat.cooling()
                    || !action.isEmpty()
                    || !capture.isEmpty()
                    || previous.containsKey(seat.team)) sendStatus(player, seat, action, capture);
        }
        if (!action.isEmpty()) audience().spectatorActionBar(action);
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
        if (!capture.isEmpty())
            status = status.isEmpty() ? capture : status + " &#bababa• " + capture;
        player.sendActionBar(LegacyText.component(status));
    }

    private String siteName(int site) {
        if (site < 8) return MessageConfig.codeText("conquest.outer-site", site + 1);
        if (site < 12) return MessageConfig.codeText("conquest.inner-site", site - 7);
        return MessageConfig.codeText("conquest.core");
    }

    private void scoreObjectives() {
        Map<Integer, StringJoiner> captured = new HashMap<>();
        Map<UUID, String> personalActions = new HashMap<>();
        int[][] counts = new int[13][teams.size()];
        List<List<Player>> siteOccupants = new ArrayList<>(13);
        for (int i = 0; i < 13; i++) siteOccupants.add(new ArrayList<>());
        for (UUID id : gamePlayers) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !eligible(p) || !round.seat(id).canCapture(tick)) continue;
            Location pos = p.getLocation();
            for (int site = 0; site < 13; site++) {
                if (round.open(site, tick) && onSite(pos, site)) {
                    counts[site][round.seat(id).team]++;
                    siteOccupants.get(site).add(p);
                }
            }
        }
        for (int site = 0; site < 13; site++) {
            if (!round.open(site, tick)) {
                if (pointLabels[site] != null && markers.containsKey(site))
                    markers.get(site).text(null);
                works.closeBeacon(site);
                floorPlan.flag(site, null, null);
                pointLabels[site] = null;
                previousOwners[site] = -1;
                continue;
            }
            var control = round.capture(site, counts[site], tick);
            int ownerTeam = control.team();
            var owner = ownerTeam < 0 ? null : teams.get(ownerTeam);
            int prevOwner = previousOwners[site];
            previousOwners[site] = ownerTeam;
            floorPlan.flag(site, objectives.get(site), owner);
            works.showBeacon(site, objectives.get(site), owner);
            String name = siteName(site);
            String rateUnit =
                    "+"
                            + control.rate()
                            + (site < 12 && tick >= ConquestRound.CORE && teams.size() > 8
                                    ? "/2s"
                                    : "/s");
            Location center = objectives.get(site);
            int totalOnSite = Arrays.stream(counts[site]).sum();
            // Ownership transition feedback (capture / flip / lost)
            if (ownerTeam != prevOwner) {
                if (ownerTeam >= 0) {
                    teamSound(ownerTeam, Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.25f);
                    teamSound(ownerTeam, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.5f);
                    teamMessage(
                            ownerTeam,
                            MessageConfig.codeText("conquest.site-captured", name, rateUnit));
                    Color dustColor = teamParticleColor(owner);
                    center.getWorld()
                            .spawnParticle(
                                    Particle.DUST,
                                    center.clone().add(0, 1.5, 0),
                                    35,
                                    1.2,
                                    1.0,
                                    1.2,
                                    0,
                                    new Particle.DustOptions(dustColor, 1.4f));
                    center.getWorld()
                            .spawnParticle(
                                    Particle.FIREWORK,
                                    center.clone().add(0, 2.0, 0),
                                    18,
                                    .6,
                                    .6,
                                    .6,
                                    .08);
                }
                if (prevOwner >= 0) {
                    teamSound(prevOwner, Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.75f);
                    String lostMsg =
                            owner != null
                                    ? MessageConfig.codeText(
                                            "conquest.site-lost", name, owner.getColoredName())
                                    : MessageConfig.codeText("conquest.site-contested-lost", name);
                    teamMessage(prevOwner, lostMsg);
                }
            }
            if (owner != null) {
                captured.computeIfAbsent(ownerTeam, ignored -> new StringJoiner("、"))
                        .add(name + " (" + rateUnit + ")");
            }
            // Per-occupant real-time feedback (score tick, contested, outnumbered)
            for (Player occupant : siteOccupants.get(site)) {
                int occupantTeam = round.seat(occupant.getUniqueId()).team;
                if (ownerTeam == occupantTeam) {
                    float pitch = site == 12 ? 1.8f : site >= 8 ? 1.55f : 1.35f;
                    occupant.playSound(
                            occupant.getLocation(),
                            Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                            0.22f,
                            pitch);
                } else if (ownerTeam < 0 && totalOnSite > 0) {
                    occupant.playSound(
                            occupant.getLocation(), Sound.BLOCK_NOTE_BLOCK_SNARE, 0.28f, 0.95f);
                    personalActions.put(
                            occupant.getUniqueId(),
                            MessageConfig.codeText("conquest.site-contesting-action", name));
                } else if (owner != null) {
                    personalActions.put(
                            occupant.getUniqueId(),
                            MessageConfig.codeText(
                                    "conquest.site-outnumbered-action",
                                    name,
                                    owner.getColoredName()));
                }
            }
            String state =
                    ownerTeam < 0
                            ? totalOnSite == 0
                                    ? MessageConfig.codeText("conquest.vacant")
                                    : MessageConfig.codeText("conquest.contested")
                            : teams.get(ownerTeam).getName() + " " + rateUnit;
            String label = name + " " + state;
            if (!label.equals(pointLabels[site]) && markers.containsKey(site))
                markers.get(site).text(LegacyText.component("&#24abff" + label));
            pointLabels[site] = label;
            center.getWorld()
                    .spawnParticle(
                            Particle.END_ROD, center.clone().add(0, 2.5, 0), 3, .3, .6, .3, 0);
            Color ringColor =
                    owner != null
                            ? teamParticleColor(owner)
                            : totalOnSite > 0
                                    ? Color.fromRGB(0xFF, 0xB8, 0x30)
                                    : Color.fromRGB(0x9E, 0xD8, 0xFF);
            spawnSiteRing(center, ConquestRound.radius(site), ringColor);
        }
        playerSiteActions = personalActions;
        Map<Integer, String> actions = new HashMap<>();
        captured.forEach(
                (team, names) ->
                        actions.put(
                                team,
                                MessageConfig.codeText("conquest.capturing", names.toString())));
        captureActions = actions;
    }

    private void spawnSiteRing(Location center, double radius, Color color) {
        var world = center.getWorld();
        if (world == null) return;
        var dust = new Particle.DustOptions(color, 1.1f);
        int points = 16;
        for (int i = 0; i < points; i++) {
            double angle = (2.0 * Math.PI * i) / points;
            world.spawnParticle(
                    Particle.DUST,
                    center.getX() + radius * Math.cos(angle),
                    center.getY() + 0.35,
                    center.getZ() + radius * Math.sin(angle),
                    1,
                    0,
                    0,
                    0,
                    0,
                    dust);
        }
    }

    private Color teamParticleColor(ChampionshipTeam team) {
        if (team == null || team.getColorName() == null) return Color.WHITE;
        return switch (team.getColorName().toUpperCase(Locale.ROOT)) {
            case "RED" -> Color.fromRGB(0xFF, 0x55, 0x55);
            case "ORANGE" -> Color.fromRGB(0xFF, 0x88, 0x20);
            case "YELLOW" -> Color.fromRGB(0xFF, 0xF5, 0x66);
            case "LIME" -> Color.fromRGB(0x55, 0xFF, 0x55);
            case "GREEN" -> Color.fromRGB(0x31, 0xE0, 0x61);
            case "CYAN", "AQUA" -> Color.fromRGB(0x24, 0xAB, 0xFF);
            case "LIGHT_BLUE" -> Color.fromRGB(0x5E, 0xE7, 0xFF);
            case "BLUE" -> Color.fromRGB(0x45, 0x7B, 0xFF);
            case "PURPLE" -> Color.fromRGB(0x8A, 0x70, 0xFF);
            case "MAGENTA", "PINK" -> Color.fromRGB(0xFF, 0x77, 0xD4);
            default -> Color.WHITE;
        };
    }

    private void teamSound(int teamIndex, Sound sound, float volume, float pitch) {
        if (teamIndex < 0 || teamIndex >= members.size()) return;
        for (UUID id : members.get(teamIndex)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) p.playSound(p.getLocation(), sound, volume, pitch);
        }
    }

    private void teamMessage(int teamIndex, String message) {
        if (teamIndex < 0 || teamIndex >= members.size()) return;
        var component = LegacyText.component(message);
        for (UUID id : members.get(teamIndex)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) p.sendMessage(component);
        }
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

    public List<ChampionshipTeam> rankedTeams() {
        if (round == null || teams.isEmpty()) return List.of();
        return java.util.stream.IntStream.range(0, teams.size())
                .boxed()
                .sorted(Comparator.comparingInt(round::score).reversed())
                .map(teams::get)
                .toList();
    }

    public int scoreOf(ChampionshipTeam team) {
        if (round == null || team == null) return 0;
        int index = teams.indexOf(team);
        return index < 0 ? 0 : round.score(index);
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
            clearArenaEffects();
            beginPostGameSettlement();

            completePostGame(false);
            return;
        }
        clearArenaEffects();
        beginPostGameSettlement();
        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();
        if (isSettlementAllowed()) {
            for (int t = 0; t < members.size(); t++) {
                var ids = members.get(t);
                int total = round.score(t);
                for (UUID id : ids) if (total > 0) addPlayerPoints(id, (double) total / ids.size());
            }
        }

        finishGameSettlement(
                () -> {
                    announceGameEnd(MessageConfig.codeText("conquest.title"), "");
                    audience().message(getTeamPointsRank());
                });
    }

    private void clearArenaEffects() {
        if (works != null) works.restore();
        works = null;
        captureActions = Map.of();
        playerSiteActions = Map.of();
        pendingRespawns.clear();
        Arrays.fill(previousOwners, -1);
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
    }

    @Override
    public void resetArea() {
        clearArenaEffects();
        round = null;
        tick = 0;
        rankingRows = List.of();
        Arrays.fill(pointLabels, null);
        if (!isRoundTransitionPending()) preloadMap();
    }

    @Override
    public void dispose() {
        clearArenaEffects();
        round = null;
        floorPlan.dispose();
        super.dispose();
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
            pendingRespawns.remove(id);
            removeDecoys(d -> d.owner().equals(id));
            floorPlan.remove(e.getPlayer());
            clearScout(id);
            round.connect(id, false, tick);
            clearIce(e.getPlayer());
            clearSpeed(e.getPlayer());
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player p) {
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

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        sidebar.put("conquest.score", teamScore(viewer));
        sidebar.put("conquest.state", playerState(viewer));
        sidebar.put("conquest.round", Integer.toString(roundNumber()));
        sidebar.put("conquest.rounds", isFormalEventRun() ? "3" : "1");
        sidebar.put("conquest.next", nextEventLine());
        if (sidebar.hasSlot("{ranking}")) sidebar.ranking(rankedTeams(), this::scoreOf);
    }
}
