package ink.ziip.championshipscore.games.decarnival.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.DragonEggCarnivalMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.decarnival.presentation.DragonEggCarnivalSidebar;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import lombok.Getter;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.boss.DragonBattle;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class DragonEggCarnivalSession extends PairedMatchSession<DragonEggCarnivalConfig> {
    static final int VANILLA_PLATFORM_X = 100;
    static final int MIRRORED_PLATFORM_X = -100;
    static final int PLATFORM_FLOOR_Y = 48;
    static final int PLATFORM_RADIUS = 2;
    static final int PLATFORM_AIR_HEIGHT = 3;

    static final Set<String> VICTORY_ADVANCEMENTS =
            Set.of("end/kill_dragon", "end/dragon_egg", "end/enter_end_gateway");

    private enum RewardEnchant {
        SHARPNESS(MessageConfig.codeText("games.DragonEggCarnival.enchantments.sharpness")),
        PROTECTION(MessageConfig.codeText("games.DragonEggCarnival.enchantments.protection")),
        POWER(MessageConfig.codeText("games.DragonEggCarnival.enchantments.power"));

        private final String displayName;

        RewardEnchant(String displayName) {
            this.displayName = displayName;
        }
    }

    @Getter private int timer;
    private boolean waitingForDragon;
    @Getter private int rightTeamPoints;
    @Getter private int leftTeamPoints;
    private ChampionshipTeam winningTeam;

    private final DragonRespawns dragonRespawns = new DragonRespawns();
    private final Set<UUID> kitIssued = new HashSet<>();
    private final Set<UUID> creditedCrystals = new HashSet<>();
    private final Map<ChampionshipTeam, Integer> teamCrystalCounts = new HashMap<>();
    private final Map<UUID, Integer> deliveredCrystalRewards = new HashMap<>();
    private final Map<ChampionshipTeam, EnumMap<RewardEnchant, Integer>> teamEnchantments =
            new HashMap<>();
    private final Map<ChampionshipTeam, Set<String>> teamAdvancements = new HashMap<>();
    private final Map<ChampionshipTeam, Double> teamDragonDamage = new HashMap<>();
    private final Map<UUID, Double> playerDragonDamage = new HashMap<>();

    private final String eventId;
    private FinaleResolution resolution = FinaleResolution.PLAYED;

    public DragonEggCarnivalSession(SessionContext<DragonEggCarnivalConfig> request) {
        super(request);
        eventId = FinaleOutcome.eventId(plugin, context);
    }

    @Override
    protected void onOpen() {
        var bindings = new DragonEggCarnivalEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.LOW, bindings::handleRoutedPlayerMoveLow);
    }

    /** Force a valid finalist to win when a referee must settle the finale. */
    public boolean forceChampion(@Nullable ChampionshipTeam team) {
        if (team == null
                || stage() == GameStageEnum.WAITING
                || stage() == GameStageEnum.END
                || (!team.equals(rightTeam()) && !team.equals(leftTeam()))) return false;
        resolution = FinaleResolution.FORCE_WIN;
        winningTeam = team;
        settle();
        return true;
    }

    @Override
    public void resetArena() {
        timer = 0;
        rightTeamPoints = 0;
        leftTeamPoints = 0;
        winningTeam = null;
        waitingForDragon = false;
        dragonRespawns.clear();
        kitIssued.clear();
        creditedCrystals.clear();
        teamCrystalCounts.clear();
        deliveredCrystalRewards.clear();
        teamEnchantments.clear();
        teamAdvancements.clear();
        eggClaims.clear();
        teamDragonDamage.clear();
        playerDragonDamage.clear();

        slot.loadPublishedMapOrDraft(World.Environment.THE_END);
    }

    @Override
    public Collection<Location> preloadLocations() {
        World world = fightWorld();
        if (world == null) return List.of();
        return List.of(
                new Location(world, VANILLA_PLATFORM_X, PLATFORM_FLOOR_Y + 1D, 0D),
                new Location(world, MIRRORED_PLATFORM_X, PLATFORM_FLOOR_Y + 1D, 0D),
                new Location(world, 0.5D, 80D, 0.5D));
    }

    @Override
    public void prepareArena() {
        configureFightWorld();
        prepareBothSpawnPlatforms();
    }

    @Override
    public void prepareBout(int index) {
        configureFightWorld();
        prepareBothSpawnPlatforms();
        ensureVanillaDragon();
        if (!teleportTeamsToPlatforms()) {
            abortAndReset();
            return;
        }
        recovery.resetParticipants();
        audience.preparation(DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_START_PREPARATION);
        waitForDragonThenStartCountdown();
    }

    protected void startGameProgress() {
        if (!teleportTeamsToPlatforms()) {
            abortAndReset();
            return;
        }
        recovery.resetParticipants();
        revokeVictoryAdvancements();
        giveStartingKits();
        recovery.setMode(GameMode.SURVIVAL);
        tagged = true;
        addFinalTagToTeam(rightTeam());
        addFinalTagToTeam(leftTeam());
        startFightCountdown();
    }

    private void waitForDragonThenStartCountdown() {
        if (isVanillaDragonReady()) {
            startGameProgress();
            return;
        }
        waitingForDragon = true;
        roundTasks()
                .later(
                        GameStageEnum.PREPARATION,
                        90 * 20L,
                        () -> {
                            if (!waitingForDragon) return;
                            waitingForDragon = false;
                            timerBar.clear();
                            if (isVanillaDragonReady()) startGameProgress();
                            else abortAndReset();
                        });
        timerBar.show(MessageConfig.codeText("games.DragonEggCarnival.waiting-dragon"), 1, 1);
        roundTasks()
                .repeat(
                        GameStageEnum.PREPARATION,
                        0L,
                        20L,
                        () -> {
                            if (!isVanillaDragonReady()) {
                                timerBar.show(
                                        MessageConfig.codeText(
                                                "games.DragonEggCarnival.waiting-dragon"),
                                        1,
                                        1);
                                return;
                            }
                            waitingForDragon = false;
                            timerBar.clear();
                            startGameProgress();
                        });
    }

    private boolean isVanillaDragonReady() {
        World world = fightWorld();
        DragonBattle battle = world == null ? null : world.getEnderDragonBattle();
        EnderDragon dragon = battle == null ? null : battle.getEnderDragon();
        return dragon != null
                && dragon.isValid()
                && !dragon.isDead()
                && battle.getRespawnPhase() == DragonBattle.RespawnPhase.NONE;
    }

    private void startFightCountdown() {
        startFinalCountdown(
                flow.index() > 0 ? 15 : 5,
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_GAME_START_SOON_TITLE,
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_GAME_START_TITLE,
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        timer = config.getTimer();
        updateFightBossBar();
        roundTasks()
                .repeat(
                        GameStageEnum.PROGRESS,
                        20L,
                        20L,
                        () -> {
                            if (timer > 0 && --timer == 0 && rightTeamPoints != leftTeamPoints) {
                                winRound(
                                        rightTeamPoints > leftTeamPoints
                                                ? rightTeam()
                                                : leftTeam());
                                return;
                            }
                            updateFightBossBar();
                        });
    }

    private void updateFightBossBar() {
        timerBar.show(
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_ACTION_BAR_COUNT_DOWN.replace(
                        "%time%", CoreMessages.bossBarTime(timer)),
                timer,
                config.getTimer());
    }

    private void configureFightWorld() {
        World world = fightWorld();
        if (world == null) return;
        world.setSpawnFlags(true, false);
        world.setGameRule(GameRules.SPAWN_MOBS, true);
        world.setGameRule(GameRules.SPAWN_MONSTERS, true);
        world.setGameRule(GameRules.KEEP_INVENTORY, true);
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRules.MOB_GRIEFING, true);
    }

    private void ensureVanillaDragon() {
        World world = fightWorld();
        if (world == null) return;

        DragonBattle battle = world.getEnderDragonBattle();
        EnderDragon dragon = battle == null ? null : battle.getEnderDragon();
        if (dragon != null && dragon.isValid() && !dragon.isDead()) {
            battle.setPreviouslyKilled(false);
            battle.resetCrystals();
            return;
        }
        if (battle != null && battle.getRespawnPhase() != DragonBattle.RespawnPhase.NONE) return;

        // Published arena snapshots may contain a completed End fight. Starting the vanilla respawn
        // ritual re-generates every spike crystal and, unlike a custom-spawned dragon, attaches the
        // new
        // dragon to DragonBattle so its death creates the egg, exit portal and End gateway
        // normally.
        for (EnderDragon stale : world.getEntitiesByClass(EnderDragon.class)) stale.remove();
        removeExistingCentralGateways(world);
        removeExistingDragonEggs(world);
        if (battle != null && startVanillaRespawnRitual(world, battle)) {
            battle.setPreviouslyKilled(false);
            return;
        }

        // A malformed End map should still remain playable, although prepare validation/logs should
        // normally prevent reaching this fallback.
        world.spawnEntity(new Location(world, 0.5D, 80D, 0.5D), EntityType.ENDER_DRAGON);
    }

    private boolean startVanillaRespawnRitual(@NotNull World world, @NotNull DragonBattle battle) {
        battle.generateEndPortal(true);
        Location portal = battle.getEndPortalLocation();
        if (portal == null) {
            portal = new Location(world, 0D, world.getHighestBlockYAt(0, 0), 0D);
        }

        List<EnderCrystal> ritualCrystals = new ArrayList<>();
        double crystalY = portal.getBlockY() + 4D;
        for (int[] offset : new int[][] {{3, 0}, {-3, 0}, {0, 3}, {0, -3}}) {
            Location location =
                    new Location(
                            world,
                            portal.getBlockX() + 0.5D + offset[0],
                            crystalY,
                            portal.getBlockZ() + 0.5D + offset[1]);
            ritualCrystals.add((EnderCrystal) world.spawnEntity(location, EntityType.END_CRYSTAL));
        }

        battle.setPreviouslyKilled(true);
        boolean started = battle.initiateRespawn(ritualCrystals);
        if (!started) for (EnderCrystal crystal : ritualCrystals) crystal.remove();
        return started;
    }

    private void removeExistingCentralGateways(@NotNull World world) {
        for (int gateway = 0; gateway < 20; gateway++) {
            double angle = 2D * (-Math.PI + Math.PI / 20D * gateway);
            int centerX = (int) Math.floor(96D * Math.cos(angle));
            int centerZ = (int) Math.floor(96D * Math.sin(angle));
            for (int x = centerX - 4; x <= centerX + 4; x++) {
                for (int z = centerZ - 4; z <= centerZ + 4; z++) {
                    for (int y = 65; y <= 85; y++) {
                        if (world.getBlockAt(x, y, z).getType() == Material.END_GATEWAY) {
                            world.getBlockAt(x, y, z).setType(Material.AIR, false);
                        }
                    }
                }
            }
        }
    }

    private void removeExistingDragonEggs(@NotNull World world) {
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = 48; y <= 96; y++) {
                    if (world.getBlockAt(x, y, z).getType() == Material.DRAGON_EGG) {
                        world.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    private final Map<UUID, Integer> eggClaims = new HashMap<>();

    void eggClaimed(Player player) {
        if (stage() != GameStageEnum.PROGRESS || !isGameplayParticipant(player)) return;
        var team = teamOf(player);
        if (team == null) return;
        // Pickup and its advancement are observed in the same server tick.
        int tick = Bukkit.getCurrentTick();
        if (java.util.Objects.equals(eggClaims.put(player.getUniqueId(), tick), tick)) return;
        audience.toast(
                "egg",
                CoreMessages.pill(
                        "games.DragonEggCarnival.egg-holder",
                        Map.of(
                                "team",
                                LegacyText.legacyComponent(team.getColoredName()),
                                "player",
                                player.getName())));
        audience.arenaSound(Sound.BLOCK_NOTE_BLOCK_CHIME, .26f, 1.24f, .16f);
        new NearbyParticles(player.getLocation())
                .emit(Particle.HAPPY_VILLAGER, 1, 8, .3, .35, .3, .02);
    }

    public void recordAdvancement(@NotNull Player player, @NotNull String advancementKey) {
        if (stage() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(player)
                || !VICTORY_ADVANCEMENTS.contains(advancementKey)) return;
        ChampionshipTeam team = teamOf(player);
        if (team == null) return;

        Set<String> completed =
                teamAdvancements.computeIfAbsent(team, ignored -> new LinkedHashSet<>());
        if (!completed.add(advancementKey)) return;

        boolean firstOfAdvancement =
                teamAdvancements.entrySet().stream()
                        .filter(entry -> !entry.getKey().equals(team))
                        .noneMatch(entry -> entry.getValue().contains(advancementKey));
        if (firstOfAdvancement
                && slot.getRunMode() == ink.ziip.championshipscore.spi.game.GameRunMode.DAILY) {
            plugin.getDailyManager()
                    .statsManager()
                    .recordDragonFirstAdvancement(slot, team, advancementKey);
        }

        updateTeamProgress(team, completed.size());
        if ("end/dragon_egg".equals(advancementKey)) eggClaimed(player);
        else audience.participantSound(Sound.BLOCK_NOTE_BLOCK_CHIME, .24f, 1.2f);
        audience.message(
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_ADVANCEMENT
                        .replace("%team%", team.getColoredName())
                        .replace("%advancement%", advancementDisplayName(advancementKey))
                        .replace("%count%", String.valueOf(completed.size())));

        if (completed.size() >= config.games().dragonEggCarnival().rules().advancementsToWin()
                || timer == 0 && rightTeamPoints != leftTeamPoints) winRound(team);
    }

    private void winRound(ChampionshipTeam team) {
        winningTeam = team;
        if (slot.getRunMode() == ink.ziip.championshipscore.spi.game.GameRunMode.DAILY)
            slot.addPlayerPointsToAllTeamMembers(
                    team, config.games().dragonEggCarnival().scoring().roundWinTeamPoints());
        finishBout();
    }

    void verifyCrystal(Player player, EnderCrystal crystal) {
        var team = teamOf(player);
        if (team == null || !isGameplayParticipant(player)) return;
        var attacker = player.getUniqueId();
        var id = crystal.getUniqueId();
        laterInGame(
                1L,
                () -> {
                    if (!crystal.isValid() || crystal.isDead())
                        recordCrystalDestroyed(attacker, team, id);
                });
    }

    private void recordCrystalDestroyed(UUID attacker, ChampionshipTeam team, UUID crystalId) {
        if (stage() != GameStageEnum.PROGRESS
                || !contains(attacker)
                || !creditedCrystals.add(crystalId)) return;
        teamCrystalCounts.merge(team, 1, Integer::sum);
        RewardEnchant reward =
                RewardEnchant.values()[
                        ThreadLocalRandom.current().nextInt(RewardEnchant.values().length)];
        EnumMap<RewardEnchant, Integer> levels =
                teamEnchantments.computeIfAbsent(
                        team, ignored -> new EnumMap<>(RewardEnchant.class));
        int level = levels.merge(reward, 1, Integer::sum);
        for (Player member : team.getOnlinePlayers()) {
            if (!isGameplayParticipant(member)) continue;
            syncCrystalRewards(member, team);
            member.playSound(member.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.35F, 1.25F);
        }

        audience.message(
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_CRYSTAL_REWARD
                        .replace("%team%", team.getColoredName())
                        .replace("%enchantment%", reward.displayName)
                        .replace("%level%", String.valueOf(level)));
    }

    public void recordDragonDamage(
            @NotNull Player player, double finalDamage, double dragonMaxHealth) {
        if (stage() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(player)
                || finalDamage <= 0D
                || dragonMaxHealth <= 0D) return;
        ChampionshipTeam team = teamOf(player);
        ChampionshipTeam opponent = opposingTeam(team);
        if (team == null || opponent == null) return;

        double before = teamDragonDamage.getOrDefault(team, 0D);
        double after = before + finalDamage;
        teamDragonDamage.put(team, after);
        double playerTotal =
                playerDragonDamage.merge(player.getUniqueId(), finalDamage, Double::sum);
        if (slot.getRunMode() == ink.ziip.championshipscore.spi.game.GameRunMode.DAILY) {
            plugin.getDailyManager()
                    .statsManager()
                    .recordDragonDamage(slot, player.getUniqueId(), playerTotal);
        }
        int crossed = crossedDragonDamageThresholds(before, after, dragonMaxHealth);
        if (crossed <= 0) {
            double threshold = dragonMaxHealth * 0.2D;
            double progress = after % threshold;
            int pct = Math.min(19, (int) Math.floor((progress / dragonMaxHealth) * 100.0D));
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("games.DragonEggCarnival.pressure-charge", pct));
            return;
        }

        applyDragonPressure(opponent);
        for (Player member : team.getOnlinePlayers()) {
            if (isGameplayParticipant(member))
                member.playSound(member.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.35F, 1.35F);
        }
        String pressureHit = MessageConfig.codeText("games.DragonEggCarnival.pressure-hit");
        for (Player rival : opponent.getOnlinePlayers()) {
            if (isGameplayParticipant(rival))
                rival.playSound(rival.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.4F, 1.1F);
            CoreMessages.sendActionBar(rival, pressureHit);
        }
        // The rivals already read their own warning above.
        String pressure =
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_DRAGON_PRESSURE
                        .replace("%team%", team.getColoredName())
                        .replace("%rival%", opponent.getColoredName());
        team.sendMessageToAll(pressure);
        audience.spectatorMessage(pressure);
    }

    static int crossedDragonDamageThresholds(double before, double after, double maxHealth) {
        if (maxHealth <= 0D || after <= before) return 0;
        double threshold = maxHealth * 0.2D;
        return Math.max(
                0, (int) Math.floor(after / threshold) - (int) Math.floor(before / threshold));
    }

    static int platformCenterX(boolean vanillaSide) {
        return vanillaSide ? VANILLA_PLATFORM_X : MIRRORED_PLATFORM_X;
    }

    private void applyDragonPressure(@NotNull ChampionshipTeam team) {
        List<PotionEffectType> effects =
                List.of(
                        PotionEffectType.SLOWNESS,
                        PotionEffectType.MINING_FATIGUE,
                        PotionEffectType.WEAKNESS,
                        PotionEffectType.HUNGER);
        for (Player player : team.getOnlinePlayers()) {
            if (!isGameplayParticipant(player)) continue;
            for (PotionEffectType type : effects)
                player.addPotionEffect(new PotionEffect(type, 8 * 20, 0));
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;

        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.getDrops().clear();
        event.setDroppedExp(0);

        if (stage() != GameStageEnum.PROGRESS) {
            slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
            return;
        }

        if (dragonRespawns.pending(player.getUniqueId()) != null) {
            slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
            return;
        }
        var cooldown = dragonRespawns.begin(player.getUniqueId(), ServerTickClock.currentTick());
        scheduleRelease(cooldown);
        slot.scheduleParticipantRespawn(
                player,
                () ->
                        slot.scheduleParticipantRecovery(
                                player, () -> showCooldown(player, cooldown), 1L));
        announceDeath(player);
    }

    private void showCooldown(Player player, DragonRespawns.Cooldown cooldown) {
        if (stage() != GameStageEnum.PROGRESS
                || dragonRespawns.pending(player.getUniqueId()) != cooldown) return;
        int delaySeconds = cooldown.secondsLeft(ServerTickClock.currentTick());
        if (delaySeconds == 0) {
            releaseRespawn(cooldown);
            return;
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, slot, getCentralCooldownLocation());
        refreshCooldownActionBar(player, cooldown);
    }

    private void refreshCooldownActionBar(Player player, DragonRespawns.Cooldown cooldown) {
        if (stage() != GameStageEnum.PROGRESS
                || dragonRespawns.pending(player.getUniqueId()) != cooldown
                || !player.isOnline()
                || Bukkit.getPlayer(cooldown.player()) != player) return;
        int delaySeconds = cooldown.secondsLeft(ServerTickClock.currentTick());
        if (delaySeconds <= 0) return;
        CoreMessages.sendActionBar(
                player,
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_RESPAWN_COUNTDOWN.replace(
                        "%time%", String.valueOf(delaySeconds)));
        if (delaySeconds > 1) {
            laterInGame(20L, () -> refreshCooldownActionBar(player, cooldown));
        }
    }

    private void scheduleRelease(DragonRespawns.Cooldown cooldown) {
        long ticks = cooldown.ticksLeft(ServerTickClock.currentTick());
        laterInGame(Math.max(1L, ticks), () -> releaseRespawn(cooldown));
    }

    private void releaseRespawn(DragonRespawns.Cooldown cooldown) {
        if (stage() != GameStageEnum.PROGRESS
                || dragonRespawns.pending(cooldown.player()) != cooldown) return;
        long now = ServerTickClock.currentTick();
        if (cooldown.ticksLeft(now) > 0) {
            scheduleRelease(cooldown);
            return;
        }
        Player player = Bukkit.getPlayer(cooldown.player());
        if (player == null
                || !slot.isCurrentParticipantConnection(slot.captureGameGeneration(), player))
            return;
        returnToPlatform(player, cooldown);
        // A cancelled teleport leaves the original deadline intact.
        if (dragonRespawns.pending(cooldown.player()) == cooldown)
            laterInGame(10L, () -> releaseRespawn(cooldown));
    }

    void returnToPlatform(Player player, DragonRespawns.Cooldown cooldown) {
        respawns.restore(
                player,
                () -> {
                    if (!teleportPlayerToTeamPlatform(player)) return false;
                    return dragonRespawns.pending(player.getUniqueId()) == cooldown;
                },
                GameMode.SURVIVAL,
                () -> {
                    if (cooldown != null
                            && !dragonRespawns.consume(cooldown, ServerTickClock.currentTick()))
                        return;
                    ensureStartingKit(player);
                    if (tagged) player.addScoreboardTag("final");
                    if (cooldown == null) return;
                    applyRespawnBuffs(player);
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.3F, 1.3F);
                    CoreMessages.sendActionBar(
                            player, DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_RESPAWNED);
                });
    }

    private void applyRespawnBuffs(@NotNull Player player) {
        for (PotionEffectType type :
                List.of(
                        PotionEffectType.STRENGTH,
                        PotionEffectType.HASTE,
                        PotionEffectType.SPEED,
                        PotionEffectType.RESISTANCE,
                        PotionEffectType.REGENERATION)) {
            player.addPotionEffect(new PotionEffect(type, 10 * 20, 1));
        }
    }

    private void announceDeath(@NotNull Player player) {
        Player killer = player.getKiller();
        EntityDamageEvent lastDamage = player.getLastDamageCause();
        boolean voidDeath =
                lastDamage != null && lastDamage.getCause() == EntityDamageEvent.DamageCause.VOID;
        String message;
        if (killer != null && !killer.equals(player)) {
            message =
                    voidDeath
                            ? DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_KILL_PLAYER_BY_VOID
                            : DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_KILL_PLAYER;
            message = message.replace("%killer%", CoreMessages.formatPlayerName(plugin, killer));
        } else {
            message =
                    voidDeath
                            ? DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_PLAYER_DEATH_BY_VOID
                            : DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_PLAYER_DEATH;
        }
        audience.message(
                message.replace("%player%", CoreMessages.formatPlayerName(plugin, player)));
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        player.removeScoreboardTag("final");
        if (slot.notAreaPlayer(player) || stage() != GameStageEnum.PROGRESS) return;
        audience.message(
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_PLAYER_LEAVE.replace(
                        "%player%", CoreMessages.formatPlayerName(plugin, player)));
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;

        if (stage() == GameStageEnum.PROGRESS) {
            var cooldown = dragonRespawns.pending(player.getUniqueId());
            if (cooldown != null) {
                if (cooldown.ticksLeft(ServerTickClock.currentTick()) == 0) {
                    respawns.eliminate(player, null);
                    releaseRespawn(cooldown);
                } else {
                    showCooldown(player, cooldown);
                }
            } else {
                returnToPlatform(player, null);
            }
            return;
        }

        if (stage() == GameStageEnum.PREPARATION || stage() == GameStageEnum.COUNTDOWN) {
            if (stage() == GameStageEnum.COUNTDOWN) returnToPlatform(player, null);
            else teleportPlayerToSpawnLocation(player);
            return;
        }
        if (stage() == GameStageEnum.STOPPING
                || stage() == GameStageEnum.WAITING
                || stage() == GameStageEnum.END) {
            player.removeScoreboardTag("final");
            player.getInventory().clear();
            recovery.teleportToLobby(player);
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }

        plugin.getGameManager()
                .getSpectatorManager()
                .scheduleParticipantSpectator(player, slot, spectatorSpawn(), false);
    }

    public void replenishTeamConcrete(@NotNull Player player, @NotNull ItemStack placedStack) {
        if (stage() != GameStageEnum.PROGRESS) return;
        ChampionshipTeam team = teamOf(player);
        if (team == null
                || team.getConcrete() == null
                || placedStack.getType() != team.getConcrete().getType()) return;
        placedStack.setAmount(64);
    }

    public void teleportPlayerToSpawnLocation(@NotNull Player player) {
        if (slot.isIntroductionPhase()) {
            player.teleport(slot.getPreparationTeleportLocation(spectatorSpawn()));
            return;
        }
        if (teamOf(player) != null) {
            if (!teleportPlayerToTeamPlatform(player)) return;
            slot.scheduleGameplayAction(
                    player,
                    () ->
                            player.setGameMode(
                                    stage() == GameStageEnum.PREPARATION
                                            ? GameMode.ADVENTURE
                                            : GameMode.SURVIVAL),
                    1L);
            return;
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .scheduleParticipantSpectator(player, slot, spectatorSpawn(), false);
    }

    private boolean teleportTeamsToPlatforms() {
        return fightWorld() != null
                && teleportTeamToPlatform(rightTeam())
                && teleportTeamToPlatform(leftTeam());
    }

    private boolean teleportTeamToPlatform(@Nullable ChampionshipTeam team) {
        if (team == null) return false;
        prepareSpawnPlatform(team.equals(rightTeam()));
        Location spawn = platformSpawn(team.equals(rightTeam()));
        List<Player> players = team.getOnlinePlayers();
        for (int index = 0; index < players.size(); index++) {
            var player = players.get(index);
            var destination =
                    TeleportPositions.getCollisionSafeTeleportLocation(
                            spawn, index % DragonEggCarnivalConfig.PLATFORM_SPAWNS);
            if (!contains(player.getUniqueId())) continue;
            var arrived = new java.util.concurrent.atomic.AtomicBoolean();
            respawns.restore(
                    player,
                    () -> arrive(player, destination),
                    GameMode.ADVENTURE,
                    () -> arrived.set(true));
            if (!arrived.get()) return false;
        }
        return true;
    }

    boolean teleportPlayerToTeamPlatform(@NotNull Player player) {
        ChampionshipTeam team = teamOf(player);
        if (team == null) return false;
        boolean vanillaSide = team.equals(rightTeam());
        prepareSpawnPlatform(vanillaSide);
        return fightWorld() != null && arrive(player, platformSpawn(vanillaSide));
    }

    private void prepareBothSpawnPlatforms() {
        prepareSpawnPlatform(true);
        prepareSpawnPlatform(false);
    }

    private void prepareSpawnPlatform(boolean vanillaSide) {
        World world = fightWorld();
        if (world == null) return;
        int centerX = platformCenterX(vanillaSide);
        for (int x = centerX - PLATFORM_RADIUS; x <= centerX + PLATFORM_RADIUS; x++) {
            for (int z = -PLATFORM_RADIUS; z <= PLATFORM_RADIUS; z++) {
                world.getBlockAt(x, PLATFORM_FLOOR_Y, z).setType(Material.OBSIDIAN, false);
                for (int y = PLATFORM_FLOOR_Y + 1;
                        y <= PLATFORM_FLOOR_Y + PLATFORM_AIR_HEIGHT;
                        y++) {
                    world.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
            }
        }
    }

    private Location platformSpawn(boolean vanillaSide) {
        World world = fightWorld();
        if (world == null) return spectatorSpawn();
        float yaw = vanillaSide ? 90F : -90F;
        return new Location(
                world, platformCenterX(vanillaSide), PLATFORM_FLOOR_Y + 1D, 0D, yaw, 0F);
    }

    Location getCentralCooldownLocation() {
        World world = fightWorld();
        if (world == null) return spectatorSpawn();
        Location spectator = spectatorSpawn();
        double y = spectator == null ? 80D : spectator.getY();
        return new Location(world, 0.5D, y, 0.5D, 0F, 35F);
    }

    void ensureStartingKit(Player player) {
        var team = teamOf(player);
        if (team == null) return;
        if (!kitIssued.contains(player.getUniqueId())) {
            revokeVictoryAdvancements(player);
            giveStartingKit(player, team);
        } else if (player.getInventory().isEmpty()) {
            // Never replay crystal rewards or issue another stack of consumables.
            int delivered = deliveredCrystalRewards.getOrDefault(player.getUniqueId(), 0);
            giveStartingKit(player, team);
            deliveredCrystalRewards.put(player.getUniqueId(), delivered);
        }
        syncCrystalRewards(player, team);
    }

    private void giveStartingKits() {
        giveStartingKit(rightTeam());
        giveStartingKit(leftTeam());
    }

    private void giveStartingKit(@Nullable ChampionshipTeam team) {
        if (team == null) return;
        for (Player player : team.getOnlinePlayers())
            if (contains(player.getUniqueId())) giveStartingKit(player, team);
    }

    private void giveStartingKit(@NotNull Player player, @NotNull ChampionshipTeam team) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(
                new ItemStack[] {
                    new ItemStack(Material.DIAMOND_BOOTS),
                    new ItemStack(Material.DIAMOND_LEGGINGS),
                    new ItemStack(Material.DIAMOND_CHESTPLATE),
                    new ItemStack(Material.DIAMOND_HELMET)
                });

        ItemStack sword = unbreakable(Material.DIAMOND_SWORD);
        ItemStack bow = unbreakable(Material.BOW);
        bow.addEnchantment(Enchants.get(EnchantmentKeys.POWER), 1);
        bow.addEnchantment(Enchants.get(EnchantmentKeys.INFINITY), 1);

        inventory.setItem(0, sword);
        inventory.setItem(1, bow);
        inventory.setItem(2, unbreakable(Material.DIAMOND_PICKAXE));
        inventory.setItem(3, unbreakable(Material.DIAMOND_AXE));
        ItemStack concrete = team.getConcrete().clone();
        ItemMeta concreteMeta = concrete.getItemMeta();
        if (concreteMeta != null) {
            concreteMeta.lore(
                    List.of(
                            ink.ziip.championshipscore.platform.bukkit.text.LegacyText.component(
                                            MessageConfig.codeText(
                                                    "games.DragonEggCarnival.concrete-lore"))
                                    .decoration(
                                            net.kyori.adventure.text.format.TextDecoration.ITALIC,
                                            false)));
            concrete.setItemMeta(concreteMeta);
        }
        inventory.setItem(4, concrete);
        inventory.setItem(5, stack(Material.ENDER_PEARL, 6));
        inventory.setItem(6, new ItemStack(Material.WATER_BUCKET));
        inventory.setItem(7, new ItemStack(Material.OAK_BOAT));
        inventory.setItem(8, stack(Material.COOKED_CHICKEN, 64));
        inventory.setItem(9, new ItemStack(Material.ARROW));
        inventory.setItemInOffHand(unbreakable(Material.SHIELD));
        inventory.setHeldItemSlot(0);
        deliveredCrystalRewards.put(player.getUniqueId(), 0);
        kitIssued.add(player.getUniqueId());
        player.updateInventory();
    }

    private static ItemStack stack(Material material, int amount) {
        ItemStack item = new ItemStack(material);
        item.setAmount(amount);
        return item;
    }

    private static ItemStack unbreakable(Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void syncCrystalRewards(@NotNull Player player, @NotNull ChampionshipTeam team) {
        int teamCount = teamCrystalCounts.getOrDefault(team, 0);
        int delivered = deliveredCrystalRewards.getOrDefault(player.getUniqueId(), 0);
        int entitled =
                teamCount * config.games().dragonEggCarnival().rules().crystalPearlsPerPlayer();
        while (delivered < entitled) {
            int amount = Math.min(16, entitled - delivered);
            var leftover = player.getInventory().addItem(stack(Material.ENDER_PEARL, amount));
            int rejected = leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
            delivered += amount - rejected;
            deliveredCrystalRewards.put(player.getUniqueId(), delivered);
            if (rejected > 0) break;
        }
        applyTeamEnchantments(player, team);
        player.updateInventory();
    }

    private void applyTeamEnchantments(@NotNull Player player, @NotNull ChampionshipTeam team) {
        EnumMap<RewardEnchant, Integer> levels = teamEnchantments.get(team);
        if (levels == null) return;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null) continue;
            switch (item.getType()) {
                case DIAMOND_SWORD, DIAMOND_AXE ->
                        applyRewardEnchant(
                                item,
                                RewardEnchant.SHARPNESS,
                                Enchants.get(EnchantmentKeys.SHARPNESS),
                                levels);
                case DIAMOND_HELMET, DIAMOND_CHESTPLATE, DIAMOND_LEGGINGS, DIAMOND_BOOTS ->
                        applyRewardEnchant(
                                item,
                                RewardEnchant.PROTECTION,
                                Enchants.get(EnchantmentKeys.PROTECTION),
                                levels);
                case BOW ->
                        applyRewardEnchant(
                                item,
                                RewardEnchant.POWER,
                                Enchants.get(EnchantmentKeys.POWER),
                                levels);
                default -> {}
            }
        }
    }

    private static void applyRewardEnchant(
            @NotNull ItemStack item,
            @NotNull RewardEnchant reward,
            @NotNull Enchantment enchantment,
            @NotNull EnumMap<RewardEnchant, Integer> levels) {
        int level = levels.getOrDefault(reward, 0);
        if (level > 0) item.addUnsafeEnchantment(enchantment, level);
    }

    private void revokeVictoryAdvancements() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) revokeVictoryAdvancements(player);
        }
    }

    private void revokeVictoryAdvancements(@NotNull Player player) {
        for (String key : VICTORY_ADVANCEMENTS) {
            Advancement advancement = Bukkit.getAdvancement(NamespacedKey.minecraft(key));
            if (advancement == null) continue;
            AdvancementProgress progress = player.getAdvancementProgress(advancement);
            for (String criterion : List.copyOf(progress.getAwardedCriteria()))
                progress.revokeCriteria(criterion);
        }
    }

    private void updateTeamProgress(@NotNull ChampionshipTeam team, int count) {
        if (team.equals(rightTeam())) rightTeamPoints = count;
        if (team.equals(leftTeam())) leftTeamPoints = count;
    }

    @Nullable
    public ChampionshipTeam teamOf(@NotNull Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return null;
        if (team.equals(rightTeam()) || team.equals(leftTeam())) return team;
        return null;
    }

    @Nullable
    private ChampionshipTeam opposingTeam(@Nullable ChampionshipTeam team) {
        if (team == null) return null;
        if (team.equals(rightTeam())) return leftTeam();
        if (team.equals(leftTeam())) return rightTeam();
        return null;
    }

    private static String advancementDisplayName(String key) {
        return switch (key) {
            case "end/kill_dragon" ->
                    MessageConfig.codeText("games.DragonEggCarnival.advancements.kill-dragon");
            case "end/dragon_egg" ->
                    MessageConfig.codeText("games.DragonEggCarnival.advancements.dragon-egg");
            case "end/enter_end_gateway" ->
                    MessageConfig.codeText("games.DragonEggCarnival.advancements.end-gateway");
            default -> key;
        };
    }

    private void addFinalTagToTeam(@Nullable ChampionshipTeam team) {
        if (team != null)
            for (Player player : team.getOnlinePlayers())
                if (contains(player.getUniqueId())) player.addScoreboardTag("final");
    }

    private void removeFinalTagFromTeam(@Nullable ChampionshipTeam team) {
        if (team != null)
            for (Player player : team.getOnlinePlayers()) player.removeScoreboardTag("final");
    }

    @Override
    public Location spectatorSpawn() {
        return config.getSpectatorSpawnPoint();
    }

    @Override
    protected void beforeSettlement() {
        if (stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END) return;
        FinaleOutcome.record(plugin, eventId, slot.getGameTypeEnum(), winningTeam, resolution);

        waitingForDragon = false;
        slot.cancelFinalCountdown();
        dragonRespawns.clear();

        clearFinalTags();
    }

    @Override
    public void onSettlementStarted() {

        super.onSettlementStarted();

        if (winningTeam != null) {
            CoreMessages.sendMessageToAllPlayers(
                    DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_WIN.replace(
                            "%team%", winningTeam.getColoredName()));
        }
    }

    @Override
    protected void publishResult() {
        audience.end(
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_GAME_END_TITLE,
                DragonEggCarnivalMessages.DRAGON_EGG_CARNIVAL_GAME_END_SUBTITLE);
    }

    @Nullable
    private World fightWorld() {
        return Bukkit.getWorld(slot.getWorldName());
    }

    @Override
    public int remainingSeconds() {
        return timer;
    }

    @Override
    public ChampionshipTeam getMatchWinner() {
        return winningTeam;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        DragonEggCarnivalSidebar.contribute(this, sidebar);
    }

    private boolean tagged;

    private void clearFinalTags() {
        if (!tagged) return;
        removeFinalTagFromTeam(rightTeam());
        removeFinalTagFromTeam(leftTeam());
        tagged = false;
    }

    @Override
    protected void onClose() {
        clearFinalTags();
    }

    public String eggOwners() {
        return teamAdvancements.entrySet().stream()
                .filter(entry -> entry.getValue().contains("end/dragon_egg"))
                .map(entry -> entry.getKey().getColoredName())
                .collect(java.util.stream.Collectors.joining(" · "));
    }

    private static boolean arrive(Player player, Location at) {
        return player.teleport(at)
                && player.getWorld() == at.getWorld()
                && player.getLocation().distanceSquared(at) < 1;
    }
}
