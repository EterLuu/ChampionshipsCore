package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.venue.TeamLaneVenue;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastOrderSequence;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastPace;
import ink.ziip.championshipscore.games.craftingfeast.presentation.CraftingFeastSidebar;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.util.BoundingBox;

import java.util.*;
import java.util.List;
import java.util.Map;

public final class CraftingFeastSession extends MultiTeamMatchSession<CraftingFeastConfig> {
    /** Seconds before the closing bell during which no new dine-in guests enter the queue. */
    public static final int DINE_IN_CLOSING_SECONDS = 20;

    private final List<FeastRestaurant> restaurants = new ArrayList<>();
    private final FeastEnclosure enclosure = new FeastEnclosure();
    private final FeastRecipeBook recipeBook = new FeastRecipeBook();

    /** The delivery race all restaurants share; null in the lesson. */
    private FeastDelivery race;

    private FeastOrderSequence sequence;
    private int timer;
    private int ticks;
    private int nextArrival;
    private boolean rush;
    private int flowPercent;
    private FeastPace pace;
    private FeastLesson lesson;

    @Override
    public int remainingSeconds() {
        return timer;
    }

    public static boolean validRoster(List<ChampionshipTeam> teams, int restaurants) {
        if (teams == null || teams.isEmpty() || teams.size() > restaurants) return false;
        Set<UUID> members = new HashSet<>();
        for (ChampionshipTeam team : teams) {
            if (team == null || team.getMembers().isEmpty()) return false;
            for (UUID member : team.getMembers())
                if (member == null || !members.add(member)) return false;
        }
        return true;
    }

    /** Read-only overlook destinations for the restaurants actually assigned to this run. */
    public Map<Integer, Location> spectatorRestaurantLocations() {
        Map<Integer, Location> result = new java.util.LinkedHashMap<>();
        Location base = config.getSpectatorSpawnPoint();
        if (base == null) base = config.getSpawn();
        if (base == null) return result;
        for (FeastRestaurant restaurant : restaurants)
            result.put(restaurant.index, config.at(base, restaurant.index));
        return result;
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
        FeastVanillaRecipes.validateMounted(config);
        List<Location> points = new ArrayList<>();

        for (int index : assignedLanes) {
            var origin = config.grid().origin(index);
            for (int x = (origin.getBlockX() - 1) >> 4;
                    x <= (origin.getBlockX() + config.getCopySize().getBlockX()) >> 4;
                    x++)
                for (int z = (origin.getBlockZ() - 1) >> 4;
                        z <= (origin.getBlockZ() + config.getCopySize().getBlockZ()) >> 4;
                        z++)
                    points.add(
                            new Location(
                                    config.getSpawn().getWorld(),
                                    x * 16 + 8,
                                    config.getSpawn().getY(),
                                    z * 16 + 8));
        }
        return points;
    }

    @Override
    public void prepareArena() {

        for (int index : assignedLanes)
            enclosure.enclose(
                    config.getSpawn().getWorld(),
                    config.grid().origin(index),
                    config.getCopySize());
        openRestaurants(false);
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && isGameplayParticipant(player)) {
                recipeBook.enter(player);
                wearUniform(player, restaurant(id).team);
            }
        }
    }

    @Override
    public void prepareBout(int bout) {
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && isGameplayParticipant(player) && spawn(player)) {
                PlayerStateService.clearEffects(player);
                player.getInventory().clear();
                PlayerStateService.resetExperience(player);
                PlayerStateService.resetVitals(player);
                // After the teleport: leaving a world can restore the game mode its protection
                // imposed, and an adventure-mode cook cannot mine the resource wall.
                player.setGameMode(GameMode.SURVIVAL);
                equip(player);
            }
        }
        audience.preparation(FeastKitchen.text("start-preparation"));
        startFinalCountdown(
                5,
                FeastKitchen.text("preparing"),
                FeastKitchen.text("start"),
                FeastKitchen.text("start-hint"),
                this::begin);
    }

    /** Replaces every restaurant; a lesson restaurant never survives into the real game. */
    private void openRestaurants(boolean lesson) {
        discardRestaurants();

        race =
                lesson || !config.isDeliveryEnabled()
                        ? null
                        : new FeastDelivery(
                                config.deliveryTiming(),
                                index -> sequence.delivery(index),
                                Math.max(1, teams().size()));
        for (int i = 0; i < teams().size(); i++)
            restaurants.add(
                    new FeastRestaurant(this, teams().get(i), assignedLanes.get(i), lesson, race));
        restaurants.forEach(FeastRestaurant::open);
    }

    // ------------------------------------------------------------- beginner lesson

    @Override
    public boolean interactiveIntroduction() {
        return config.isTutorialEnabled() && !restaurants.isEmpty();
    }

    @Override
    public void onIntroductionStarted() {
        if (!interactiveIntroduction()) return;
        openRestaurants(true);
        lesson = new FeastLesson(plugin, this);
        lesson.start(roundTasks());
    }

    @Override
    public void onIntroductionStopped() {
        if (lesson == null) return;
        lesson.close();
        lesson = null;
        // Discard every lesson guest, station item and dropped dish, then open clean restaurants
        // so the real game starts from the same state as a game without the lesson.
        discardRestaurants();
        if (!slot.isDisposed() && stage() == GameStageEnum.PREPARATION) openRestaurants(false);
    }

    void failLesson(Throwable failure) {
        slot.failCurrentRun(failure);
    }

    /** True while the rule-introduction lesson owns the restaurants. */
    public boolean lessonRunning() {
        return lesson != null
                && !slot.isDisposed()
                && stage() == GameStageEnum.PREPARATION
                && slot.isIntroductionPhase();
    }

    /** Kitchens, guests and deliveries work in the real game and during the lesson. */
    boolean serving() {
        return running() || lessonRunning();
    }

    @Override
    public boolean allowsIntroductionWorldInteraction(Player player) {
        return lessonRunning() && canPlay(player);
    }

    @Override
    public boolean managesRecipeBook(Player player) {
        return slot.isCurrentParticipantConnection(slot.captureGameGeneration(), player)
                && isGameplayParticipant(player);
    }

    public boolean restoreIntroductionParticipant(Player player) {
        if (managesRecipeBook(player)) recipeBook.enter(player);
        if (!lessonRunning() || !isGameplayParticipant(player)) return false;
        return lesson.admit(player);
    }

    public void afterPreGameRestore(Player player) {
        if (!managesRecipeBook(player)) return;
        FeastRestaurant restaurant = restaurant(player.getUniqueId());
        if (restaurant != null) wearUniform(player, restaurant.team);
    }

    public void admitLesson() {
        // Each team learns in its own restaurant instead of the shared introduction point.
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) lesson.admit(player);
        }
    }

    private void begin() {
        timer = config.getTimer();
        ticks = 0;
        rush = false;
        pace = config.pace().scaledForTeamSize(effectiveTeamScale());
        flowPercent = pace.percent(0);
        nextArrival = pace.interval(0);
        long seed = java.util.concurrent.ThreadLocalRandom.current().nextLong();
        var menu = config.menu();
        sequence =
                new FeastOrderSequence(
                        menu.orders(),
                        seed,
                        config.getVipEvery(),
                        menu.specials(),
                        config.getSpecialChancePercent(),
                        menu.vips());
        logOpening(seed);
        restaurants.forEach(FeastRestaurant::arrive);
        timerBar.show(
                FeastKitchen.text(
                        "timer",
                        ink.ziip.championshipscore.core.presentation.text.CoreMessages.bossBarTime(
                                timer),
                        flowPercent),
                timer,
                config.getTimer());
        roundTasks()
                .repeat(
                        GameStageEnum.PROGRESS,
                        5L,
                        5L,
                        () -> {
                            ticks += 5;
                            boolean second = ticks % 20 == 0;
                            if (second) {
                                timer--;
                                if (timer <= 0) {
                                    finishBout();
                                    return;
                                }
                                if (config.getTimer() >= 90 && timer == DINE_IN_CLOSING_SECONDS) {
                                    audience.actionBar(FeastKitchen.text("last-call"));
                                    audience.participantSound(
                                            Sound.BLOCK_NOTE_BLOCK_COW_BELL, 0.5f, 1f);
                                }
                                int elapsed = config.getTimer() - timer;
                                int percent = pace.percent(elapsed);
                                if (!rush && pace.peak(elapsed)) {
                                    rush = true;
                                    audience.title(
                                            FeastKitchen.text("rush-title"),
                                            FeastKitchen.text("rush-subtitle"));
                                    audience.participantSound(Sound.EVENT_RAID_HORN, 0.6f, 1.4f);
                                }
                                if (percent > flowPercent) {
                                    flowPercent = percent;
                                    nextArrival = Math.min(nextArrival, pace.interval(elapsed));
                                }
                                String formattedTime =
                                        ink.ziip.championshipscore.core.presentation.text
                                                .CoreMessages.bossBarTime(timer);
                                timerBar.show(
                                        rush
                                                ? FeastKitchen.text("timer-rush", formattedTime)
                                                : FeastKitchen.text(
                                                        "timer", formattedTime, percent),
                                        timer,
                                        config.getTimer());
                                if (acceptingDineInArrivals() && --nextArrival <= 0) {
                                    nextArrival = pace.interval(elapsed);
                                    restaurants.forEach(FeastRestaurant::arrive);
                                }
                            }
                            if (race != null)
                                advanceRace(
                                        race, restaurants, second, acceptingDeliveryDispatches());
                            restaurants.forEach(restaurant -> restaurant.tick(second));
                        });
    }

    /**
     * Ranks everyone who completed the order since the last check before the clock moves, so
     * neither the restaurant order nor the deadline second decides a place.
     */
    static void advanceRace(
            FeastDelivery race,
            List<FeastRestaurant> contenders,
            boolean second,
            boolean accepting) {
        var ready = contenders.stream().filter(r -> r.delivery.ready()).toList();
        if (!ready.isEmpty()) {
            int place = race.finish(ready);
            for (FeastRestaurant winner : ready) {
                winner.delivery.finish(place);
                for (FeastRestaurant rival : contenders)
                    if (!ready.contains(rival))
                        rival.delivery.rivalFinished(winner.team.getColoredName(), place);
            }
        }
        if (!second) return;
        switch (race.tick(accepting)) {
            case OPENED -> contenders.forEach(r -> r.delivery.opened());
            case CLOSED -> contenders.forEach(r -> r.delivery.expired());
            case NONE -> {}
        }
    }

    /** Seconds of real service so far; the lesson has its own clock. */
    int elapsedSeconds() {
        return config.getTimer() - timer;
    }

    /** One balance-review line; {@code key} is a complete log message key. */
    void logTelemetry(String key, Object... arguments) {
        plugin.getLogger()
                .info(
                        LogText.formatGameLog(
                                GameTypeEnum.CraftingFeast,
                                config.getAreaName(),
                                stage().name(),
                                MessageConfig.logText("logs.games.CraftingFeast.telemetry.tag"),
                                MessageConfig.logText(key, arguments)));
    }

    /** The seed and timings that reproduce this match's shared guest and delivery sequences. */
    private void logOpening(long seed) {
        try {
            logTelemetry(
                    "logs.games.CraftingFeast.telemetry.opening",
                    slot.getRunMode(),
                    config.getPrepareRevision(),
                    seed,
                    config.getTimer(),
                    pace.arrivalSeconds(),
                    pace.startPercent(),
                    pace.peakPercent(),
                    config.getPatienceSeconds(),
                    config.isDeliveryEnabled() ? deliveryTimeline() : "-",
                    restaurants.size());
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(
                            java.util.logging.Level.WARNING,
                            "Failed to record the Crafting Feast opening",
                            failure);
        }
    }

    /** First order, time to deliver, break between orders and the winner's bonus. */
    private String deliveryTimeline() {
        var timing = config.deliveryTiming();
        return timing.firstSeconds()
                + "/"
                + timing.windowSeconds()
                + "/"
                + timing.breakSeconds()
                + "/"
                + config.getDeliveryBonusPercent()
                + "%";
    }

    void forEachRestaurant(java.util.function.Consumer<FeastRestaurant> action) {
        restaurants.forEach(action);
    }

    void equip(Player player) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r == null || !isGameplayParticipant(player)) return;
        r.kitchen.equip(player);
        wearUniform(player, r.team);
    }

    private static void wearUniform(Player player, ChampionshipTeam team) {
        player.getInventory().setHelmet(team.getHelmet());
        player.getInventory().setBoots(team.getBoots());
    }

    FeastOrderSequence sequence() {
        return sequence;
    }

    List<Player> onlineTeamPlayers(ChampionshipTeam team) {
        List<Player> players = new ArrayList<>();
        for (UUID id : team.getMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null
                    && isGameplayParticipant(player)
                    && plugin.getGameManager().getBasePlayerArea(id) == slot) players.add(player);
        }
        return players;
    }

    boolean running() {
        return !slot.isDisposed() && stage() == GameStageEnum.PROGRESS;
    }

    boolean acceptingDineInArrivals() {
        return running() && (config.getTimer() < 90 || timer > DINE_IN_CLOSING_SECONDS);
    }

    boolean acceptingDeliveryDispatches() {
        // Every order gets its full time, so none is open when the restaurant closes.
        return running() && race != null && race.fits(timer);
    }

    boolean canPlay(Player player) {
        return serving()
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && player.isOnline()
                && !player.isDead()
                && isGameplayParticipant(player)
                && plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) == slot
                && slot.getWorldName().equals(player.getWorld().getName())
                && inside(player, player.getLocation());
    }

    private FeastRestaurant restaurant(UUID player) {
        if (player == null) return null;
        return restaurants.stream()
                .filter(r -> r.team.getMembers().contains(player))
                .findFirst()
                .orElse(null);
    }

    private FeastRestaurant restaurantByArena(int arena) {
        if (arena < 0) return null;
        return restaurants.stream().filter(r -> r.index == arena).findFirst().orElse(null);
    }

    private FeastRestaurant restaurantByTeam(ChampionshipTeam team) {
        if (team == null) return null;
        return restaurants.stream().filter(r -> r.team.equals(team)).findFirst().orElse(null);
    }

    int effectiveTeamScale() {
        if (slot == null || slot.getRunMode() != GameRunMode.DAILY) return 4;
        return Math.clamp(
                teams().stream().mapToInt(t -> t.getMembers().size()).max().orElse(4), 1, 4);
    }

    /** Resolves a member UUID corresponding to the spectator/participant sidebar focus, or null. */
    public UUID resolveSidebarSubject(SidebarContribution sidebar) {
        if (!sidebar.spectator()) {
            UUID viewer = sidebar.subject();
            return viewer != null && contains(viewer) && restaurant(viewer) != null ? viewer : null;
        }
        if (sidebar.overview() && sidebar.arena() < 0) return null;
        FeastRestaurant byArena = restaurantByArena(sidebar.arena());
        if (byArena != null) return firstMember(byArena.team);
        UUID subject = sidebar.subject();
        if (subject != null && contains(subject) && restaurant(subject) != null) return subject;
        FeastRestaurant byTeam = restaurantByTeam(sidebar.viewerTeam());
        return byTeam == null ? null : firstMember(byTeam.team);
    }

    private static UUID firstMember(ChampionshipTeam team) {
        return team == null ? null : team.getMembers().stream().findFirst().orElse(null);
    }

    public int completed(UUID player) {
        FeastRestaurant r = restaurant(player);
        return r == null ? 0 : r.completed;
    }

    public int missed(UUID player) {
        FeastRestaurant r = restaurant(player);
        return r == null ? 0 : r.missed;
    }

    public String rating(UUID player) {
        FeastRestaurant r = restaurant(player);
        return r == null ? "" : r.stars();
    }

    public int streak(UUID player) {
        FeastRestaurant r = restaurant(player);
        return r == null ? 0 : r.streak();
    }

    public int delivered(UUID player) {
        FeastRestaurant r = restaurant(player);
        return r == null ? 0 : r.delivered();
    }

    public double score(UUID player) {
        FeastRestaurant r = restaurant(player);
        return r == null ? 0 : slot.getTeamPoints(r.team);
    }

    boolean inside(Player player, Location location) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r == null
                || location == null
                || location.getWorld() == null
                || !slot.getWorldName().equals(location.getWorld().getName())) return false;
        var origin = config.grid().origin(r.index);
        return BoundingBox.of(origin, origin.clone().add(config.getCopySize()))
                .contains(location.toVector());
    }

    boolean sharedKitchen(int index) {
        return java.util.Collections.frequency(assignedLanes, index) > 1;
    }

    boolean spawn(Player player) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r != null && !slot.isManagedSpectator(player)) {
            Location kitchen = r.playerSpawn(player.getUniqueId());
            if (kitchen == null) return false;
            var target = lessonRunning() ? kitchen : slot.getPreparationTeleportLocation(kitchen);
            long generation = slot.captureGameGeneration();
            if (target == null
                    || !player.teleport(target)
                    || !slot.isCurrentParticipantConnection(generation, player)
                    || !isGameplayParticipant(player)) return false;
            player.setFallDistance(0);
            player.setFoodLevel(20);
            return true;
        }
        return false;
    }

    void restoreKitchenSpawn(Player player) {
        if (slot.isDisposed() || !isGameplayParticipant(player)) return;
        if (lessonRunning()) {
            lesson.admit(player);
            return;
        }
        if (!slot.isIntroductionPhase()
                && (stage() == GameStageEnum.PREPARATION
                        || stage() == GameStageEnum.COUNTDOWN
                        || stage() == GameStageEnum.PROGRESS)) {
            if (!spawn(player)) return;
            player.setGameMode(GameMode.SURVIVAL);
            equip(player);
        }
    }

    boolean interact(Player player, Block block) {
        if (!canPlay(player)
                || block == null
                || block.getLocation().distanceSquared(player.getLocation()) > 36) return false;
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r == null) return false;
        return r.interact(player, block);
    }

    boolean canUseInventory(Player player, org.bukkit.inventory.Inventory inventory) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        return r != null && r.canUse(player, inventory);
    }

    boolean supplyInventory(
            Player player, org.bukkit.inventory.Inventory inventory, int slot, int batches) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r == null || !r.kitchen.isSupply(inventory)) return false;
        r.kitchen.supply(player, inventory, slot, batches);
        return true;
    }

    boolean recycleSupplyBucket(
            Player player,
            org.bukkit.inventory.Inventory top,
            org.bukkit.inventory.ItemStack current) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        return r != null && r.kitchen.recycleEmptyBucket(player, top, current);
    }

    void recordSupplyAction(UUID player) {
        if (!running()) return;
        FeastRestaurant r = restaurant(player);
        if (r != null) r.recordSupply(player);
    }

    boolean canHarvest(Player player, Block block) {
        if (!canPlay(player) || block == null) return false;
        FeastRestaurant r = restaurant(player.getUniqueId());
        return r != null && r.kitchen.isResource(block);
    }

    void harvest(Player player, Block block) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r != null) r.kitchen.harvest(player, block);
    }

    boolean owns(Entity entity) {
        return restaurants.stream().anyMatch(r -> r.owns(entity));
    }

    boolean allowsCustomerPath(Entity entity) {
        return serving() && restaurants.stream().anyMatch(r -> r.allowsPath(entity));
    }

    void serve(Player player, Entity entity) {
        if (!canPlay(player)
                || !player.getWorld().equals(entity.getWorld())
                || player.getLocation().distanceSquared(entity.getLocation()) > 36) return;
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r != null) r.serve(player, entity);
    }

    void recordDeliverySlotTouch(Player player, org.bukkit.inventory.Inventory top) {
        FeastRestaurant r = restaurant(player.getUniqueId());
        if (r != null && r.delivery != null) r.delivery.recordSlotModification(player, top);
    }

    @Override
    protected void beforeSettlement() {
        try {
            for (FeastRestaurant restaurant : restaurants) {
                try {
                    restaurant.reportTelemetry();
                } catch (RuntimeException error) {
                    plugin.getLogger()
                            .log(
                                    java.util.logging.Level.WARNING,
                                    "Failed to record the closing totals of restaurant "
                                            + restaurant.index,
                                    error);
                }
            }
        } finally {
            stopRuntime();
        }
    }

    @Override
    protected void publishResult() {
        audience.end(FeastKitchen.text("end"), FeastKitchen.text("end-hint"));
        audience.message(slot.getTeamPointsRank());
        // Read-only result: also reaches members who became spectators during the game.
        for (FeastRestaurant restaurant : restaurants) {
            String summary =
                    FeastKitchen.text(
                            "summary",
                            restaurant.completed,
                            restaurant.missed,
                            restaurant.bestStreak(),
                            restaurant.stars(),
                            restaurant.delivered(),
                            restaurant.deliveryLost(),
                            restaurant.revenue);
            for (UUID id : restaurant.team.getMembers()) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && plugin.getGameManager().getBasePlayerArea(id) == slot) {
                    FeastKitchen.message(player, summary);
                    int[] stats = restaurant.contributionOf(id);
                    FeastKitchen.message(
                            player,
                            FeastKitchen.text("personal-summary", stats[0], stats[1], stats[2]));
                }
            }
        }
    }

    private void stopRuntime() {
        recipeBook.close();
        enclosure.close();
        if (lesson != null) {
            lesson.close();
            lesson = null;
        }
        // Closed restaurants keep their counters for the end-of-game summary until reset.
        closeRestaurants();
    }

    private void discardRestaurants() {
        closeRestaurants();
        restaurants.clear();
    }

    private void closeRestaurants() {
        if (restaurants.isEmpty()) return;
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && plugin.getGameManager().getBasePlayerArea(id) == slot)
                player.closeInventory();
        }
        restaurants.forEach(FeastRestaurant::close);
        World world = Bukkit.getWorld(slot.getWorldName());
        if (world != null) {
            for (FeastRestaurant restaurant : restaurants) {
                var origin = config.grid().origin(restaurant.index);
                world.getNearbyEntities(
                                BoundingBox.of(origin, origin.clone().add(config.getCopySize())),
                                entity -> entity instanceof Item)
                        .forEach(Entity::remove);
            }
        }
    }

    @Override
    public void resetArena() {
        stopRuntime();
        restaurants.clear();
        sequence = null;
        rush = false;
        timer = 0;
    }

    @Override
    protected void onClose() {
        stopRuntime();
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!isGameplayParticipant(player)) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        slot.scheduleParticipantRespawn(player, () -> restoreKitchenSpawn(player));
    }

    @Override
    protected void onRuntimePlayerRemoved(
            UUID id, @org.jetbrains.annotations.Nullable Player player) {
        if (player != null) recipeBook.leave(player);
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        recipeBook.leave(event.getPlayer());
        timerBar.remove(event.getPlayer());
    }

    @Override
    public void handlePlayerJoin(Player player) {
        if (managesRecipeBook(player)) recipeBook.enter(player);
        if (slot.isManagedSpectator(player)) {
            slot.handleSpectatorJoin(player);
            return;
        }
        slot.scheduleParticipantRecovery(player, () -> restoreKitchenSpawn(player), 1L);
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        return spectatorRestaurantLocations();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        CraftingFeastSidebar.contribute(this, sidebar);
    }

    private final CraftingFeastEvents bindings = new CraftingFeastEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public CraftingFeastSession(SessionContext<CraftingFeastConfig> request) {
        super(request);
    }
}
