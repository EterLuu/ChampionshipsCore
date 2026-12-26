package ink.ziip.championshipscore.core.command.admin.vote;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.vote.VotePoolOverride;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class AdminVotePoolSubCommand extends BaseSubCommand {
    private static final List<String> ACTIONS =
            List.of("list", "set", "add", "remove", "sync", "all");
    private static final Set<String> GAME_ACTIONS = Set.of("set", "add", "remove");

    public AdminVotePoolSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "pool",
                MessageConfig.codeText("admin.command.vote-pool.description"),
                MessageConfig.codeText("admin.command.vote-pool.usage"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        String action = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(action) || GAME_ACTIONS.contains(action) != (args.length > 1)) {
            sendUsage(sender);
            return true;
        }
        if (action.equals("list")) {
            list(sender);
            return true;
        }
        var requested = new LinkedHashSet<GameTypeEnum>();
        for (int i = 1; i < args.length; i++) {
            var game = GameTypeEnum.fromCommand(args[i]);
            if (!VotePoolOverride.isScoringGame(game)) {
                CoreMessages.sendAdminError(
                        sender, MessageConfig.codeText("admin.command.vote-pool.invalid"));
                return true;
            }
            requested.add(game);
        }
        update(sender, action, List.copyOf(requested));
        return true;
    }

    private EventStateStore.ActiveEvent activeEvent() {
        var events = plugin.getEventStateStore();
        return events == null ? null : events.load();
    }

    private void list(CommandSender sender) {
        var pool = VotePoolStore.configured(plugin);
        var games = pool.restricted() ? pool.games() : plugin.getVoteManager().ballotPoolGames();
        CoreMessages.sendAdminInfo(sender, summary(pool.restricted(), games));
        for (var game : games) {
            String status;
            if (!plugin.getGameManager().isGameEnabled(game))
                status = MessageConfig.codeText("admin.command.vote-pool.disabled");
            else if (plugin.getRankManager().getGameOrder(game) != -1)
                status = MessageConfig.codeText("admin.command.vote-pool.played");
            else if (plugin.getVoteManager().canVoteFor(game))
                status = MessageConfig.codeText("admin.command.vote-pool.available");
            else status = MessageConfig.codeText("admin.command.vote-pool.unavailable");
            CoreMessages.sendAdminInfo(
                    sender,
                    MessageConfig.codeText(
                            "admin.command.vote-pool.entry", game.commandName(), status));
        }
        var active = activeEvent();
        if (active != null && !active.archived())
            active.games().stream()
                    .map(EventStateStore.EventGame::type)
                    .filter(FinaleGameRegistry::isRegistered)
                    .findFirst()
                    .ifPresent(
                            game ->
                                    CoreMessages.sendAdminInfo(
                                            sender,
                                            MessageConfig.codeText(
                                                    "event.vote.fixed-finale",
                                                    game.commandName())));
    }

    private String summary(boolean restricted, List<GameTypeEnum> games) {
        String mode =
                restricted
                        ? MessageConfig.codeText("admin.command.vote-pool.restricted")
                        : MessageConfig.codeText("admin.command.vote-pool.all");
        return MessageConfig.codeText("admin.command.vote-pool.summary", mode, games.size());
    }

    private void update(CommandSender sender, String action, List<GameTypeEnum> requested) {
        var store = VotePoolStore.forPlugin(plugin);
        var votes = plugin.getVoteManager();
        // Capture configuration on the server thread. Read the latest pool inside the serial
        // database queue so consecutive add/remove commands build on each other.
        var enabled =
                Arrays.stream(GameTypeEnum.values()).filter(votes::isScoringGameEnabled).toList();
        var db = plugin.getDatabaseManager();
        boolean async = db != null && db.isInitialized();
        Supplier<VotePoolOverride> write =
                () -> {
                    var pool = nextPool(action, requested, enabled);
                    if (pool == null) return null;
                    if (pool.restricted()) store.saveRestricted(pool.games());
                    else store.saveAll();
                    return pool;
                };
        Executor main =
                async
                        ? task -> plugin.getServer().getScheduler().runTask(plugin, task)
                        : Runnable::run;
        var result = async ? db.query(write) : CompletableFuture.supplyAsync(write, Runnable::run);
        result.whenCompleteAsync(
                (pool, failure) -> {
                    if (async && (!plugin.isLoaded() || plugin.getVotePoolStore() != store)) return;
                    if (failure != null) {
                        plugin.getLogger()
                                .log(Level.WARNING, "Unable to update vote pool", failure);
                        CoreMessages.sendAdminError(
                                sender, MessageConfig.codeText("admin.command.vote-pool.failed"));
                    } else if (pool == null) {
                        CoreMessages.sendAdminError(
                                sender,
                                action.equals("sync")
                                        ? MessageConfig.codeText("admin.command.vote-pool.no-event")
                                        : MessageConfig.codeText("admin.command.vote-pool.empty"));
                    } else {
                        votes.ballotInputsChanged();
                        var games = pool.restricted() ? pool.games() : enabled;
                        CoreMessages.sendAdminSuccess(
                                sender,
                                MessageConfig.codeText(
                                        "admin.command.vote-pool.updated",
                                        summary(pool.restricted(), games),
                                        String.join(
                                                ", ",
                                                games.stream()
                                                        .map(GameTypeEnum::commandName)
                                                        .toList())));
                    }
                },
                main);
    }

    private VotePoolOverride nextPool(
            String action, List<GameTypeEnum> requested, List<GameTypeEnum> enabled) {
        if (action.equals("all")) return VotePoolOverride.ALL;
        if (action.equals("sync")) {
            var pool = VotePoolOverride.fromEvent(activeEvent());
            return pool.games().isEmpty() ? null : pool;
        }
        if (action.equals("set")) return new VotePoolOverride(true, requested);
        var pool = VotePoolStore.configured(plugin);
        var games = new LinkedHashSet<>(pool.restricted() ? pool.games() : enabled);
        games.retainAll(enabled);
        if (action.equals("add")) games.addAll(requested);
        else games.removeAll(requested);
        return games.isEmpty() ? null : new VotePoolOverride(true, List.copyOf(games));
    }

    @Override
    public @NotNull List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 0) return List.of();
        if (args.length == 1) return complete(ACTIONS, args[0]);
        String action = args[0].toLowerCase(Locale.ROOT);
        if (!GAME_ACTIONS.contains(action)) return List.of();
        var current = plugin.getVoteManager().ballotPoolGames();
        var choices =
                new LinkedHashSet<>(
                        action.equals("remove") ? current : List.of(GameTypeEnum.values()));
        choices.removeIf(game -> !VotePoolOverride.isScoringGame(game));
        if (action.equals("add")) choices.removeAll(current);
        for (int i = 1; i < args.length - 1; i++) choices.remove(GameTypeEnum.fromCommand(args[i]));
        return complete(
                choices.stream().map(GameTypeEnum::commandName).toList(), args[args.length - 1]);
    }
}
