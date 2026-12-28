package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.core.game.venue.PairedCopyVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunMenu;
import ink.ziip.championshipscore.games.laser.presentation.LaserNameTags;
import ink.ziip.championshipscore.games.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.geometry.LaserBoxGeometry;
import ink.ziip.championshipscore.games.laserbox.presentation.LaserBoxOutlines;
import ink.ziip.championshipscore.games.laserbox.presentation.LaserBoxSidebar;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;
import java.util.Objects;

/**
 * One paired run. All combat, particles and cleanup are owned by this instance on the server
 * thread.
 */
public class LaserBoxSession extends PairedMatchSession<LaserBoxConfig> {
    private final LaserBoxCombat combat = new LaserBoxCombat(this, plugin);

    private static final int REVEAL_DURATION_TICKS = 70;

    final LaserBoxLoadout loadout;
    final NamespacedKey itemKey;
    final Map<UUID, Grenade> grenades = new HashMap<>();
    final LaserBoxSmoke smoke = new LaserBoxSmoke();
    private final List<Strike> strikes = new ArrayList<>();

    final GamePickup.Hints pickupHints = new GamePickup.Hints();
    LaserBoxRound round;
    private LaserBoxIntroductionRun introductionRun;
    private String resultMessage;
    private ChampionshipTeam matchWinner;
    private RoundTasks.Handle introductionTick;
    private boolean firstRoundGunSelectionWindow;
    private int timer;
    private int strikeCooldown;
    LaserBoxSupplies supplies;
    private final int copyIndex;
    private LaserBoxGeometry geometry;
    private LaserNameTags nameTags;
    private final LaserBoxOutlines outlines;

    record Grenade(Snowball entity, UUID owner, int expires) {}

    private record Strike(Location location, UUID owner, boolean right, int expires) {}

    private final LaserBoxEvents bindings = new LaserBoxEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public LaserBoxSession(SessionContext<LaserBoxConfig> request) {
        super(request);
        copyIndex = slot.getCopyIndex();
        introductionEnabled = request.introductionEnabled();
        itemKey = new NamespacedKey(plugin, "laserbox-item");
        loadout = new LaserBoxLoadout(this, plugin, itemKey);
        outlines = new LaserBoxOutlines(plugin);
    }

    private final boolean introductionEnabled;

    @Override
    public int remainingSeconds() {
        return timer;
    }

    public int getRightProgress() {
        return round == null ? config.games().laserBox().rules().initialSideScore() : round.right();
    }

    public int getLeftProgress() {
        return round == null ? config.games().laserBox().rules().initialSideScore() : round.left();
    }

    public int getPlayerKills(UUID player) {
        return round == null ? 0 : round.kills(player);
    }

    private LaserBoxIntroductionSession lesson;

    private void bindLesson() {
        if (!introductionEnabled) return;
        lesson =
                plugin.getGameManager()
                        .manager(GameModule.LASER_BOX)
                        .demandIntroduction(slot.getWorld());
    }

    public boolean usesLesson(LaserBoxIntroductionSession arena) {
        return lesson == arena;
    }

    private void releaseLesson() {
        geometry = null;
        var previous = lesson;
        lesson = null;
        if (previous != null)
            plugin.getGameManager().manager(GameModule.LASER_BOX).releaseIntroduction(previous);
    }

    public boolean isIntroductionCombat() {
        return slot.isIntroductionPhase() && introductionRun != null && round != null;
    }

    boolean isIntroductionParticipant(Player player) {
        return introductionRun != null && introductionRun.admitted(player);
    }

    boolean isIntroductionRosterParticipant(Player player) {
        if (player == null
                || slot.notAreaPlayer(player)
                || plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) != slot)
            return false;
        return player.getGameMode() == GameMode.ADVENTURE
                || round != null && round.respawning(player.getUniqueId());
    }

    public void teleportLessonParticipants() {
        for (Player player : players()) {
            if (introductionRun == null || !introductionRun.current()) return;
            if (slot.isCurrentParticipantConnection(slot.captureGameGeneration(), player)) {
                var at = introductionRespawn(player);
                if (at == null
                        || !player.teleport(at)
                        || introductionRun == null
                        || !introductionRun.contains(player))
                    throw new IllegalStateException("Laser lesson arrival failed");
            }
        }
    }

    public Location introductionRespawn(Player player) {
        return introductionRun == null
                ? spectatorSpawn()
                : introductionRun.respawn(player.getUniqueId());
    }

    @Override
    public Location lessonSpawn() {
        if (introductionRun != null && !participants().isEmpty())
            return introductionRun.respawn(participants().iterator().next());
        LaserBoxIntroductionSession arena = lesson;
        if (arena != null && arena.availableTo(this)) return arena.spectatorSpawn();
        return null;
    }

    @Override
    public boolean interactiveIntroduction() {
        LaserBoxIntroductionSession arena = lesson;
        return arena != null && arena.availableTo(this);
    }

    @Override
    public void onIntroductionStarted() {
        LaserBoxIntroductionSession arena = lesson;
        introductionRun = arena == null ? null : arena.begin(this, bindings);
        if (introductionRun == null) return;
        round =
                new LaserBoxRound(
                        config.games().laserBox().rules().initialSideScore(),
                        ServerTickClock.SERVER);
        timer = slot.introductionSeconds();
        audience.title(
                "<highlight><bold>" + slot.getGameTypeEnum().toString(),
                "<muted>" + slot.getGameTypeEnum().englishName(),
                100);

        audience.introduce();
        introductionTick =
                roundTasks().repeat(GameStageEnum.PREPARATION, 1L, 1L, this::tickIntroduction);
    }

    @Override
    public void onIntroductionStopped() {
        outlines.clear();
        for (Player player : players()) kits.clear(player);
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
    protected void onWorldsReady() {
        bindLesson();
        config.validate();
        geometry =
                new ReplicatedSpatialLayout<>(
                                LaserBoxGeometry.from(config),
                                config.getCopyGrid(),
                                config.getCopyCount())
                        .geometry(copyIndex);
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> locations = new ArrayList<>(super.preloadLocations());
        LaserBoxIntroductionSession arena = lesson;
        if (arena != null) locations.addAll(arena.preloadLocations());
        return locations;
    }

    private Location spawn(boolean right) {
        if (geometry == null)
            return config.bind(right ? config.getRightSpawnPoint() : config.getLeftSpawnPoint());
        return right ? geometry.rightSpawn() : geometry.leftSpawn();
    }

    boolean right(UUID id) {
        return rightTeam() != null && rightTeam().getMembers().contains(id);
    }

    List<Player> players() {
        return participants().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList();
    }

    private boolean live() {
        return stage() == GameStageEnum.PROGRESS && round != null && !round.finished();
    }

    boolean combatLive() {
        return live() || isIntroductionCombat();
    }

    boolean active(Player player) {
        if (isIntroductionCombat())
            return isGameplayParticipant(player)
                    && introductionRun.admitted(player)
                    && introductionRun.contains(player)
                    && player.getGameMode() == GameMode.ADVENTURE
                    && round.ready(player.getUniqueId());
        return live()
                && isGameplayParticipant(player)
                && !slot.notInArea(player.getLocation())
                && player.getGameMode() == GameMode.ADVENTURE
                && round.ready(player.getUniqueId());
    }

    boolean isGunSelectionStage() {
        GameStageEnum stage = stage();
        return !slot.isIntroductionPhase()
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
        if (gun == LaserGun.SNIPER) combat.fireGun(player, gun);
    }

    boolean holdsRightClickAutomaticGun(Player player) {
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        return gun == LaserGun.SMG || gun == LaserGun.MACHINE;
    }

    void fireFromRightClick(Player player) {
        if (!active(player)) return;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        if (gun == null || gun == LaserGun.SNIPER) return;
        combat.fireGun(player, gun);
    }

    /** Handles the F key fallback for manual reloads (R is not exposed by Bukkit). */
    void reloadFromSwap(Player player) {
        if (!active(player)) return;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        if (gun == null) return;
        if (round.reloading(player.getUniqueId())) {
            combat.startReload(player, gun);
            return;
        }
        if (round.requestReload(player.getUniqueId(), gun)) {
            combat.playReloadStartSound(player);
            combat.startReload(player, gun);
        }
    }

    private void fireHeldRightClick(Player player) {
        if (!active(player)
                || !holdsRightClickAutomaticGun(player)
                || !player.isHandRaised()
                || player.getActiveItemHand() != EquipmentSlot.HAND
                || round.reloading(player.getUniqueId())) return;
        combat.fireGun(player, loadout.gun(player.getInventory().getItemInMainHand()));
    }

    @Override
    public void prepareArena() {
        loadout.beginRound(slot.roundHistory(LaserChoices.class, LaserChoices::new));
        firstRoundGunSelectionWindow = LaserChoices.showInitialMenu(context);
    }

    @Override
    public void prepareBout(int index) {
        recovery.resetParticipants();
        for (Player player : players()) {
            spawnPlayer(player, false);
            if (firstRoundGunSelectionWindow) loadout.openGunMenu(player);
        }
        audience.preparation(LaserBoxMessages.LASER_BOX_START_PREPARATION);
        startFinalCountdown(
                firstRoundGunSelectionWindow ? 15 : 5,
                slot.getGameTypeEnum().toString(),
                LaserBoxMessages.LASER_BOX_GAME_START_TITLE,
                LaserBoxMessages.LASER_BOX_GAME_START_SUBTITLE,
                this::begin);
    }

    private void begin() {
        bindings.progress(phaseEvents(GameStageEnum.PROGRESS));
        firstRoundGunSelectionWindow = false;
        round =
                new LaserBoxRound(
                        config.games().laserBox().rules().initialSideScore(),
                        ServerTickClock.SERVER);
        matchWinner = null;
        hideNameTags();
        timer = config.getTimer();
        supplies =
                new LaserBoxSupplies(
                        geometry.supplyPoints().stream()
                                .map(
                                        vector ->
                                                vector.toLocation(
                                                        Bukkit.getWorld(slot.getWorldName())))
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
        var life = round;
        var lessonRun = introductionRun;
        respawns.restore(
                player,
                () -> {
                    // Initial admission and rejoin already teleported directly onto a lesson pad.
                    if (!protect && lessonRun != null && lessonRun.contains(player)) return true;
                    Location destination =
                            lessonRun == null
                                    ? spawn(right(player.getUniqueId()))
                                    : lessonRun.respawn(player.getUniqueId());
                    return destination != null
                            && player.teleport(destination)
                            && round == life
                            && introductionRun == lessonRun
                            && (lessonRun == null || lessonRun.contains(player));
                },
                GameMode.ADVENTURE,
                () -> {
                    if (round != life || introductionRun != lessonRun) return;
                    if (protect && !life.respawn(player.getUniqueId())) return;
                    equipSpawn(player, protect);
                    if (lessonRun != null) lessonRun.markSpawned(player);
                });
    }

    private void equipSpawn(Player player, boolean protect) {
        UUID id = player.getUniqueId();
        kits.clear(player);
        player.getActivePotionEffects()
                .forEach(effect -> player.removePotionEffect(effect.getType()));
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.getInventory().setHeldItemSlot(0);
        loadout.spawn(player, isIntroductionCombat());
        if (!isIntroductionCombat() && live()) round.beginLife(id);
        // Leather boots would let players walk on the powder-snow smoke, so they stay off.
        kits.armor(player, team(id), KitAndEquipmentTrait.Armor.HELMET_AND_LEGGINGS);
        syncChestplate(player);
        player.setLevel(100);
        player.setExp(1.0F);
        loadout.syncMovementSpeed(player);
        if (protect && round != null) {
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.3F, 1.35F);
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
                    player, MessageConfig.codeText("games.LaserBox.strike-cooldown"));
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
                            player, MessageConfig.codeText("games.LaserBox.strike-no-target"));
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5F, 0.8F);
                    return;
                }
                held.setAmount(held.getAmount() - 1);
                for (Player enemy : targets) {
                    strikes.add(
                            new Strike(
                                    enemy.getLocation().clone(), id, right(id), round.tick() + 15));
                    enemy.playSound(enemy.getLocation(), Sound.ENTITY_TNT_PRIMED, .8F, 1.2F);
                }
                strikeCooldown = round.tick() + 15;
                player.setCooldown(held.getType(), 15);
                player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.65F, 1.35F);
                CoreMessages.sendActionBar(
                        player,
                        MessageConfig.codeText("games.LaserBox.strike-launched", targets.size()));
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
                        player, MessageConfig.codeText("games.LaserBox.reveal-launched"));
            }
        }
    }

    private void playReloadCompleteSound(Player player) {
        World world = player.getWorld();
        if (world != null)
            world.playSound(player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.28F, 1.05F);
    }

    /** Called from the hotbar event before Bukkit applies the new selected slot. */
    void heldItemChanged(Player player, int newSlot) {
        if (round == null) return;
        UUID id = player.getUniqueId();
        if (isIntroductionCombat() && active(player)) {
            var gun = loadout.gun(player.getInventory().getItem(newSlot));
            if (gun != null) {
                round.practiceGun(id, gun);
                loadout.syncAmmoItem(player, gun);
            }
        }
        LaserGun reloadingGun = round.reloadGun(id);
        if (reloadingGun == null) return;
        ItemStack next = player.getInventory().getItem(newSlot);
        if (reloadingGun != loadout.gun(next)) {
            round.cancelReload(id);
            player.setCooldown(reloadingGun.material(), 0);
        }
    }

    void landed(Entity projectile) {
        Grenade grenade = grenades.remove(projectile.getUniqueId());
        if (grenade == null) return;
        Location point = projectile.getLocation().clone();
        projectile.remove();
        if (live() && !slot.notInArea(point)) smoke.create(point, grenade.owner(), round.tick());
    }

    boolean owns(Entity entity) {
        return grenades.containsKey(entity.getUniqueId())
                || (supplies != null && supplies.owns(entity));
    }

    void pickup(Player player, Item item, int remaining) {
        if (supplies == null || !active(player) || !supplies.available(item)) return;
        ItemStack stack = item.getItemStack();
        String kind = loadout.type(stack);
        if ("shield".equals(kind)) {
            if (round.shield(player.getUniqueId()) > 0) return;
            round.shield(player.getUniqueId(), config.games().laserBox().rules().shieldHits());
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
        SoundCueProfile.step().play(player);
        syncChestplate(player);
        var name = stack.effectiveName();
        pickupHints.announce(
                player,
                loadout.selector(kind) ? name : LaserCombatMessages.itemHint(kind, name),
                round.tick());
    }

    /** Protection and shields replace the team chestplate; helmet and leggings stay in colour. */
    void syncChestplate(Player player) {
        UUID id = player.getUniqueId();
        Material material =
                round != null && round.protectedFromHits(id)
                        ? Material.DIAMOND_CHESTPLATE
                        : round != null && round.shield(id) > 0
                                ? Material.IRON_CHESTPLATE
                                : Material.LEATHER_CHESTPLATE;
        ItemStack chestplate = player.getInventory().getChestplate();
        if (chestplate != null && chestplate.getType() == material) return;
        player.getInventory()
                .setChestplate(
                        material == Material.LEATHER_CHESTPLATE
                                ? team(id).getChestPlate()
                                : new ItemStack(material));
    }

    private ChampionshipTeam team(UUID id) {
        return right(id) ? rightTeam() : leftTeam();
    }

    /** Runs twice a second so respawned or newly tracked teammates regain their outline. */
    private void syncOutlines(Collection<Player> players) {
        if (round.tick() % 10 != 0) return;
        outlines.sync(
                players,
                (viewer, target) ->
                        right(viewer.getUniqueId()) == right(target.getUniqueId())
                                && active(target));
    }

    private void tick() {
        if (!live()) return;
        round.advance();
        if (round.tick() % 5 == 0) enforceNameTagsHidden();
        for (Player player : players()) {
            if (!tickPlayer(player, false)) return;
        }
        syncOutlines(players());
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
                    combat.hit(player, strike.owner(), strike.right(), false, true);
            if (!live()) return;
        }
        smoke.tick(round.tick());
        supplies.tick(round.tick());
        if (round.tick() % 20 == 0) {
            timer = Math.max(0, config.getTimer() - round.tick() / 20);
            updateHud();
            boolean rightOnline = players().stream().anyMatch(p -> right(p.getUniqueId()));
            boolean leftOnline = players().stream().anyMatch(p -> !right(p.getUniqueId()));
            if (!rightOnline || !leftOnline) {
                if (rightOnline != leftOnline) round.forfeit(!rightOnline);
                finishBout();
            } else if (timer == 0) finishBout();
        }
    }

    private void tickIntroduction() {
        if (introductionRun == null || !introductionRun.current() || round == null) return;
        round.advance();
        for (Player player : introductionRun.participants()) {
            if (!tickPlayer(player, true)) return;
        }
        syncOutlines(players());
    }

    private boolean tickPlayer(Player player, boolean teaching) {
        UUID id = player.getUniqueId();
        if (round.respawning(id) && round.respawnRemaining(id) == 0) spawnPlayer(player, true);
        else if (round.respawning(id)) {
            int remaining = round.respawnRemaining(id);
            if (remaining > 0 && remaining % 20 == 0 && remaining <= 60) {
                LaserCombatMessages.showRespawn(player, remaining);
                SoundCueProfile.timer().play(player);
            }
        } else if (teaching && introductionRun.needsSpawn(player)) {
            spawnPlayer(player, false);
            if (introductionRun == null || introductionRun.needsSpawn(player)) return true;
        }
        if (!isGameplayParticipant(player)) return true;
        round.stance().sample(player, round.tick());
        loadout.syncGunSelection(player);
        combat.cancelReloadIfNotHolding(player);
        loadout.syncAiming(player);
        fireHeldRightClick(player);

        if (teaching ? !isIntroductionCombat() : !live()) return false;
        LaserGun gun = loadout.gun(player.getInventory().getItemInMainHand());
        LaserGun reloadingGun = round.reloadGun(id);
        if (reloadingGun != null && reloadingGun == gun && round.completeReload(id, gun)) {
            player.setCooldown(reloadingGun.material(), 0);
            loadout.syncAmmoItem(player, reloadingGun);
            playReloadCompleteSound(player);
        } else if (reloadingGun != null && reloadingGun == gun && round.tick() % 10 == 0)
            combat.startReload(player, reloadingGun);
        syncChestplate(player);
        loadout.syncMovementSpeed(player);
        if (teaching) {
            if (!introductionRun.contains(player) && !round.respawning(id))
                combat.hit(player, null, !right(id), true, false);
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
                        .replace("%right_team%", rightTeam().getColoredName())
                        .replace("%left_team%", leftTeam().getColoredName())
                        .replace("%right%", Integer.toString(getRightProgress()))
                        .replace("%left%", Integer.toString(getLeftProgress()))
                        .replace("%time%", CoreMessages.bossBarTime(timer));
        timerBar.show(title, timer, config.getTimer());
    }

    @Override
    protected void beforeSettlement() {
        GameStageEnum stage = stage();

        // Stop commands can arrive before the live round exists. Finish the lifecycle here so
        // a preparation/countdown task cannot leave the instance half-started.
        if (stage != GameStageEnum.PROGRESS || round == null) {
            abortAndReset();
            return;
        }
        if (!round.finish()) return;
        cleanup();

        ChampionshipTeam winner =
                round.right() > round.left()
                        ? rightTeam()
                        : round.left() > round.right() ? leftTeam() : null;
        matchWinner = winner;
        if (winner != null)
            slot.addPlayerPointsToAllTeamMembers(winner, config.games().laserBox().scoring().win());
        else {
            slot.addPlayerPointsToAllTeamMembers(
                    rightTeam(), config.games().laserBox().scoring().draw());
            slot.addPlayerPointsToAllTeamMembers(
                    leftTeam(), config.games().laserBox().scoring().draw());
        }
        resultMessage =
                winner == null
                        ? LaserBoxMessages.LASER_BOX_DRAW
                        : LaserBoxMessages.LASER_BOX_WINNER.replace(
                                "%team%", winner.getColoredName());
    }

    @Override
    protected void publishResult() {
        if (resultMessage != null) audience.message(resultMessage);
        audience.end(
                LaserBoxMessages.LASER_BOX_END_TITLE,
                LaserBoxMessages.LASER_BOX_END_SUBTITLE
                        .replace("%right%", Integer.toString(getRightProgress()))
                        .replace("%left%", Integer.toString(getLeftProgress())));
    }

    /** Winner of the most recently settled match; {@code null} means a draw or no result. */
    @Override
    public ChampionshipTeam getMatchWinner() {
        return matchWinner;
    }

    private void cleanup() {
        outlines.clear();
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
            var owner = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
            if (owner != null && owner != slot) continue;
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

    @Override
    public void showSpectatorOverlay(Player viewer) {
        if (nameTags != null) nameTags.showSpectator(viewer);
    }

    @Override
    public void clearSpectatorOverlay(Player viewer) {
        if (nameTags != null) nameTags.restore(viewer.getUniqueId());
    }

    private void hideNameTags() {
        restoreNameTags();
        nameTags = new LaserNameTags(plugin, slot, teams());
        nameTags.refresh(participants());
    }

    private void enforceNameTagsHidden() {
        if (nameTags != null) nameTags.refresh(participants());
    }

    private void restoreNameTags() {
        if (nameTags != null) nameTags.close();
        nameTags = null;
    }

    @Override
    public void resetArena() {
        cleanup();
        loadout.endRound();
        round = null;
        timer = 0;
    }

    @Override
    protected void onClose() {
        restoreNameTags();
        try {
            if (slot.isDisposed()) resetArena();
        } finally {
            releaseLesson();
        }
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        if (slot.notAreaPlayer(event.getPlayer()) || round == null) return;
        loadout.clearMovementSpeed(event.getPlayer());
        UUID id = event.getPlayer().getUniqueId();
        pickupHints.clear(id);
        if (nameTags != null) nameTags.remove(id);
        outlines.forget(id);
        if (introductionRun != null) introductionRun.disconnected(id);
        loadout.endAiming(event.getPlayer());
        if (combatLive()) round.disconnect(id);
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
        if (slot.notAreaPlayer(p)) return;
        loadout.clearMovementSpeed(p);
        if (combatLive()) {
            UUID id = p.getUniqueId();
            if (introductionRun != null) introductionRun.disconnected(id);
            if (!round.respawning(id)) {
                spawnPlayer(p, false);
                return;
            }
            kits.clear(p);
            respawns.sideline(
                    p,
                    SidelineReason.RESPAWNING,
                    introductionRun == null ? spectatorSpawn() : introductionRespawn(p));
            if (round.respawning(id) && round.respawnRemaining(id) == 0) spawnPlayer(p, true);
        } else if (slot.isIntroductionPhase()) {
            p.teleport(slot.getPreparationTeleportLocation(spectatorSpawn()));
        } else if (stage() == GameStageEnum.COUNTDOWN || stage() == GameStageEnum.PREPARATION)
            spawnPlayer(p, false);
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        if (slot.notAreaPlayer(event.getEntity())) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.deathMessage(null);
        Player player = event.getEntity();
        pickupHints.clear(player.getUniqueId());
        boolean diedLive = live();
        if (diedLive) {
            round.disconnect(player.getUniqueId());
            LaserGunMenu.closeOpen(this, player);
        }
        loadout.clearMovementSpeed(player);
        player.getInventory().setChestplate(null);
        if (isIntroductionCombat()) {
            round.disconnect(player.getUniqueId());
            introductionRun.disconnected(player.getUniqueId());
        }
        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    if (isIntroductionCombat()) return;
                    if (diedLive && live()) {
                        kits.clear(player);
                        respawns.sideline(player, SidelineReason.RESPAWNING, spectatorSpawn());
                    } else if (live()) spawnPlayer(player, false);
                    else handlePlayerJoin(player);
                });
    }

    void boundary(Player player) {
        if (isIntroductionCombat()) {
            if (!isIntroductionParticipant(player) || introductionRun.contains(player)) return;
            if (round.respawning(player.getUniqueId())) {
                Location spawn = introductionRespawn(player);
                if (spawn != null) player.teleport(spawn);
            } else combat.hit(player, null, !right(player.getUniqueId()), true, false);
            return;
        }
        if (!live() || !isGameplayParticipant(player) || !slot.notInArea(player.getLocation()))
            return;
        if (round.respawning(player.getUniqueId())) {
            player.teleport(spectatorSpawn());
            return;
        }
        combat.hit(player, null, !right(player.getUniqueId()), true, false);
        player.teleport(spawn(right(player.getUniqueId())));
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        LaserBoxSidebar.contribute(this, sidebar);
    }

    public static PairedCopyVenue venue(LaserBoxConfig config, int index) {
        var spawns =
                java.util.Arrays.asList(
                        config.bind(config.getRightSpawnPoint()),
                        config.bind(config.getLeftSpawnPoint()));
        var source =
                new SingleArenaVenue(
                        spawns, config.bind(config.getSpectatorSpawnPoint()), config::contains);
        return new PairedCopyVenue(source, config.getCopyGrid(), index);
    }
}
