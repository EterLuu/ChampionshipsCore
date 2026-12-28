package ink.ziip.championshipscore.games.battlebox.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.BattleBoxMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.game.venue.PairedCopyVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.geometry.BattleBoxGeometry;
import ink.ziip.championshipscore.games.battlebox.model.BBWeaponKitEnum;
import ink.ziip.championshipscore.games.battlebox.presentation.BattleBoxSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * One independently runnable Battle Box instance, permanently bound to one stamped map copy.
 * Parallelism belongs to {@link BattleBoxManager}; this object owns exactly one two-team run at a
 * time.
 */
public class BattleBoxSession extends PairedMatchSession<BattleBoxConfig> {
    private final int copyIndex;

    private record Hit(UUID enemy, int tick) {}

    private record Loadout(double health, ItemStack[] contents) {}

    private final java.util.Set<UUID> eliminatedPlayers = new java.util.HashSet<>();
    private final java.util.Map<UUID, Hit> lastEnemyDamager = new java.util.HashMap<>();
    private final java.util.Map<UUID, Loadout> disconnected = new java.util.HashMap<>();

    private void resetCombat() {
        eliminatedPlayers.clear();
        lastEnemyDamager.clear();
        disconnected.clear();
    }

    private boolean opponents(Player victim, Player enemy) {
        if (enemy == null || !enemy.isOnline() || matchOf(victim) == null || matchOf(enemy) == null)
            return false;
        return match.getRight().getMembers().contains(victim.getUniqueId())
                != match.getRight().getMembers().contains(enemy.getUniqueId());
    }

    void enemyHit(Player victim, Player enemy) {
        if (stage() == GameStageEnum.PROGRESS
                && isGameplayParticipant(victim)
                && isGameplayParticipant(enemy)
                && opponents(victim, enemy))
            lastEnemyDamager.put(
                    victim.getUniqueId(), new Hit(enemy.getUniqueId(), Bukkit.getCurrentTick()));
    }

    private void creditKill(Player victim, Player killer) {
        if (!opponents(victim, killer)) return;
        announceKill(victim, killer);
        addPlayerPoints(killer.getUniqueId(), config.games().battleBox().scoring().kill());
    }

    void announceKill(Player victim, Player killer) {
        CoreMessages.killCue(killer);
        audience.message(
                BattleBoxMessages.BATTLE_BOX_KILL_PLAYER
                        .replace("%player%", CoreMessages.formatPlayerName(plugin, victim))
                        .replace("%killer%", CoreMessages.formatPlayerName(plugin, killer)));
    }

    private List<String> postSettlementMessages = List.of();
    private BattleBoxMatch match;
    private ChampionshipTeam matchWinner;
    private final ConcurrentHashMap<UUID, BBWeaponKitEnum> playerWeaponKit =
            new ConcurrentHashMap<>();

    private final BattleBoxEvents bindings = new BattleBoxEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public BattleBoxSession(SessionContext<BattleBoxConfig> request) {
        super(request);
        copyIndex = slot.getCopyIndex();
    }

    @Override
    protected void onWorldsReady() {
        var geometry = configuredGeometry();
        if (config.getTimer() <= 0
                || copyIndex >= config.getCopyCount()
                || geometry.getRightSpawn() == null
                || geometry.getLeftSpawn() == null
                || geometry.getRightPrepareSpot() == null
                || geometry.getLeftPrepareSpot() == null
                || geometry.getSpectatorSpawn() == null) {
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.BattleBox.session.start-tag"),
                    MessageConfig.logText("logs.games.BattleBox.session.incomplete-map"));
            throw new IllegalArgumentException("Invalid arena geometry");
        }
        match = new BattleBoxMatch(copyIndex, rightTeam(), leftTeam(), geometry);
        matchWinner = null;
    }

    private BattleBoxGeometry configuredGeometry() {
        return configuredGeometry(copyIndex);
    }

    private BattleBoxGeometry configuredGeometry(int index) {
        return new ReplicatedSpatialLayout<>(
                        BattleBoxGeometry.from(config), config.getCopyGrid(), config.getCopyCount())
                .geometry(index);
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> locations = new ArrayList<>(super.preloadLocations());
        locations.addAll(match.getPotionLocations());
        return locations;
    }

    /** The match a player belongs to this round, or {@code null} for non-participants. */
    @Nullable
    public BattleBoxMatch matchOf(@NotNull Player player) {
        return match != null && match.contains(player) ? match : null;
    }

    /** The match currently hosted by this arena, including for spectator-facing presentation. */
    @Nullable
    public BattleBoxMatch currentMatch() {
        return match;
    }

    @Override
    public void resetArena() {
        if (match != null) {
            match.resetWool(Material.WHITE_WOOL);
        }
        cleanDroppedItems();

        match = null;
        matchWinner = null;
        playerWeaponKit.clear();
        resetCombat();
    }

    /**
     * Normal preparation: arena reset + announcement, then immediate spawn assignment and
     * countdown.
     */
    @Override
    public void prepareBout(int index) {
        resetCombat();
        bindings.preparation(phaseEvents(GameStageEnum.PREPARATION));
        if (match != null) {
            match.resetCenterWool();
        }
        recovery.resetParticipants();
        if (match != null
                && match.getRightPrepareSpot() != null
                && match.getLeftPrepareSpot() != null) {
            teleportTeamToSpawn(match.getRight(), match.getRightPrepareSpot(), GameMode.ADVENTURE);
            teleportTeamToSpawn(match.getLeft(), match.getLeftPrepareSpot(), GameMode.ADVENTURE);
            audience.preparation(
                    BattleBoxMessages.BATTLE_BOX_START_PREPARATION,
                    BattleBoxMessages.BATTLE_BOX_START_PREPARATION_TITLE,
                    BattleBoxMessages.BATTLE_BOX_START_PREPARATION_SUBTITLE);
            roundClock().start(15, audience::preparationCountdown, this::startGameProgress);
            return;
        }
        audience.preparation(BattleBoxMessages.BATTLE_BOX_START_PREPARATION);
        startGameProgress();
    }

    protected void startGameProgress() {
        summonPotions();

        recovery.resetParticipants();
        if (match != null) {
            teleportTeamToSpawn(match.getRight(), match.getRightSpawn(), GameMode.SURVIVAL);
            teleportTeamToSpawn(match.getLeft(), match.getLeftSpawn(), GameMode.SURVIVAL);
        }

        startFinalCountdown(
                5,
                BattleBoxMessages.BATTLE_BOX_GAME_START_SOON_TITLE,
                BattleBoxMessages.BATTLE_BOX_GAME_START_TITLE,
                BattleBoxMessages.BATTLE_BOX_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void teleportTeamToSpawn(
            @Nullable ChampionshipTeam team, @Nullable Location spawn, GameMode mode) {
        if (team == null || spawn == null) return;
        List<Player> players = team.getOnlinePlayers();
        for (int index = 0; index < players.size(); index++) {
            Player player = players.get(index);
            Location destination = TeleportPositions.getCollisionSafeTeleportLocation(spawn, index);
            respawns.restore(
                    player,
                    () -> player.teleport(destination),
                    mode,
                    () -> {
                        if (mode == GameMode.SURVIVAL) setWeaponKit(player);
                    });
        }
    }

    private void beginGameProgress() {
        bindings.progress(phaseEvents(GameStageEnum.PROGRESS));
        if (!roundClock()
                .start(
                        config.getTimer(),
                        seconds -> {
                            timerBar.show(
                                    BattleBoxMessages.BATTLE_BOX_ACTION_BAR_COUNT_DOWN.replace(
                                            "%time%", CoreMessages.bossBarTime(seconds)),
                                    seconds,
                                    config.getTimer());
                        },
                        this::finishBout)) return;

        eachGameTick(
                0,
                () -> {
                    if (match == null || match.isFinished()) return;
                    if (match.latch(match.countWool())) {
                        finishMatch();
                        finishBout();
                    }
                });
    }

    /**
     * Freezes a settled match: its players go spectator at their copy's viewpoint; scoring waits
     * for end.
     */
    private void finishMatch() {
        if (match == null) return;
        match.setFinished(true);
        for (ChampionshipTeam team : List.of(match.getRight(), match.getLeft())) {
            for (Player player : team.getOnlinePlayers()) {
                if (!contains(player.getUniqueId())) continue;
                if (team.equals(matchWinner))
                    player.playSound(
                            player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.4F, 1.05F);
                respawns.sideline(player, SidelineReason.WAITING, match.getSpectatorSpawn());
            }
        }
        Location spec = match.getSpectatorSpawn();
        if (spec != null && spec.getWorld() != null) {
            spec.getWorld().spawnParticle(Particle.FIREWORK, spec, 35, 1.5, 1.0, 1.5, 0.12);
        }
    }

    @Override
    protected void beforeSettlement() {
        roundClock().cancel();

        postSettlementMessages = match != null ? calculatePoints(match) : List.of();
    }

    @Override
    protected void publishResult() {
        if (match != null) {
            for (String line : postSettlementMessages) {
                messageMatch(match, line);
            }
        }
        audience.end(
                BattleBoxMessages.BATTLE_BOX_GAME_END_TITLE,
                BattleBoxMessages.BATTLE_BOX_GAME_END_SUBTITLE);
    }

    /**
     * Settles one match: compares its wool floor, awards win/draw points and returns durable
     * announcement lines to broadcast after WAL acknowledgement.
     */
    private List<String> calculatePoints(BattleBoxMatch match) {
        BattleBoxMatch.WoolCount blockCount = match.settlementFloor();
        ChampionshipTeam right = match.getRight();
        ChampionshipTeam left = match.getLeft();
        int rightWool = blockCount.right();
        int leftWool = blockCount.left();

        String message;
        if (rightWool > leftWool) {
            matchWinner = right;
            for (UUID uuid : right.getMembers())
                addPlayerPoints(uuid, config.games().battleBox().scoring().win());
            message = BattleBoxMessages.BATTLE_BOX_WIN.replace("%team%", right.getColoredName());
        } else if (leftWool > rightWool) {
            matchWinner = left;
            for (UUID uuid : left.getMembers())
                addPlayerPoints(uuid, config.games().battleBox().scoring().win());
            message = BattleBoxMessages.BATTLE_BOX_WIN.replace("%team%", left.getColoredName());
        } else {
            matchWinner = null;
            for (UUID uuid : right.getMembers())
                addPlayerPoints(uuid, config.games().battleBox().scoring().draw());
            for (UUID uuid : left.getMembers())
                addPlayerPoints(uuid, config.games().battleBox().scoring().draw());
            message = BattleBoxMessages.BATTLE_BOX_DRAW;
        }

        String points =
                BattleBoxMessages.BATTLE_BOX_SHOW_POINTS
                        .replace("%team%", right.getColoredName())
                        .replace(
                                "%team_points%", LegacyText.formatPoints(slot.getTeamPoints(right)))
                        .replace("%rival%", left.getColoredName())
                        .replace(
                                "%rival_points%",
                                LegacyText.formatPoints(slot.getTeamPoints(left)));
        return List.of(message, points);
    }

    /** Winner of the most recently settled match; {@code null} means a draw or no result. */
    @Nullable
    @Override
    public ChampionshipTeam getMatchWinner() {
        return matchWinner;
    }

    private void messageMatch(BattleBoxMatch match, String message) {
        match.getRight().sendMessageToAll(message);
        match.getLeft().sendMessageToAll(message);
        audience.spectatorMessage(message);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;

        if (stage() != GameStageEnum.PROGRESS) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setDroppedExp(0);
            slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
            return;
        }
        if (eliminatedPlayers.add(player.getUniqueId()) && opponents(player, player.getKiller())) {
            event.deathMessage(null);
            creditKill(player, player.getKiller());
        }
        BattleBoxMatch match = matchOf(player);
        Location respawn =
                match != null && match.getSpectatorSpawn() != null
                        ? match.getSpectatorSpawn()
                        : spectatorSpawn();
        respawns.deferSideline(player, SidelineReason.ELIMINATED, respawn, true);

        event.getDrops().clear();
        event.setDroppedExp(0);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (slot.notAreaPlayer(player) || stage() != GameStageEnum.PROGRESS) return;
        UUID id = player.getUniqueId();
        if (eliminatedPlayers.contains(id) || match == null || match.isFinished()) return;
        var hit = lastEnemyDamager.remove(id);
        if (hit != null
                && (Bukkit.getCurrentTick() - hit.tick() <= 200
                        || player.getHealth() < player.getMaxHealth())) {
            eliminatedPlayers.add(id);
            audience.message(
                    BattleBoxMessages.BATTLE_BOX_PLAYER_LEAVE.replace(
                            "%player%", CoreMessages.formatPlayerName(plugin, player)));
            creditKill(player, Bukkit.getPlayer(hit.enemy()));
            return;
        }
        // Snapshot the exact remaining stacks, including used potions and arrows.
        var contents =
                java.util.Arrays.stream(player.getInventory().getContents())
                        .map(stack -> stack == null ? null : stack.clone())
                        .toArray(ItemStack[]::new);
        disconnected.put(id, new Loadout(player.getHealth(), contents));
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;

        if (stage() == GameStageEnum.PREPARATION && slot.isIntroductionPhase()) {
            player.teleport(slot.getPreparationTeleportLocation(spectatorSpawn()));
            return;
        }

        if (stage() == GameStageEnum.COUNTDOWN
                || stage() == GameStageEnum.PREPARATION
                || (stage() == GameStageEnum.PROGRESS
                        && match != null
                        && !match.isFinished()
                        && !eliminatedPlayers.contains(player.getUniqueId()))) {
            BattleBoxMatch match = matchOf(player);
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
            if (match != null && team != null) {
                boolean right = team.equals(match.getRight());
                if (stage() == GameStageEnum.PREPARATION
                        && match.getRightPrepareSpot() != null
                        && match.getLeftPrepareSpot() != null) {
                    player.teleport(
                            right ? match.getRightPrepareSpot() : match.getLeftPrepareSpot());
                    player.setGameMode(GameMode.ADVENTURE);
                    return;
                }
                player.teleport(right ? match.getRightSpawn() : match.getLeftSpawn());
                player.setGameMode(GameMode.SURVIVAL);
                var saved = disconnected.remove(player.getUniqueId());
                if (saved == null) setWeaponKit(player);
                else {
                    player.getInventory().setContents(saved.contents());
                    player.setHealth(Math.min(player.getHealth(), saved.health()));
                }
                return;
            }
        }
        if (stage() == GameStageEnum.END) {
            player.teleport(spectatorSpawn());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        boolean fallen =
                match != null
                        && !match.isFinished()
                        && eliminatedPlayers.contains(player.getUniqueId());
        respawns.sideline(
                player,
                fallen ? SidelineReason.ELIMINATED : SidelineReason.WAITING,
                spectatorSpawn());
    }

    void woolPlaced(Player player, Block block) {
        if (stage() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(player)
                || match == null
                || match.isFinished()
                || !match.isInWool(block.getLocation().toVector())) return;
        var team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null || block.getType() != team.coloredMaterial("WOOL")) return;
        var count = match.countWool();
        if (!match.latch(count)) {
            showWoolProgress(team, count);
            return;
        }
        matchWinner = count.right() == 9 ? match.getRight() : match.getLeft();
        try {
            showWoolProgress(team, count);
        } finally {
            finishMatch();
            finishBout();
        }
    }

    private void showWoolProgress(ChampionshipTeam team, BattleBoxMatch.WoolCount count) {
        int own = team.equals(match.getRight()) ? count.right() : count.left();
        var pill =
                CoreMessages.pill(
                        "games.BattleBox.wool-progress",
                        Map.of(
                                "bar",
                                count.bar(
                                        match.getRight().getColorCode(),
                                        match.getLeft().getColorCode())));
        java.util.function.Consumer<Player> send =
                viewer -> {
                    CoreMessages.pushToast(viewer, "wool", pill);
                    // Only a nearly full centre is worth hearing, and rivals hear it as a warning.
                    if (own < 7 || own > 8) return;
                    boolean rival =
                            isGameplayParticipant(viewer)
                                    && !team.getMembers().contains(viewer.getUniqueId());
                    viewer.playSound(
                            viewer.getLocation(),
                            rival ? Sound.BLOCK_NOTE_BLOCK_BASS : Sound.BLOCK_NOTE_BLOCK_CHIME,
                            .3f,
                            rival ? .8f : 1.25f);
                };
        for (UUID id : participants()) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null && isGameplayParticipant(viewer)) send.accept(viewer);
        }
        forFocused(
                focus ->
                        focus.arena() == match.getCopyIndex()
                                || match.getRight().equals(focus.team())
                                || match.getLeft().equals(focus.team()),
                send);
    }

    public boolean setPlayerWeaponKit(@NotNull Player player, @NotNull BBWeaponKitEnum type) {
        if (stage() != GameStageEnum.PREPARATION
                || slot.isIntroductionPhase()
                || !isGameplayParticipant(player)) return false;
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam == null) return false;
        for (UUID uuid : championshipTeam.getMembers()) {
            if (playerWeaponKit.get(uuid) == type) {
                return uuid.equals(player.getUniqueId());
            }
        }
        playerWeaponKit.put(player.getUniqueId(), type);
        return true;
    }

    public BBWeaponKitEnum getPlayerCurrentWeaponKit(@NotNull Player player) {
        return playerWeaponKit.get(player.getUniqueId());
    }

    public BBWeaponKitEnum getPlayerWeaponKit(@NotNull Player player) {
        BBWeaponKitEnum bbWeaponKitEnum = playerWeaponKit.get(player.getUniqueId());
        if (bbWeaponKitEnum != null) return bbWeaponKitEnum;

        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        List<BBWeaponKitEnum> kits = new ArrayList<>(List.of(BBWeaponKitEnum.values()));
        if (championshipTeam != null) {
            for (UUID uuid : championshipTeam.getMembers()) {
                BBWeaponKitEnum selected = playerWeaponKit.get(uuid);
                if (selected != null) kits.remove(selected);
            }
            if (!kits.isEmpty()) {
                BBWeaponKitEnum selected = kits.iterator().next();
                if (selected != null) {
                    playerWeaponKit.put(player.getUniqueId(), selected);
                    return selected;
                }
            }
            return BBWeaponKitEnum.getRandomEnum();
        }
        return null;
    }

    public void setWeaponKit(@NotNull Player player) {
        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam == null) return;

        player.getInventory().clear();
        PlayerInventory inventory = player.getInventory();
        ItemStack arrows = new ItemStack(Material.ARROW);
        arrows.setAmount(8);
        inventory.addItem(new ItemStack(Material.STONE_SWORD));
        inventory.addItem(new ItemStack(Material.BOW));
        inventory.addItem(arrows);

        BBWeaponKitEnum chosen = playerWeaponKit.get(player.getUniqueId());
        BBWeaponKitEnum type = getPlayerWeaponKit(player);
        if (chosen == null && type != null) {
            CoreMessages.sendActionBar(
                    player,
                    MessageConfig.codeText("games.BattleBox.kit-auto-assigned", type.toString()));
        }
        if (type == BBWeaponKitEnum.ARMOR) {
            inventory.setLeggings(new ItemStack(Material.GOLDEN_LEGGINGS));
        }
        if (type == BBWeaponKitEnum.SPEED) {
            ItemStack potion = new ItemStack(Material.POTION);
            PotionMeta potionMeta = (PotionMeta) potion.getItemMeta();
            if (potionMeta != null) {
                potionMeta.setColor(Color.fromRGB(0x33EBFF));
                potionMeta.addCustomEffect(new PotionEffect(PotionEffectType.SPEED, 600, 1), true);
                potionMeta.displayName(
                        LegacyText.component(MessageConfig.codeText("games.BattleBox.speed-potion"))
                                .decoration(TextDecoration.ITALIC, false));
                potionMeta.lore(
                        java.util.List.of(
                                LegacyText.component(
                                                MessageConfig.codeText(
                                                        "games.BattleBox.speed-potion-lore"))
                                        .decoration(TextDecoration.ITALIC, false)));
                potion.setItemMeta(potionMeta);
            }
            inventory.addItem(potion);
        }
        if (type == BBWeaponKitEnum.HEAL) {
            ItemStack potion = new ItemStack(Material.SPLASH_POTION);
            PotionMeta potionMeta = (PotionMeta) potion.getItemMeta();
            if (potionMeta != null) {
                potionMeta.setColor(Color.fromRGB(0xF82423));
                potionMeta.addCustomEffect(
                        new PotionEffect(PotionEffectType.INSTANT_HEALTH, 600, 2), true);
                potionMeta.displayName(
                        LegacyText.component(MessageConfig.codeText("games.BattleBox.heal-potion"))
                                .decoration(TextDecoration.ITALIC, false));
                potionMeta.lore(
                        java.util.List.of(
                                LegacyText.component(
                                                MessageConfig.codeText(
                                                        "games.BattleBox.heal-potion-lore"))
                                        .decoration(TextDecoration.ITALIC, false)));
                potion.setItemMeta(potionMeta);
            }
            potion.setAmount(2);
            inventory.addItem(potion);
        }
        if (type == BBWeaponKitEnum.PULL) {
            ItemStack moreArrows = new ItemStack(Material.ARROW);
            moreArrows.setAmount(8);
            inventory.addItem(moreArrows);
        }

        inventory.addItem(new ItemStack(Material.SHEARS));
        inventory.addItem(championshipTeam.getWool());
        inventory.setBoots(championshipTeam.getBoots());
        inventory.setHelmet(championshipTeam.getHelmet());
    }

    private void summonPotions() {
        if (match == null) return;
        for (Location location : match.getPotionLocations()) {
            World world = location.getWorld();
            if (world == null) continue;
            ItemStack item = new ItemStack(Material.SPLASH_POTION);
            PotionMeta potionMeta = (PotionMeta) item.getItemMeta();
            if (potionMeta != null) {
                potionMeta.setBasePotionType(PotionType.STRONG_HARMING);
                item.setItemMeta(potionMeta);
                Item dropped = world.dropItem(location, item);
                dropped.setGlowing(true);
            }
        }
    }

    private void cleanDroppedItems() {
        BattleBoxGeometry geometry = match == null ? configuredGeometry() : match.getGeometry();
        World world =
                geometry.getSpectatorSpawn() == null
                        ? null
                        : geometry.getSpectatorSpawn().getWorld();
        if (world == null) return;
        world.getNearbyEntities(geometry.boundaryBox())
                .forEach(
                        entity -> {
                            if (entity instanceof Item) entity.remove();
                        });
    }

    @Override
    public boolean allowsSpectator(@NotNull Location location) {
        if (location.getWorld() == null
                || !location.getWorld().getName().equals(slot.getWorldName())) return false;
        for (int index = 0; index < config.getCopyCount(); index++) {
            if (configuredGeometry(index).contains(location.toVector())) return true;
        }
        return false;
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_COPY
                .replace("%area%", area)
                .replace("%token%", token);
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        BattleBoxSidebar.contribute(this, sidebar);
    }

    public static PairedCopyVenue venue(BattleBoxConfig config, int index) {
        var spawns = new ArrayList<Location>();
        spawns.add(config.getRightSpawnPoint());
        spawns.add(config.getLeftSpawnPoint());
        spawns.add(config.getRightPrepareSpot());
        spawns.add(config.getLeftPrepareSpot());
        var min = Vector.getMinimum(config.getAreaPos1(), config.getAreaPos2());
        var max = Vector.getMaximum(config.getAreaPos1(), config.getAreaPos2());
        return new PairedCopyVenue(
                new SingleArenaVenue(
                        spawns,
                        config.getSpectatorSpawnPoint(),
                        at ->
                                at.getWorld() != null
                                        && at.getWorld().getName().equals(config.runtimeWorldName())
                                        && at.toVector().isInAABB(min, max)),
                config.getCopyGrid(),
                index);
    }
}
