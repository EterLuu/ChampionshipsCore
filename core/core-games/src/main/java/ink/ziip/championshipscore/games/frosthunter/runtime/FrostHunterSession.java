package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunter;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.frosthunter.model.*;
import ink.ziip.championshipscore.games.frosthunter.presentation.FrostHunterSidebar;
import ink.ziip.championshipscore.games.frosthunter.runtime.HuntTimeline.Phase;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

public final class FrostHunterSession extends MultiTeamMatchSession<FrostHunterConfig> {
    private final FrostHunter settings;
    private final HuntTimeline clock;
    private final Map<Integer, ChampionshipTeam> teams = new LinkedHashMap<>();
    private final Map<Integer, List<UUID>> roster = new LinkedHashMap<>();
    private final Map<UUID, Location> seats = new HashMap<>();
    private final FrostHunterEvents bindings;
    private HuntGates gates;
    private HuntField field;
    private HuntRound round;
    private HuntRing announced = new HuntRing(List.of());
    private boolean showdown;
    private boolean stopped;
    private String summary;

    public FrostHunterSession(SessionContext<FrostHunterConfig> request) {
        super(request);
        settings = config.games().frostHunter();
        clock = new HuntTimeline(settings.rules(), config.getTimer());
        for (var team : teams()) {
            teams.put(team.getId(), team);
            roster.put(team.getId(), team.getMembers().stream().filter(this::contains).toList());
        }
        bindings = new FrostHunterEvents(this);
    }

    @Override
    protected void onOpen() {
        events.protect(new FrostHunterEvents.Viewers(this));
    }

    @Override
    public Collection<Location> preloadLocations() {
        var locations = new ArrayList<>(config.roundPreloadLocations());
        var center = config.getBorderCenter();
        var world = center.getWorld();
        var min = config.getAreaPos1();
        var max = config.getAreaPos2();
        double radius = config.getInitialSize() / 2;
        int step = Math.max(32, (int) Math.ceil(radius / 16));
        for (double x = Math.max(min.getX(), center.getX() - radius);
                x <= Math.min(max.getX(), center.getX() + radius);
                x += step)
            for (double z = Math.max(min.getZ(), center.getZ() - radius);
                    z <= Math.min(max.getZ(), center.getZ() + radius);
                    z += step) locations.add(new Location(world, x, center.getY(), z));
        for (var group : FrostHunterConfig.GateList.values())
            for (var gate : config.gates(group)) {
                var a = gate.min();
                var b = gate.max();
                for (int x = a.getBlockX() >> 4; x <= b.getBlockX() >> 4; x++)
                    for (int z = a.getBlockZ() >> 4; z <= b.getBlockZ() >> 4; z++)
                        locations.add(new Location(world, x << 4, a.getY(), z << 4));
            }
        return locations;
    }

    @Override
    public void prepareArena() {
        config.validateMap();
        gates = new HuntGates(config);
        try {
            gates.seal();
            field = new HuntField(plugin, config, gates);
        } catch (RuntimeException | Error failure) {
            try {
                stop();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    @Override
    public void prepareBout(int index) {
        var assignment =
                HuntTimeline.seating(
                        teams.keySet(),
                        config.getTeamSpawnPoints().size(),
                        RandomGenerator.getDefault());
        assignment.forEach(
                (team, spawn) -> {
                    var points = config.seats(spawn);
                    int i = 0;
                    for (var id : roster.get(team))
                        if (contains(id)) seats.put(id, points.get(i++));
                });
        recovery.resetParticipants();
        for (var id : participants()) {
            var p = Bukkit.getPlayer(id);
            if (p != null && !land(p)) {
                abortAndReset();
                return;
            }
        }
        field.prepareMap();
        for (var p : slot.getOnlineSpectators()) showSpectatorOverlay(p);
        audience.preparation(MessageConfig.codeText("games.FrostHunter.prepare"));
        run.completedWarmup();
        countdownToBout(index, 5);
    }

    private boolean land(Player p) {
        var point = seats.get(p.getUniqueId());
        if (point == null) return false;
        // An introduction can leave the entire roster on the managed sideline.
        var arrived = new java.util.concurrent.atomic.AtomicBoolean();
        respawns.restore(
                p,
                () -> {
                    plugin.getMovementAuthority().notifyServerTeleport(p, 10);
                    return p.teleport(point);
                },
                GameMode.ADVENTURE,
                () -> {
                    p.getInventory().clear();
                    p.setFoodLevel(20);
                    p.setFallDistance(0);
                    arrived.set(true);
                });
        if (!arrived.get() || !isGameplayParticipant(p)) return false;
        field.borders.apply(p, false);
        return true;
    }

    @Override
    protected void onProgress(int index) {
        phases.onCleanup(this::stop);
        var scope = phaseEvents(GameStageEnum.PROGRESS);
        scope.listen(bindings);
        scope.onMove(EventPriority.HIGHEST, bindings::move);
        field.render(null, 0, false, groups());
        eachGameTick(1, this::tick);
        startClock();
    }

    private void startClock() {
        roundClock()
                .start(
                        clock.duration(),
                        clock::elapsed,
                        seconds -> {
                            clock.synchronize(seconds);
                            if (seconds == 0) return;
                            String label =
                                    switch (clock.phase()) {
                                        case PEACE ->
                                                MessageConfig.codeText("games.FrostHunter.peace");
                                        case HUNT ->
                                                MessageConfig.codeText("games.FrostHunter.hunt");
                                        case OVERTIME ->
                                                MessageConfig.codeText(
                                                        "games.FrostHunter.overtime");
                                        case END -> "";
                                    };
                            timerBar.show(
                                    MessageConfig.codeText(
                                            "games.FrostHunter.timer",
                                            label,
                                            seconds,
                                            field.borderStatus()),
                                    seconds,
                                    clock.duration());
                            if (clock.phase() == Phase.PEACE && seconds <= 10)
                                audience.title(
                                        MessageConfig.codeText(
                                                "games.FrostHunter.countdown", seconds),
                                        label,
                                        18);
                        },
                        () -> clock.synchronize(0));
    }

    private Map<Integer, List<Player>> groups() {
        var groups = new LinkedHashMap<Integer, List<Player>>();
        for (var team : roster.entrySet()) {
            var members = new ArrayList<Player>();
            for (var id : team.getValue()) {
                if (!contains(id) || round != null && !round.alive(id)) continue;
                Player p = Bukkit.getPlayer(id);
                if (p != null && isGameplayParticipant(p)) members.add(p);
            }
            if (!members.isEmpty()) groups.put(team.getKey(), members);
        }
        return groups;
    }

    private void startHunt() {
        roster.replaceAll((team, ids) -> ids.stream().filter(this::contains).toList());
        var present =
                participants().stream()
                        .filter(this::isGameplayParticipant)
                        .collect(Collectors.toSet());
        round = new HuntRound(settings, roster, present, RandomGenerator.getDefault());
        round.advanceTo(clock.tick());
        gates.openOuter();
        for (var entry : groups().entrySet())
            for (var p : entry.getValue()) field.equip(p, teams.get(entry.getKey()));
        checkCompletion();
    }

    private void tick() {
        if (stopped || !current()) return;
        try {
            step();
        } catch (RuntimeException failure) {
            slot.failCurrentRun(failure);
        }
    }

    void step() {
        clock.advance();
        boolean beginning = round == null;
        if (!beginning) round.advanceTo(clock.tick());
        else {
            if (!clock.transition(0)) {
                if (clock.tick() % 10 == 0) field.render(null, clock.tick(), false, groups());
                return;
            }
            startHunt();
        }
        var players = groups();
        field.advance(round, clock, players);
        if (beginning) startClock();
        if (clock.transition(round.ring().order().size())) {
            if (clock.phase() == Phase.END) {
                finishBout();
                return;
            }
            round.beginOvertime();
            field.overtime(clock.tick(), players.values().stream().flatMap(List::stream).toList());
            startClock();
        }
        drain();
        if (!current() || stopped) return;
        players.values()
                .forEach(
                        list ->
                                list.removeIf(
                                        p ->
                                                !round.alive(p.getUniqueId())
                                                        || !isGameplayParticipant(p)));
        if (!showdown && clock.remaining() <= settings.rules().finalShowdownSeconds()) {
            showdown = true;
            audience.title(
                    MessageConfig.codeText("games.FrostHunter.showdown"),
                    MessageConfig.codeText("games.FrostHunter.reveal"));
        }
        announceTargets(players);
        field.render(round, clock.tick(), showdown, players);
    }

    private void announceTargets(Map<Integer, List<Player>> players) {
        var ring = round.ring();
        if (announced == ring) return;
        for (int team : ring.changedTargetsSince(announced)) {
            var prey = teams.get(ring.prey(team));
            var name =
                    prey == null
                            ? MessageConfig.codeText("games.FrostHunter.none")
                            : prey.getName();
            var title = LegacyText.component(MessageConfig.codeText("games.FrostHunter.target"));
            for (var p : players.getOrDefault(team, List.of())) {
                p.showTitle(Title.title(title, Component.text(name)));
                p.sendMessage(title.append(Component.space()).append(Component.text(name)));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, .7f, 1.6f);
            }
        }
        announced = ring;
    }

    private void leaveRemains(Player player) {
        var world = player.getWorld();
        if (world == config.getBorderCenter().getWorld()
                && player.getY() >= world.getMinHeight()
                && player.getY() < world.getMaxHeight()) field.ice.remains(player);
    }

    private void drain() {
        for (var elimination : round.drainEliminations()) {
            var id = elimination.victim();
            var player = Bukkit.getPlayer(id);
            if (player == null || !contains(id) || elimination.cause() == HuntRound.Cause.QUIT)
                continue;
            if (isGameplayParticipant(player)) {
                leaveRemains(player);
                clear(player);
                if (player.isDead())
                    respawns.deferSideline(
                            player, SidelineReason.ELIMINATED, spectatorSpawn(), true);
                else respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
            }
        }
        for (var award : round.drainAwards())
            addPlayerPoints(
                    award.player(),
                    award.points(),
                    switch (award.reason()) {
                        case FREEZE_KILL ->
                                MessageConfig.codeText("games.FrostHunter.score.freeze-kill");
                        case FINISHER -> MessageConfig.codeText("games.FrostHunter.score.finisher");
                        case ACCURACY -> MessageConfig.codeText("games.FrostHunter.score.accuracy");
                        case SURVIVE -> MessageConfig.codeText("games.FrostHunter.score.survive");
                    });
    }

    HuntRound round() {
        return round;
    }

    HuntTimeline clock() {
        return clock;
    }

    HuntField field() {
        return field;
    }

    boolean member(Player p) {
        return !stopped
                && stage() == GameStageEnum.PROGRESS
                && contains(p.getUniqueId())
                && Bukkit.getPlayer(p.getUniqueId()) == p
                && isGameplayParticipant(p);
    }

    @Override
    protected void checkCompletion() {
        if (round != null) clock.checkCompletion(round.ring().order().size());
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        var p = event.getEntity();
        if (!member(p)) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setKeepInventory(true);
        if (round == null) slot.scheduleParticipantRespawn(p, () -> handlePlayerJoin(p));
        else {
            round.environment(p.getUniqueId());
            checkCompletion();
        }
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        if (!contains(player.getUniqueId()) || stopped) return;
        try {
            if (round != null
                    && round.quit(player.getUniqueId()) == HuntRound.Action.ELIMINATED
                    && isGameplayParticipant(player)) leaveRemains(player);
        } finally {
            clear(player);
            checkCompletion();
        }
    }

    @Override
    protected void onRuntimePlayerRemoved(UUID id, Player player) {
        if (round != null) round.quit(id);
        seats.remove(id);
        if (player != null) clear(player);
        else if (field != null) field.forget(id);
    }

    @Override
    public void handlePlayerJoin(Player player) {
        if (stopped || !contains(player.getUniqueId()) || recovery.beforeStart(player)) return;
        if (round != null) {
            if (!round.alive(player.getUniqueId()))
                respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
            return;
        }
        if (seats.containsKey(player.getUniqueId()) && !land(player)) abortAndReset();
    }

    @Override
    public void showSpectatorOverlay(Player p) {
        if (!stopped
                && field != null
                && current()
                && Bukkit.getPlayer(p.getUniqueId()) == p
                && slot.isManagedSpectator(p)) field.borders.apply(p, false);
    }

    @Override
    public void clearSpectatorOverlay(Player p) {
        if (field != null) field.borders.clear(p);
    }

    void refresh(Player p) {
        if (!stopped
                && current()
                && field != null
                && Bukkit.getPlayer(p.getUniqueId()) == p
                && (slot.isManagedSpectator(p)
                        || seats.containsKey(p.getUniqueId())
                                && (round == null || round.alive(p.getUniqueId()))
                                && isGameplayParticipant(p))) field.reapply(p);
    }

    private void clear(Player p) {
        ResourceCleanup.run(
                () -> bindings.clear(p),
                () -> {
                    if (field != null) field.clear(p);
                },
                () -> timerBar.remove(p));
    }

    @Override
    protected void beforeSettlement() {
        if (round == null) return;
        var ranks = round.settle();
        drain();
        for (var rank : ranks)
            addSharedTeamPoints(
                    teams.get(rank.team()),
                    rank.teamTotal(),
                    MessageConfig.codeText("games.FrostHunter.score.placement", rank.firstRank()));
        String winners =
                ranks.stream()
                        .filter(p -> p.firstRank() == 1)
                        .map(p -> teams.get(p.team()).getName())
                        .collect(Collectors.joining(", "));
        summary =
                ranks.isEmpty()
                        ? MessageConfig.codeText("games.FrostHunter.empty")
                        : MessageConfig.legacyText(
                                "games.FrostHunter.summary", winners, round.ring().order().size());
    }

    @Override
    protected void publishResult() {
        if (summary != null) audience.message(summary);
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        FrostHunterSidebar.contribute(sidebar, teams, round, participants().size());
    }

    private void stop() {
        stopped = true;
        ResourceCleanup.run(
                bindings::close,
                () -> {
                    if (field != null) field.close();
                },
                () -> {
                    if (gates != null) gates.close();
                });
    }

    @Override
    public void onSettlementStarted() {
        stop();
        super.onSettlementStarted();
    }

    @Override
    public void onPostGameSettlement(boolean next) {
        stop();
    }

    @Override
    public void resetArena() {
        stop();
    }

    @Override
    protected void onClose() {
        try {
            stop();
        } finally {
            round = null;
            seats.clear();
        }
    }
}
