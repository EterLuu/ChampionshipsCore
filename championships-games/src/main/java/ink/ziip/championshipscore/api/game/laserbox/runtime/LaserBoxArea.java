package ink.ziip.championshipscore.api.game.laserbox.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.arena.GamePickup;
import ink.ziip.championshipscore.api.game.instance.RoundTasks;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.laser.mechanics.LaserShotEngine;
import ink.ziip.championshipscore.api.game.laser.model.LaserGun;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserBeam;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserEquipmentItems;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserGunMenu;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserImpact;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserKillFeedback;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserNameTags;
import ink.ziip.championshipscore.api.game.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.api.game.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.api.game.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.api.game.laserbox.geometry.LaserBoxGeometry;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.logging.Level;

/**
 * One paired run. All combat, particles and cleanup are owned by this instance on the server
 * thread.
 */
public final class LaserBoxArea extends BasePairedGameInstance {
    private static final int REVEAL_DURATION_TICKS = 70;
    private static final int SHIELD_HITS = 1;

    private final LaserBoxLoadout loadout;
    private final NamespacedKey itemKey;
    private final Map<UUID, Grenade> grenades = new HashMap<>();
    private final LaserBoxSmoke smoke = new LaserBoxSmoke();
    private final List<Strike> strikes = new ArrayList<>();

    private final GamePickup.Hints pickupHints = new GamePickup.Hints();
    private LaserBoxRound round;
    private LaserBoxIntroductionRun introductionRun;
    private ChampionshipTeam matchWinner;
    private RoundTasks.Handle introductionTick;
    private boolean firstRoundGunSelectionWindow;
    private int timer;
    private int strikeCooldown;
    private LaserBoxSupplies supplies;
    private final int copyIndex;
    private LaserBoxGeometry geometry;
    private LaserNameTags nameTags;

    private record Grenade(Snowball entity, UUID owner, int expires) {}

    private record Strike(Location location, UUID owner, boolean right, int expires) {}

    public LaserBoxArea(CorePlugin plugin, LaserBoxConfig config) {
        this(plugin, config, 0, true);
    }

    public LaserBoxArea(
            CorePlugin plugin, LaserBoxConfig config, int copyIndex, boolean initializeConfig) {
        super(plugin, GameTypeEnum.LaserBox, new LaserBoxHandler(plugin), config);
        if (initializeConfig) config.initializeConfiguration(plugin.getFolder());
        this.copyIndex = copyIndex;
        if (config.getAreaPos1() != null
                && config.getAreaPos2() != null
                && config.getRightSpawnPoint() != null
                && config.getLeftSpawnPoint() != null
                && config.getSpectatorSpawnPoint() != null) {
            try {
                this.geometry =
                        new ReplicatedSpatialLayout<>(
                                        LaserBoxGeometry.from(config),
                                        config.getCopyGrid(),
                                        Math.max(1, config.getCopyCount()))
                                .geometry(copyIndex);
            } catch (RuntimeException ignored) {
                // Validation during start reports incomplete map geometry to the administrator.
            }
        }
        itemKey = new NamespacedKey(plugin, "laserbox-item");
        loadout = new LaserBoxLoadout(this, plugin, itemKey);
        getGameHandler().setArea(this);
        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public LaserBoxConfig getGameConfig() {
        return (LaserBoxConfig) gameConfig;
    }

    @Override
    public int getCopyIndex() {
        return copyIndex;
    }

    @Override
    public LaserBoxHandler getGameHandler() {
        return (LaserBoxHandler) gameHandler;
    }

    @Override
    public String getWorldName() {
        return getGameConfig().getConfiguredWorld();
    }

    @Override
    public int getTimer() {
        return timer;
    }

    public int getRightProgress() {
        return round == null ? LaserBoxRound.INITIAL_SCORE : round.right();
    }

    public int getLeftProgress() {
        return round == null ? LaserBoxRound.INITIAL_SCORE : round.left();
    }

    public int getPlayerKills(UUID player) {
        return round == null ? 0 : round.kills(player);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return geometry == null
                ? getGameConfig().bind(getGameConfig().getSpectatorSpawnPoint())
                : geometry.spectatorSpawn();
    }

    @Override
    public void onWorldMounted() {
        geometry = null;
    }

    @Override
    public void onWorldDemand() {
        plugin.getGameManager().manager(GameModule.LASER_BOX).demandIntroduction();
    }

    private LaserBoxIntroductionArena introductionArena() {
        var manager = plugin.getGameManager().manager(GameModule.LASER_BOX);
        return manager == null ? null : manager.getIntroductionArena();
    }

    boolean isIntroductionCombat() {
        return isIntroductionPhase() && introductionRun != null && round != null;
    }

    boolean isIntroductionParticipant(Player player) {
        return introductionRun != null && introductionRun.admitted(player);
    }

    boolean isIntroductionRosterParticipant(Player player) {
        if (player == null
                || notAreaPlayer(player)
                || plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) != this)
            return false;
        return player.getGameMode() == GameMode.ADVENTURE
                || round != null && round.respawning(player.getUniqueId());
    }

    Location introductionRespawn(Player player) {
        return introductionRun == null
                ? getSpectatorSpawnLocation()
                : introductionRun.respawn(player.getUniqueId());
    }

    @Override
    protected Location resolveIntroductionSpawnPoint() {
        if (introductionRun != null) {
            Location spawn =
                    introductionRun.respawn(
                            getParticipantUniqueIds().stream().findFirst().orElse(null));
            if (spawn != null) return spawn;
        }
        LaserBoxIntroductionArena arena = introductionArena();
        if (isEventRun() && arena != null && arena.availableTo(this)) return arena.spectatorSpawn();
        return super.resolveIntroductionSpawnPoint();
    }

    @Override
    protected boolean isInteractiveIntroduction() {
        LaserBoxIntroductionArena arena = introductionArena();
        return arena != null && arena.availableTo(this);
    }

    @Override
    protected GameMode participantIntroductionMode() {
        return isInteractiveIntroduction()
                ? GameMode.ADVENTURE
                : super.participantIntroductionMode();
    }

    @Override
    protected void onIntroductionStarted() {
        LaserBoxIntroductionArena arena = introductionArena();
        introductionRun = arena == null ? null : arena.begin(this);
        if (introductionRun == null) return;
        round = new LaserBoxRound();
        timer = INTRODUCTION_DURATION;
        audience()
                .title(
                        "&#fff566&l" + gameTypeEnum.toString(),
                        "&#bababa" + gameTypeEnum.englishName(),
                        100);
        var rules = getIntroductionRules();
        if (rules != null && !rules.isEmpty()) broadcastRuleSection(rules.getFirst());
        introductionTick =
                roundTasks().repeat(GameStageEnum.PREPARATION, 1L, 1L, this::tickIntroduction);
    }

    @Override
    protected void onIntroductionStopped() {
        for (Player player : players()) player.getInventory().clear();
        if (introductionRun != null) introductionRun.close();
        introductionRun = null;
        if (introductionTick != null) introductionTick.cancel();
        introductionTick = null;
        for (Player player : players()) loadout.clearMovementSpeed(player);
        loadout.resetEffects();
        if (round != null) round.finish();
        round = null;
        timer = 0;
    }

    @Override
    public boolean notInArea(Location location) {
        if (location == null
                || geometry == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(getWorldName())) return true;
        return !location.toVector()
                .isInAABB(
                        geometry.boundaryMin(),
                        geometry.boundaryMax().clone().add(new Vector(1, 1, 1)));
    }

    @Override
    public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
        try {
            getGameConfig().validate();
            geometry =
                    new ReplicatedSpatialLayout<>(
                                    LaserBoxGeometry.from(getGameConfig()),
                                    getGameConfig().getCopyGrid(),
                                    getGameConfig().getCopyCount())
                            .geometry(copyIndex);
        } catch (RuntimeException failure) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("laser-box-area.try-start-game-1"),
                    failure.getMessage());
            return false;
        }
        return super.tryStartGame(right, left);
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> locations = new ArrayList<>();
        locations.add(spawn(true));
        locations.add(spawn(false));
        locations.add(getSpectatorSpawnLocation());
        LaserBoxIntroductionArena arena = introductionArena();
        if (arena != null) locations.addAll(arena.preloadLocations());
        return locations;
    }

    private Location spawn(boolean right) {
        if (geometry == null)
            return getGameConfig()
                    .bind(
                            right
                                    ? getGameConfig().getRightSpawnPoint()
                                    : getGameConfig().getLeftSpawnPoint());
        return right ? geometry.rightSpawn() : geometry.leftSpawn();
    }

    private boolean right(UUID id) {
        return rightChampionshipTeam != null && rightChampionshipTeam.getMembers().contains(id);
    }

    private List<Player> players() {
        return getParticipantUniqueIds().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .toList();
    }

    private boolean live() {
        return getGameStageEnum() == GameStageEnum.PROGRESS && round != null && !round.finished();
    }

    private boolean combatLive() {
        return live() || isIntroductionCombat();
    }

    boolean active(Player player) {
        if (isIntroductionCombat())
            return introductionRun.admitted(player)
                    && player.getGameMode() == GameMode.ADVENTURE
                    && round.ready(player.getUniqueId());
        return live()
                && isGameplayParticipant(player)
                && !notInArea(player.getLocation())
                && player.getGameMode() == GameMode.ADVENTURE
                && round.ready(player.getUniqueId());
    }

    boolean isGunSelectionStage() {
        GameStageEnum stage = getGameStageEnum();
        return !isIntroductionPhase()
                && (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN);
    }

    LaserBoxLoadout loadout() {
        return loadout;
    }

    LaserBoxRound round() {
        return round;
    }

    void fireFromLeftClick(Player player) {
        if (!active(player)) return;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        if (gun == LaserGun.SNIPER) fireGun(player, gun);
    }

    boolean holdsRightClickAutomaticGun(Player player) {
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        return gun == LaserGun.SMG || gun == LaserGun.MACHINE;
    }

    void fireFromRightClick(Player player) {
        if (!active(player)) return;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        if (gun == null || gun == LaserGun.SNIPER) return;
        fireGun(player, gun);
    }

    /** Handles the F key fallback for manual reloads (R is not exposed by Bukkit). */
    void reloadFromSwap(Player player) {
        if (!active(player)) return;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        if (gun == null) return;
        if (round.reloading(player.getUniqueId())) {
            startReload(player, gun);
            return;
        }
        if (round.requestReload(player.getUniqueId(), gun)) {
            playReloadStartSound(player);
            startReload(player, gun);
        }
    }

    private void fireHeldRightClick(Player player) {
        if (!active(player)
                || !holdsRightClickAutomaticGun(player)
                || !player.isHandRaised()
                || player.getActiveItemHand() != EquipmentSlot.HAND
                || round.reloading(player.getUniqueId())) return;
        fireGun(player, loadout.gun(player.getInventory().getItemInMainHand()));
    }

    @Override
    protected void prepareArena() {
        loadout.beginRound(roundHistory(LaserChoices.class, LaserChoices::new));
        firstRoundGunSelectionWindow = LaserChoices.showInitialMenu(getExecutionContext());
    }

    @Override
    protected void startFormalPreparation() {
        resetParticipants();
        for (Player player : players()) {
            spawnPlayer(player, false);
            if (firstRoundGunSelectionWindow) loadout.openGunMenu(player);
        }
        announceGamePreparation(LaserBoxMessages.LASER_BOX_START_PREPARATION);
        startFinalCountdown(
                firstRoundGunSelectionWindow ? 15 : 5,
                GameMessages.GAME_LASER_BOX,
                LaserBoxMessages.LASER_BOX_GAME_START_TITLE,
                LaserBoxMessages.LASER_BOX_GAME_START_SUBTITLE,
                this::begin);
    }

    private void begin() {
        firstRoundGunSelectionWindow = false;
        if (geometry == null) {
            geometry =
                    new ReplicatedSpatialLayout<>(
                                    LaserBoxGeometry.from(getGameConfig()),
                                    getGameConfig().getCopyGrid(),
                                    getGameConfig().getCopyCount())
                            .geometry(copyIndex);
        }
        round = new LaserBoxRound();
        matchWinner = null;
        hideNameTags();
        timer = getGameConfig().getTimer();
        supplies =
                new LaserBoxSupplies(
                        geometry.supplyPoints().stream()
                                .map(vector -> vector.toLocation(Bukkit.getWorld(getWorldName())))
                                .toList(),
                        itemKey);
        for (Player player : players()) {
            player.closeInventory();
            spawnPlayer(player, false);
        }
        updateHud();
        eachGameTick(1L, this::tick);
    }

    private void spawnPlayer(Player player, boolean protect) {
        UUID id = player.getUniqueId();
        player.getInventory().clear();
        player.getActivePotionEffects()
                .forEach(effect -> player.removePotionEffect(effect.getType()));
        player.setGameMode(GameMode.ADVENTURE);
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.setFallDistance(0);
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        Location destination =
                isIntroductionCombat() ? introductionRun.respawn(id) : spawn(right(id));
        if (destination != null) player.teleport(destination);
        player.getInventory().setHeldItemSlot(0);
        loadout.spawn(player, isIntroductionCombat());
        if (!isIntroductionCombat()) {
            if (live()) round.beginLife(id);
            ChampionshipTeam team = right(id) ? rightChampionshipTeam : leftChampionshipTeam;
            player.getInventory().setHelmet(team.getHelmet().clone());
            player.getInventory().setChestplate(null);
            player.getInventory().setBoots(null);
        } else {
            player.getInventory().setHelmet(null);
            player.getInventory().setChestplate(null);
            player.getInventory().setLeggings(null);
            player.getInventory().setBoots(null);
        }
        player.setLevel(100);
        player.setExp(1.0F);
        loadout.syncMovementSpeed(player);
        if (protect && round != null) {
            round.protect(id);
            if (!isIntroductionCombat()) syncChestplate(player);
            plugin.getGameManager().getSpectatorManager().resumeParticipant(player, this);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6F, 1.35F);
            LaserCombatMessages.showRespawned(player);
        }
    }

    void use(Player player) {
        if (!active(player) || isIntroductionCombat()) return;
        ItemStack held = player.getInventory().getItemInMainHand();
        String type = loadout.type(held);
        if (type == null) return;
        UUID id = player.getUniqueId();
        if (loadout.selector(type)) {
            loadout.openGunMenu(player);
            return;
        }
        if (type.equals("strike") && strikeCooldown > round.tick()) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("ux-p2.laser-strike-cooldown"));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5F, 0.8F);
            return;
        }
        if (!Set.of("grenade", "strike", "reveal").contains(type)) return;
        switch (type) {
            case "grenade" -> {
                held.setAmount(held.getAmount() - 1);
                Snowball projectile =
                        player.launchProjectile(
                                Snowball.class,
                                player.getEyeLocation().getDirection().multiply(1.1));
                grenades.put(
                        projectile.getUniqueId(), new Grenade(projectile, id, round.tick() + 400));
            }
            case "strike" -> {
                Location origin = player.getLocation();
                List<Player> targets =
                        players().stream()
                                .filter(
                                        enemy ->
                                                active(enemy)
                                                        && right(enemy.getUniqueId()) != right(id))
                                .sorted(
                                        Comparator.comparingDouble(
                                                enemy ->
                                                        enemy.getLocation()
                                                                .distanceSquared(origin)))
                                .limit(2)
                                .toList();
                if (targets.isEmpty()) {
                    CoreMessages.sendActionBar(
                            player, MessageConfig.codeText("ux-p2.laser-strike-no-target"));
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5F, 0.8F);
                    return;
                }
                held.setAmount(held.getAmount() - 1);
                for (Player enemy : targets) {
                    strikes.add(
                            new Strike(
                                    enemy.getLocation().clone(), id, right(id), round.tick() + 15));
                    enemy.playSound(enemy.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1, 2);
                }
                strikeCooldown = round.tick() + 15;
                player.setCooldown(held.getType(), 15);
                player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.65F, 1.35F);
                CoreMessages.sendActionBar(
                        player,
                        MessageConfig.codeText("ux-p2.laser-strike-launched", targets.size()));
            }
            case "reveal" -> {
                held.setAmount(held.getAmount() - 1);
                for (Player enemy : players())
                    if (active(enemy) && right(enemy.getUniqueId()) != right(id))
                        enemy.addPotionEffect(
                                new PotionEffect(
                                        PotionEffectType.GLOWING,
                                        REVEAL_DURATION_TICKS,
                                        0,
                                        false,
                                        false));
                player.playSound(
                        player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8F, 1.25F);
                CoreMessages.sendActionBar(
                        player, MessageConfig.codeText("ux-p2.laser-reveal-launched"));
            }
        }
    }

    private void fireGun(Player player, LaserGun gun) {
        if (round == null || gun == null || !active(player)) return;
        UUID id = player.getUniqueId();
        cancelReloadIfNotHolding(player);
        boolean wasReloading = round.reloading(id);
        LaserWeaponState.FireResult result = round.shoot(id, gun);
        if (result == LaserWeaponState.FireResult.FIRED) {
            fire(player, gun, id, right(id), true);
            loadout.syncAmmoItem(player, gun);
            loadout.syncGunSelection(player);
            showAmmo(player, gun);
            if (!wasReloading && round.reloading(id)) playReloadStartSound(player);
        } else if (result == LaserWeaponState.FireResult.RELOADING) {
            if (!wasReloading) playReloadStartSound(player);
            startReload(player, gun);
        }
    }

    private void playReloadStartSound(Player player) {
        loadout.endAiming(player);
        World world = player.getWorld();
        if (world != null)
            world.playSound(player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_START, 0.85F, 0.9F);
    }

    private void playReloadCompleteSound(Player player) {
        World world = player.getWorld();
        if (world != null)
            world.playSound(player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.9F, 1.05F);
    }

    private void startReload(Player player, LaserGun gun) {
        loadout.endAiming(player);
        int remaining = round.reloadRemaining(player.getUniqueId());
        player.setCooldown(gun.material(), remaining);
        LaserGunItems.showCombatStatus(
                player,
                gun,
                round.ammo(player.getUniqueId(), gun),
                remaining,
                round.protectionRemaining(player.getUniqueId()));
    }

    /** Reloads are interrupted as soon as the reloading gun leaves the player's main hand. */
    private void cancelReloadIfNotHolding(Player player) {
        if (round == null) return;
        UUID id = player.getUniqueId();
        LaserGun reloadingGun = round.reloadGun(id);
        if (reloadingGun == null
                || reloadingGun == loadout.gun(player.getInventory().getItemInMainHand())) return;
        round.cancelReload(id);
        player.setCooldown(reloadingGun.material(), 0);
        CoreMessages.sendActionBar(player, MessageConfig.codeText("ux-p2.laser-reload-cancelled"));
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.45F, 0.75F);
    }

    /** Called from the hotbar event before Bukkit applies the new selected slot. */
    void heldItemChanged(Player player, int newSlot) {
        if (round == null) return;
        UUID id = player.getUniqueId();
        LaserGun reloadingGun = round.reloadGun(id);
        if (reloadingGun == null) return;
        ItemStack next = player.getInventory().getItem(newSlot);
        if (reloadingGun != loadout.gun(next)) {
            round.cancelReload(id);
            player.setCooldown(reloadingGun.material(), 0);
        }
    }

    private void showAmmo(Player player, LaserGun gun) {
        if (round.reloading(player.getUniqueId())) {
            startReload(player, gun);
            return;
        }
        LaserGunItems.showCombatStatus(
                player,
                gun,
                round.ammo(player.getUniqueId(), gun),
                0,
                round.protectionRemaining(player.getUniqueId()));
    }

    private void fire(
            Player shooter, LaserGun gun, UUID owner, boolean onRight, boolean intercept) {
        Set<UUID> ids = new LinkedHashSet<>(getParticipantUniqueIds());
        ids.addAll(getSpectatorUniqueIds());
        Location shotEye = shooter.getEyeLocation();
        List<Player> viewers =
                LaserBeam.viewers(
                        shotEye.getWorld(),
                        shotEye,
                        shotEye.getDirection(),
                        gun.range(),
                        ids.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList());
        LaserBoxRound shootingRound = round;
        long generation = captureGameGeneration();
        LaserShotEngine.fire(
                shooter,
                gun,
                round.burstShot(shooter.getUniqueId()),
                loadout.aiming(shooter),
                new LaserShotEngine.Context() {
                    @Override
                    public boolean current() {
                        return round == shootingRound
                                && captureGameGeneration() == generation
                                && combatLive()
                                && active(shooter);
                    }

                    @Override
                    public boolean collidable(Entity entity) {
                        return entity instanceof Player player && active(player)
                                || intercept && grenades.containsKey(entity.getUniqueId());
                    }

                    @Override
                    public boolean enemy(Player player) {
                        return active(player) && right(player.getUniqueId()) != onRight;
                    }

                    @Override
                    public void beam(World world, Location eye, Vector direction, double distance) {
                        LaserBeam.draw(world, eye, direction, distance, viewers);
                    }

                    @Override
                    public void intercept(Entity entity, Vector point) {
                        Grenade grenade = grenades.remove(entity.getUniqueId());
                        if (grenade == null) return;
                        Location location = entity.getLocation();
                        entity.remove();
                        players().stream()
                                .filter(p -> active(p) && right(p.getUniqueId()) != onRight)
                                .min(
                                        Comparator.comparingDouble(
                                                p -> p.getLocation().distanceSquared(location)))
                                .ifPresent(
                                        p ->
                                                hit(
                                                        p,
                                                        owner,
                                                        onRight,
                                                        false,
                                                        false,
                                                        LaserGun.RIFLE.damage(
                                                                LaserGun.HitRegion.BODY,
                                                                location.distance(
                                                                        p.getEyeLocation())),
                                                        gun,
                                                        LaserGun.HitRegion.BODY,
                                                        false));
                    }

                    @Override
                    public void damage(
                            Player player, double amount, LaserGun.HitRegion region, Vector point) {
                        if (hit(player, owner, onRight, false, false, amount, gun, region, true))
                            LaserImpact.draw(shotEye.getWorld(), point, viewers);
                    }
                });
    }

    private void hit(Player victim, UUID owner, boolean onRight, boolean gas, boolean strike) {
        hit(victim, owner, onRight, gas, strike, 100.0D, null, LaserGun.HitRegion.BODY, false);
    }

    private boolean hit(
            Player victim,
            UUID owner,
            boolean onRight,
            boolean gas,
            boolean strike,
            double amount,
            LaserGun weapon,
            LaserGun.HitRegion hitRegion,
            boolean bullet) {
        boolean introduction = isIntroductionCombat();
        if (!combatLive()
                || !isGameplayParticipant(victim)
                || victim.getGameMode() != GameMode.ADVENTURE
                || !round.ready(victim.getUniqueId())
                || !introduction && !gas && notInArea(victim.getLocation())
                || right(victim.getUniqueId()) == onRight
                || owner != null && !isGameplayParticipant(owner)) return false;
        UUID id = victim.getUniqueId();
        if (round.protectedFromHits(id)) return false;
        if (gas && smoke.contains(victim)) return false;
        if (bullet) {
            loadout.slow(id, round.tick());
            loadout.syncMovementSpeed(victim);
        }
        if (strike && round.shield(id) > 0) {
            round.destroyShield(id);
            syncChestplate(victim);
            victim.setLevel((int) Math.ceil(round.health(id)));
            return false;
        }
        UUID killer = owner != null && getParticipantUniqueIds().contains(owner) ? owner : null;
        LaserBoxRound.DamageResult result =
                round.damage(id, right(id), gas || introduction, killer, amount, !introduction);
        if (result == LaserBoxRound.DamageResult.IGNORED) return false;
        loadout.syncGunSelection(victim);
        if (result == LaserBoxRound.DamageResult.SHIELD) {
            syncChestplate(victim);
            victim.setLevel((int) Math.ceil(round.health(id)));
            victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1, 1);
            return false;
        }
        if (result == LaserBoxRound.DamageResult.DAMAGED) {
            syncChestplate(victim);
            double hp = round.health(id);
            victim.setLevel((int) Math.ceil(hp));
            victim.setExp((float) Math.clamp(hp / 100.0, 0.0, 1.0));
            victim.playHurtAnimation(0F);
            victim.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.7F, 1.0F);
            return true;
        }
        victim.playHurtAnimation(0F);
        Location deathLoc = victim.getLocation();
        if (deathLoc != null && deathLoc.getWorld() != null) {
            deathLoc.getWorld().playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.7F, 1.0F);
            if (hitRegion == LaserGun.HitRegion.HEAD) {
                victim.playSound(deathLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7F, 0.95F);
            }
            deathLoc.getWorld()
                    .spawnParticle(
                            Particle.CLOUD,
                            deathLoc.clone().add(0, 1, 0),
                            10,
                            0.3,
                            0.45,
                            0.3,
                            0.03);
        }
        if (killer != null && !introduction) {
            ChampionshipTeam killerTeam =
                    right(killer) ? rightChampionshipTeam : leftChampionshipTeam;
            LaserKillFeedback.burst(
                    victim,
                    TeamColors.fromHex(killerTeam.getColorCode()),
                    itemKey,
                    hitRegion == LaserGun.HitRegion.HEAD);
        }
        if (!introduction) {
            for (ItemStack stack : victim.getInventory().getContents()) {
                String kind = loadout.type(stack);
                if (kind != null
                        && !kind.equals("ammo")
                        && !loadout.selector(kind)
                        && stack.getType() != Material.SPECTRAL_ARROW
                        && loadout.gun(stack) == null)
                    supplies.drop(victim.getLocation(), stack.clone());
            }
        }
        pickupHints.clear(id);
        victim.getInventory().clear();
        loadout.endAiming(victim);
        victim.setLevel(0);
        victim.setExp(0F);
        victim.removePotionEffect(PotionEffectType.GLOWING);
        plugin.getGameManager().getSpectatorManager().enterParticipantSpectator(victim, this);
        loadout.clearMovementSpeed(victim);
        if (round.respawning(id)) {
            LaserCombatMessages.showDeathBeat(
                    victim,
                    killer == null ? null : CoreMessages.formatPlayerName(plugin, killer),
                    hitRegion == LaserGun.HitRegion.HEAD,
                    Math.max(1, round.respawnRemaining(id)));
        }
        if (killer != null && !introduction) {
            addPlayerPoints(killer, getGameConfig().getKillPoints());
            Player player = Bukkit.getPlayer(killer);
            LaserBoxRound feedbackRound = round;
            long feedbackGeneration = captureGameGeneration();
            if (player != null)
                LaserKillFeedback.play(
                        player,
                        feedbackRound.kills(killer),
                        plugin,
                        () ->
                                captureGameGeneration() == feedbackGeneration
                                        && !isDisposed()
                                        && round == feedbackRound
                                        && !notAreaPlayer(player));
        }
        String weaponName =
                weapon == null
                        ? strike
                                ? LaserEquipmentItems.name("strike")
                                : owner == null
                                        ? MessageConfig.codeText("laser-box-area.hit-1")
                                        : LaserBoxMessages.LASER_BOX_SPECIAL_ATTACK_NAME
                        : LaserGunItems.gunName(weapon);
        String attackerName =
                owner == null
                        ? MessageConfig.codeText("laser-box-area.hit-1")
                        : CoreMessages.formatPlayerName(plugin, owner);
        audience()
                .message(
                        LaserCombatMessages.elimination(
                                hitRegion,
                                attackerName,
                                CoreMessages.formatPlayerName(plugin, victim),
                                weaponName));
        if (!introduction && (round.right() == 0 || round.left() == 0)) endGame();
        return true;
    }

    void landed(Entity projectile) {
        Grenade grenade = grenades.remove(projectile.getUniqueId());
        if (grenade == null) return;
        Location point = projectile.getLocation().clone();
        projectile.remove();
        if (live() && !notInArea(point)) smoke.create(point, grenade.owner(), round.tick());
    }

    boolean owns(Entity entity) {
        return grenades.containsKey(entity.getUniqueId())
                || (supplies != null && supplies.owns(entity))
                || LaserKillFeedback.isKillFirework(entity, itemKey);
    }

    void pickup(Player player, Item item, int remaining) {
        if (supplies == null || !active(player) || !supplies.available(item)) return;
        ItemStack stack = item.getItemStack();
        String kind = loadout.type(stack);
        if ("shield".equals(kind)) {
            if (round.shield(player.getUniqueId()) > 0) return;
            round.shield(player.getUniqueId(), SHIELD_HITS);
            player.setLevel((int) Math.ceil(round.health(player.getUniqueId())));
        } else {
            var leftover = player.getInventory().addItem(stack.clone()).get(0);
            if (leftover != null) {
                if (leftover.getAmount() == stack.getAmount()) return;
                remaining += leftover.getAmount();
            }
        }
        if (remaining > 0) item.setItemStack(stack.asQuantity(remaining));
        else supplies.remove(item);
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1, 1);
        syncChestplate(player);
        var name = stack.effectiveName();
        pickupHints.announce(
                player,
                loadout.selector(kind) ? name : LaserCombatMessages.itemHint(kind, name),
                round.tick());
    }

    private void syncChestplate(Player player) {
        UUID id = player.getUniqueId();
        Material material =
                round != null && round.protectedFromHits(id)
                        ? Material.DIAMOND_CHESTPLATE
                        : round != null && round.shield(id) > 0 ? Material.IRON_CHESTPLATE : null;
        ItemStack chestplate = player.getInventory().getChestplate();
        if (material != null) {
            if (chestplate == null || chestplate.getType() != material)
                player.getInventory().setChestplate(new ItemStack(material));
        } else if (chestplate != null
                && (chestplate.getType() == Material.IRON_CHESTPLATE
                        || chestplate.getType() == Material.DIAMOND_CHESTPLATE)) {
            player.getInventory().setChestplate(null);
        }
    }

    private void tick() {
        if (!live()) return;
        round.advance();
        if (round.tick() % 5 == 0) enforceNameTagsHidden();
        for (Player player : players()) {
            if (!tickPlayer(player, false)) return;
        }
        for (Grenade g : List.copyOf(grenades.values()))
            if (g.expires() <= round.tick() || !g.entity().isValid()) {
                grenades.remove(g.entity().getUniqueId());
                g.entity().remove();
            }
        for (Strike strike : List.copyOf(strikes)) {
            strike.location()
                    .getWorld()
                    .spawnParticle(Particle.ELECTRIC_SPARK, strike.location(), 8, 1, 0.1, 1, 0);
            if (strike.expires() > round.tick()) continue;
            strikes.remove(strike);
            for (Player player : players())
                if (player.getWorld().equals(strike.location().getWorld())
                        && player.getLocation().distanceSquared(strike.location()) <= 2.2 * 2.2)
                    hit(player, strike.owner(), strike.right(), false, true);
            if (!live()) return;
        }
        smoke.tick(round.tick());
        supplies.tick(round.tick());
        if (round.tick() % 20 == 0) {
            timer = Math.max(0, getGameConfig().getTimer() - round.tick() / 20);
            updateHud();
            boolean rightOnline = players().stream().anyMatch(p -> right(p.getUniqueId()));
            boolean leftOnline = players().stream().anyMatch(p -> !right(p.getUniqueId()));
            if (!rightOnline || !leftOnline) {
                if (rightOnline != leftOnline) round.forfeit(!rightOnline);
                endGame();
            } else if (timer == 0) endGame();
        }
    }

    private void tickIntroduction() {
        if (introductionRun == null || !introductionRun.current() || round == null) return;
        round.advance();
        for (Player player : introductionRun.participants()) {
            if (!tickPlayer(player, true)) return;
        }
    }

    private boolean tickPlayer(Player player, boolean teaching) {
        UUID id = player.getUniqueId();
        if (round.respawn(id)) spawnPlayer(player, true);
        else if (teaching && introductionRun.needsSpawn(player)) {
            spawnPlayer(player, false);
            introductionRun.markSpawned(player);
        } else if (round.respawning(id)) {
            int remaining = round.respawnRemaining(id);
            if (remaining > 0 && remaining % 20 == 0 && remaining <= 60) {
                LaserCombatMessages.showRespawn(player, remaining);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35F, 1.2F);
            }
        }
        loadout.syncGunSelection(player);
        cancelReloadIfNotHolding(player);
        loadout.syncAiming(player);
        fireHeldRightClick(player);

        if (teaching ? !isIntroductionCombat() : !live()) return false;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        LaserGun reloadingGun = round.reloadGun(id);
        if (reloadingGun != null && reloadingGun == gun && round.completeReload(id, gun)) {
            player.setCooldown(reloadingGun.material(), 0);
            loadout.syncAmmoItem(player, reloadingGun);
            playReloadCompleteSound(player);
            LaserCombatMessages.showReloadComplete(player, reloadingGun);
        } else if (reloadingGun != null && reloadingGun == gun && round.tick() % 10 == 0)
            startReload(player, reloadingGun);
        if (!teaching) syncChestplate(player);
        loadout.syncMovementSpeed(player);
        if (teaching) {
            if (!introductionRun.contains(player) && !round.respawning(id))
                hit(player, null, !right(id), true, false);
            return isIntroductionCombat();
        }
        if (active(player) && round.tick() % 10 == 0 && !pickupHints.refresh(player, round.tick()))
            LaserGunItems.showCombatStatus(
                    player,
                    gun,
                    gun == null ? 0 : round.ammo(id, gun),
                    round.reloadRemaining(id),
                    round.protectionRemaining(id));
        return true;
    }

    private void updateHud() {
        String title =
                LaserBoxMessages.LASER_BOX_BOSS_BAR
                        .replace("%right_team%", rightChampionshipTeam.getColoredName())
                        .replace("%left_team%", leftChampionshipTeam.getColoredName())
                        .replace("%right%", Integer.toString(getRightProgress()))
                        .replace("%left%", Integer.toString(getLeftProgress()))
                        .replace("%time%", CoreMessages.bossBarTime(timer));
        timerBar.show(title, timer, getGameConfig().getTimer());
    }

    @Override
    public void endGame() {
        GameStageEnum stage = getGameStageEnum();
        if (stage == GameStageEnum.WAITING || stage == GameStageEnum.END) return;
        // Stop commands can arrive before the live round exists. Finish the lifecycle here so
        // a preparation/countdown task cannot leave the instance half-started.
        if (stage != GameStageEnum.PROGRESS || round == null) {
            cleanup();
            beginPostGameSettlement();

            completePostGame(false);
            return;
        }
        if (!round.finish()) return;
        cleanup();
        String resultMessage = null;
        if (isSettlementAllowed()) {
            ChampionshipTeam winner =
                    round.right() > round.left()
                            ? rightChampionshipTeam
                            : round.left() > round.right() ? leftChampionshipTeam : null;
            matchWinner = winner;
            if (winner != null)
                addPlayerPointsToAllTeamMembers(winner, getGameConfig().getWinPoints());
            else {
                addPlayerPointsToAllTeamMembers(
                        rightChampionshipTeam, getGameConfig().getDrawPoints());
                addPlayerPointsToAllTeamMembers(
                        leftChampionshipTeam, getGameConfig().getDrawPoints());
            }
            resultMessage =
                    winner == null
                            ? LaserBoxMessages.LASER_BOX_DRAW
                            : LaserBoxMessages.LASER_BOX_WINNER.replace(
                                    "%team%", winner.getColoredName());
        }

        beginPostGameSettlement();

        resetParticipants();
        setParticipantMode(GameMode.ADVENTURE);
        String finalResultMessage = resultMessage;
        finishGameSettlement(
                () -> {
                    if (finalResultMessage != null) audience().message(finalResultMessage);
                    announceGameEnd(
                            LaserBoxMessages.LASER_BOX_END_TITLE,
                            LaserBoxMessages.LASER_BOX_END_SUBTITLE
                                    .replace("%right%", Integer.toString(getRightProgress()))
                                    .replace("%left%", Integer.toString(getLeftProgress())));
                });
    }

    /** Winner of the most recently settled match; {@code null} means a draw or no result. */
    @Override
    public ChampionshipTeam getMatchWinner() {
        return matchWinner;
    }

    private void cleanup() {
        if (round != null) round.finish();
        if (introductionTick != null) introductionTick.cancel();
        introductionTick = null;
        if (introductionRun != null) introductionRun.close();
        introductionRun = null;
        grenades.values().forEach(g -> g.entity().remove());
        grenades.clear();
        smoke.clear();
        strikes.clear();
        if (supplies != null) supplies.clear();
        supplies = null;
        pickupHints.clear();
        strikeCooldown = 0;
        for (Player player : players()) {
            LaserGunMenu.closeOpen(this, player);
            loadout.clearMovementSpeed(player);
            for (LaserGun gun : LaserGun.values()) player.setCooldown(gun.material(), 0);
            ItemStack chestplate = player.getInventory().getChestplate();
            if (chestplate != null
                    && (chestplate.getType() == Material.IRON_CHESTPLATE
                            || chestplate.getType() == Material.DIAMOND_CHESTPLATE))
                player.getInventory().setChestplate(null);
        }
        loadout.resetEffects();
        firstRoundGunSelectionWindow = false;
        restoreNameTags();
    }

    private void hideNameTags() {
        restoreNameTags();
        nameTags = new LaserNameTags(plugin);
        nameTags.refresh(getParticipantUniqueIds());
    }

    private void enforceNameTagsHidden() {
        if (nameTags != null) nameTags.refresh(getParticipantUniqueIds());
    }

    private void restoreNameTags() {
        if (nameTags != null) nameTags.close();
        nameTags = null;
    }

    @Override
    public void resetArea() {
        cleanup();
        loadout.endRound();
        round = null;
        timer = 0;
    }

    @Override
    public void dispose() {
        cleanup();
        loadout.endRound();
        super.dispose();
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        if (notAreaPlayer(event.getPlayer()) || round == null) return;
        loadout.clearMovementSpeed(event.getPlayer());
        UUID id = event.getPlayer().getUniqueId();
        pickupHints.clear(id);
        if (nameTags != null) nameTags.remove(id);
        if (introductionRun != null) introductionRun.disconnected(id);
        loadout.endAiming(event.getPlayer());
        round.disconnect(id);
        LaserGunMenu.closeOpen(this, event.getPlayer());
        grenades.values()
                .removeIf(
                        g -> {
                            if (!g.owner().equals(id)) return false;
                            g.entity().remove();
                            return true;
                        });
        smoke.forget(id);
        strikes.removeIf(s -> s.owner().equals(id));
    }

    @Override
    public void handlePlayerJoin(Player p) {
        if (notAreaPlayer(p)) return;
        loadout.clearMovementSpeed(p);
        if (isIntroductionPhase()) {
            if (introductionRun != null) {
                introductionRun.disconnected(p.getUniqueId());
                p.teleport(introductionRun.respawn(p.getUniqueId()));
            } else p.teleport(getPreparationTeleportLocation(getSpectatorSpawnLocation()));
            return;
        }
        if (live()) {
            round.disconnect(p.getUniqueId());
            p.getInventory().clear();
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(p, this, getSpectatorSpawnLocation());
        } else if (getGameStageEnum() == GameStageEnum.COUNTDOWN
                || getGameStageEnum() == GameStageEnum.PREPARATION) spawnPlayer(p, false);
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        if (notAreaPlayer(event.getEntity())) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.deathMessage(null);
        Player player = event.getEntity();
        pickupHints.clear(player.getUniqueId());
        if (live()) {
            round.disconnect(player.getUniqueId());
            LaserGunMenu.closeOpen(this, player);
        }
        loadout.clearMovementSpeed(player);
        player.getInventory().setChestplate(null);
        if (isIntroductionCombat()) {
            round.disconnect(player.getUniqueId());
            introductionRun.disconnected(player.getUniqueId());
            player.setRespawnLocation(introductionRespawn(player), true);
            var lesson = introductionRun;
            scheduleParticipantRecovery(
                    player,
                    () -> {
                        if (introductionRun == lesson && isIntroductionCombat())
                            player.spigot().respawn();
                    },
                    1L);
        } else player.setRespawnLocation(getSpectatorSpawnLocation(), true);
    }

    void boundary(Player player) {
        if (isIntroductionCombat()) {
            if (!isIntroductionParticipant(player) || introductionRun.contains(player)) return;
            if (round.respawning(player.getUniqueId())) {
                Location spawn = introductionRespawn(player);
                if (spawn != null) player.teleport(spawn);
            } else hit(player, null, !right(player.getUniqueId()), true, false);
            return;
        }
        if (!live() || notAreaPlayer(player) || !notInArea(player.getLocation())) return;
        if (round.respawning(player.getUniqueId())) {
            player.teleport(getSpectatorSpawnLocation());
            return;
        }
        hit(player, null, !right(player.getUniqueId()), true, false);
        player.teleport(spawn(right(player.getUniqueId())));
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        sidebar.matchup(getRightChampionshipTeam(), getLeftChampionshipTeam());
        sidebar.put("laserbox.right-progress", Integer.toString(getRightProgress()));
        sidebar.put("laserbox.left-progress", Integer.toString(getLeftProgress()));
        sidebar.put("laserbox.kills", spectator ? "-" : Integer.toString(getPlayerKills(viewer)));
    }

    @Override
    public void validateStartTarget() {
        getGameConfig().validate();
    }
}
