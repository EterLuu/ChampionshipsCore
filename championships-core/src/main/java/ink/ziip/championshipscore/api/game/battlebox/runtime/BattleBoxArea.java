package ink.ziip.championshipscore.api.game.battlebox.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.api.game.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.api.game.battlebox.geometry.BattleBoxGeometry;
import ink.ziip.championshipscore.api.game.battlebox.model.BBWeaponKitEnum;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.api.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.BattleBoxMessages;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * One independently runnable Battle Box instance, permanently bound to one stamped map copy.
 * Parallelism belongs to {@link BattleBoxManager}; this object owns exactly one two-team run at a
 * time.
 */
public class BattleBoxArea extends BasePairedGameInstance {

    @Getter private final int copyIndex;
    private BattleBoxMatch match;
    private ChampionshipTeam matchWinner;
    private final ConcurrentHashMap<UUID, BBWeaponKitEnum> playerWeaponKit =
            new ConcurrentHashMap<>();

    public BattleBoxArea(ChampionshipsCore plugin, BattleBoxConfig battleBoxConfig) {
        this(plugin, battleBoxConfig, 0, true);
    }

    public BattleBoxArea(
            ChampionshipsCore plugin,
            BattleBoxConfig battleBoxConfig,
            int copyIndex,
            boolean initializeConfig) {
        super(plugin, GameTypeEnum.BattleBox, new BattleBoxHandler(plugin), battleBoxConfig);

        if (initializeConfig) {
            getGameConfig().initializeConfiguration(plugin.getFolder());
        }
        this.copyIndex = copyIndex;
        getGameHandler().setBattleBoxArea(this);

        getGameHandler().register();

        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
        if (getGameStageEnum() != GameStageEnum.WAITING) return false;
        BattleBoxGeometry geometry;
        try {
            geometry = configuredGeometry();
        } catch (RuntimeException exception) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("battle-box-area.try-start-game-1"),
                    MessageConfig.codeText("battle-box-area.try-start-game-2"));
            return false;
        }
        if (getGameConfig().getTimer() <= 0
                || copyIndex >= getGameConfig().getCopyCount()
                || geometry.getRightSpawn() == null
                || geometry.getLeftSpawn() == null
                || geometry.getRightPrepareSpot() == null
                || geometry.getLeftPrepareSpot() == null
                || geometry.getSpectatorSpawn() == null) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("battle-box-area.try-start-game-1"),
                    MessageConfig.codeText("battle-box-area.try-start-game-3"));
            return false;
        }
        match = new BattleBoxMatch(copyIndex, right, left, geometry);
        matchWinner = null;
        return super.tryStartGame(right, left);
    }

    private BattleBoxGeometry configuredGeometry() {
        return configuredGeometry(copyIndex);
    }

    private BattleBoxGeometry configuredGeometry(int index) {
        return new ReplicatedSpatialLayout<>(
                        BattleBoxGeometry.from(getGameConfig()),
                        getGameConfig().getCopyGrid(),
                        getGameConfig().getCopyCount())
                .geometry(index);
    }

    @Override
    protected Vector[] getCountdownBlockDisappearanceBounds() {
        Vector[] bounds = super.getCountdownBlockDisappearanceBounds();
        if (bounds == null) return null;
        Vector delta = getGameConfig().getCopyGrid().delta(copyIndex);
        return new Vector[] {bounds[0].add(delta), bounds[1].add(delta)};
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        if (match == null) return List.of();
        List<Location> locations = new ArrayList<>();
        locations.add(match.getRightPrepareSpot());
        locations.add(match.getLeftPrepareSpot());
        locations.add(match.getRightSpawn());
        locations.add(match.getLeftSpawn());
        locations.add(match.getSpectatorSpawn());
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
    public void resetArea() {
        if (match != null) {
            match.resetWool(Material.WHITE_WOOL);
        }
        cleanDroppedItems();

        match = null;
        matchWinner = null;
        playerWeaponKit.clear();
    }

    /**
     * Normal preparation: arena reset + announcement, then immediate spawn assignment and
     * countdown.
     */
    @Override
    protected void startFormalPreparation() {
        setParticipantMode(GameMode.ADVENTURE);
        if (match != null) {
            match.resetCenterWool();
        }
        resetParticipants();
        if (match != null
                && match.getRightPrepareSpot() != null
                && match.getLeftPrepareSpot() != null) {
            teleportTeamToSpawn(match.getRight(), match.getRightPrepareSpot());
            teleportTeamToSpawn(match.getLeft(), match.getLeftPrepareSpot());
            announceGamePreparation(
                    BattleBoxMessages.BATTLE_BOX_START_PREPARATION,
                    BattleBoxMessages.BATTLE_BOX_START_PREPARATION_TITLE,
                    BattleBoxMessages.BATTLE_BOX_START_PREPARATION_SUBTITLE);
            roundClock().start(15, this::showPreparationCountdown, this::startGameProgress);
            return;
        }
        announceGamePreparation(BattleBoxMessages.BATTLE_BOX_START_PREPARATION);
        startGameProgress();
    }

    protected void startGameProgress() {
        summonPotions();

        setParticipantMode(GameMode.SURVIVAL);
        if (match != null) {
            teleportTeamToSpawn(match.getRight(), match.getRightSpawn());
            teleportTeamToSpawn(match.getLeft(), match.getLeftSpawn());
        }
        setParticipantMode(GameMode.SURVIVAL);

        resetParticipants();

        giveItemToAllGamePlayers();

        startFinalCountdown(
                BattleBoxMessages.BATTLE_BOX_GAME_START_SOON_TITLE,
                BattleBoxMessages.BATTLE_BOX_GAME_START_TITLE,
                BattleBoxMessages.BATTLE_BOX_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void teleportTeamToSpawn(@Nullable ChampionshipTeam team, @Nullable Location spawn) {
        if (team == null || spawn == null) return;
        List<Player> players = team.getOnlinePlayers();
        for (int index = 0; index < players.size(); index++)
            players.get(index)
                    .teleport(TeleportPositions.getCollisionSafeTeleportLocation(spawn, index));
    }

    private void beginGameProgress() {
        if (!roundClock()
                .start(
                        getGameConfig().getTimer(),
                        seconds -> {
                            timerBar.show(
                                    BattleBoxMessages.BATTLE_BOX_ACTION_BAR_COUNT_DOWN.replace(
                                            "%time%", CoreMessages.bossBarTime(seconds)),
                                    seconds,
                                    getGameConfig().getTimer());
                        },
                        this::endGame)) return;

        eachGameTick(
                0,
                () -> {
                    if (match == null || match.isFinished()) return;
                    if (match.countWool().complete()) {
                        finishMatch();
                        endGame();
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
                player.playSound(
                        player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9F, 1.05F);
                plugin.getGameManager()
                        .getSpectatorManager()
                        .enterParticipantSpectator(player, this, match.getSpectatorSpawn());
            }
            team.sendMessageToAll(BattleBoxMessages.BATTLE_BOX_GAME_END);
        }
        Location spec = match.getSpectatorSpawn();
        if (spec != null && spec.getWorld() != null) {
            spec.getWorld().spawnParticle(Particle.FIREWORK, spec, 35, 1.5, 1.0, 1.5, 0.12);
        }
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;

        roundClock().cancel();

        List<String> postSettlementMessages =
                isSettlementAllowed() && match != null ? calculatePoints(match) : List.of();
        BattleBoxMatch settledMatch = match;

        beginPostGameSettlement();

        resetParticipants();
        setParticipantMode(GameMode.ADVENTURE);

        finishGameSettlement(
                () -> {
                    if (settledMatch != null) {
                        for (String line : postSettlementMessages) {
                            messageMatch(settledMatch, line);
                        }
                    }
                    announceGameEnd(
                            BattleBoxMessages.BATTLE_BOX_GAME_END_TITLE,
                            BattleBoxMessages.BATTLE_BOX_GAME_END_SUBTITLE);
                });
    }

    /**
     * Settles one match: compares its wool floor, awards win/draw points and returns durable
     * announcement lines to broadcast after WAL acknowledgement.
     */
    private List<String> calculatePoints(BattleBoxMatch match) {
        BattleBoxMatch.WoolCount blockCount = match.countWool();
        ChampionshipTeam right = match.getRight();
        ChampionshipTeam left = match.getLeft();
        int rightWool = blockCount.right();
        int leftWool = blockCount.left();

        String message;
        if (rightWool > leftWool) {
            matchWinner = right;
            for (UUID uuid : right.getMembers()) addPlayerPoints(uuid, 40);
            message = BattleBoxMessages.BATTLE_BOX_WIN.replace("%team%", right.getColoredName());
        } else if (leftWool > rightWool) {
            matchWinner = left;
            for (UUID uuid : left.getMembers()) addPlayerPoints(uuid, 40);
            message = BattleBoxMessages.BATTLE_BOX_WIN.replace("%team%", left.getColoredName());
        } else {
            matchWinner = null;
            for (UUID uuid : right.getMembers()) addPlayerPoints(uuid, 15);
            for (UUID uuid : left.getMembers()) addPlayerPoints(uuid, 15);
            message = BattleBoxMessages.BATTLE_BOX_DRAW;
        }

        String points =
                BattleBoxMessages.BATTLE_BOX_SHOW_POINTS
                        .replace("%team%", right.getColoredName())
                        .replace("%team_points%", LegacyText.formatPoints(getTeamPoints(right)))
                        .replace("%rival%", left.getColoredName())
                        .replace("%rival_points%", LegacyText.formatPoints(getTeamPoints(left)));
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
        audience().spectatorMessage(message);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (notAreaPlayer(player)) return;

        if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            Player killer = player.getKiller();
            if (killer != null) {
                ChampionshipTeam playerTeam = plugin.getTeamManager().getTeamByPlayer(player);
                ChampionshipTeam killerTeam = plugin.getTeamManager().getTeamByPlayer(killer);
                if (playerTeam != null && killerTeam != null) {
                    addPlayerPoints(killer.getUniqueId(), 15);
                    event.deathMessage(null);
                    killer.playSound(killer, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1, 1F);
                    audience()
                            .message(
                                    BattleBoxMessages.BATTLE_BOX_KILL_PLAYER
                                            .replace(
                                                    "%player%",
                                                    CoreMessages.formatPlayerName(player))
                                            .replace(
                                                    "%killer%",
                                                    CoreMessages.formatPlayerName(killer)));
                }
            }
        }

        BattleBoxMatch match = matchOf(player);
        Location respawn =
                match != null && match.getSpectatorSpawn() != null
                        ? match.getSpectatorSpawn()
                        : getSpectatorSpawnLocation();
        plugin.getGameManager()
                .getSpectatorManager()
                .scheduleParticipantSpectator(event.getEntity(), this, respawn, true);

        event.getDrops().clear();
        event.setDroppedExp(0);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (notAreaPlayer(player) || getGameStageEnum() != GameStageEnum.PROGRESS) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team != null) {
            audience()
                    .message(
                            BattleBoxMessages.BATTLE_BOX_PLAYER_LEAVE.replace(
                                    "%player%", CoreMessages.formatPlayerName(player)));
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) return;

        if (getGameStageEnum() == GameStageEnum.PREPARATION && isIntroductionPhase()) {
            player.teleport(getPreparationTeleportLocation(getSpectatorSpawnLocation()));
            return;
        }

        if (getGameStageEnum() == GameStageEnum.COUNTDOWN
                || getGameStageEnum() == GameStageEnum.PREPARATION) {
            BattleBoxMatch match = matchOf(player);
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
            if (match != null && team != null) {
                boolean right = team.equals(match.getRight());
                if (getGameStageEnum() == GameStageEnum.PREPARATION
                        && match.getRightPrepareSpot() != null
                        && match.getLeftPrepareSpot() != null) {
                    player.teleport(
                            right ? match.getRightPrepareSpot() : match.getLeftPrepareSpot());
                    player.setGameMode(GameMode.ADVENTURE);
                    return;
                }
                player.teleport(right ? match.getRightSpawn() : match.getLeftSpawn());
                player.setGameMode(GameMode.SURVIVAL);
                return;
            }
        }
        if (getGameStageEnum() == GameStageEnum.END) {
            player.teleport(getSpectatorSpawnLocation());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
    }

    private void giveItemToAllGamePlayers() {
        if (match == null) return;
        for (ChampionshipTeam team : List.of(match.getRight(), match.getLeft())) {
            for (UUID uuid : team.getMembers()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) setWeaponKit(player);
            }
        }
    }

    public boolean setPlayerWeaponKit(@NotNull Player player, @NotNull BBWeaponKitEnum type) {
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
                    MessageConfig.codeText("ux-p3.battlebox-kit-auto-assigned", type.toString()));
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
                        LegacyText.component(MessageConfig.codeText("ux-p0.battlebox-speed-potion"))
                                .decoration(TextDecoration.ITALIC, false));
                potionMeta.lore(
                        java.util.List.of(
                                LegacyText.component(
                                                MessageConfig.codeText(
                                                        "ux-p0.battlebox-speed-potion-lore"))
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
                        LegacyText.component(MessageConfig.codeText("ux-p0.battlebox-heal-potion"))
                                .decoration(TextDecoration.ITALIC, false));
                potionMeta.lore(
                        java.util.List.of(
                                LegacyText.component(
                                                MessageConfig.codeText(
                                                        "ux-p0.battlebox-heal-potion-lore"))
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

    @Override
    public void cleanDroppedItems() {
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
    public boolean notInArea(Location location) {
        if (location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(getWorldName())) return true;
        BattleBoxGeometry geometry = match == null ? configuredGeometry() : match.getGeometry();
        return !geometry.contains(location.toVector());
    }

    @Override
    public boolean isSpectatorLocationAllowed(@NotNull Location location) {
        if (location.getWorld() == null || !location.getWorld().getName().equals(getWorldName()))
            return false;
        for (int index = 0; index < getGameConfig().getCopyCount(); index++) {
            if (configuredGeometry(index).contains(location.toVector())) return true;
        }
        return false;
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return (match == null ? configuredGeometry() : match.getGeometry()).getSpectatorSpawn();
    }

    @Override
    public Location getAdminTeleportLocation() {
        Location configured = getGameConfig().getGameSpawnPoint();
        return configured != null ? configured : configuredGeometry(0).getSpectatorSpawn();
    }

    @Override
    public BattleBoxConfig getGameConfig() {
        return (BattleBoxConfig) gameConfig;
    }

    @Override
    public BattleBoxHandler getGameHandler() {
        return (BattleBoxHandler) gameHandler;
    }

    @Override
    public String getWorldName() {
        return getGameConfig().getConfiguredWorld();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        var match = currentMatch();
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_COPY
                .replace("%area%", area)
                .replace("%token%", token);
    }
}
