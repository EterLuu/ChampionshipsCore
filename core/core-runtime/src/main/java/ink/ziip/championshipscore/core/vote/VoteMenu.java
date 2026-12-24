package ink.ziip.championshipscore.core.vote;

import ink.ziip.championshipscore.core.config.message.ConfiguredGui;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.core.gui.MenuInventory;
import ink.ziip.championshipscore.core.gui.MenuLayout;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Live voting inventory backed directly by {@link VoteManager}. */
final class VoteMenu implements Listener {
    private static final String MENU_PATH = MenuId.VOTING_BALLOT.path();
    private static final int BURST = 4;
    private static final long REFILL_NANOS = 150_000_000L;
    private final VoteManager manager;
    private final LongSupplier nanos;

    /** Kept outside the holder, because reopening the menu must not refill the allowance. */
    private final Map<UUID, Bucket> clicks = new HashMap<>();

    private static final class Bucket {
        int tokens = BURST;
        long since;

        Bucket(long now) {
            since = now;
        }
    }

    VoteMenu(@NotNull VoteManager manager) {
        this(manager, System::nanoTime);
    }

    VoteMenu(@NotNull VoteManager manager, @NotNull LongSupplier nanos) {
        this.manager = manager;
        this.nanos = nanos;
    }

    private boolean allowClick(UUID player) {
        long now = nanos.getAsLong();
        var bucket = clicks.computeIfAbsent(player, ignored -> new Bucket(now));
        long gained = (now - bucket.since) / REFILL_NANOS;
        if (gained > 0) {
            bucket.tokens = (int) Math.min(BURST, bucket.tokens + gained);
            bucket.since += gained * REFILL_NANOS;
        }
        if (bucket.tokens == 0) return false;
        bucket.tokens--;
        return true;
    }

    void open(@NotNull Player player, boolean previewOnly) {
        if (!player.isOnline() || Bukkit.getPlayer(player.getUniqueId()) != player) return;
        var menu = GuiConfig.menu(MENU_PATH, 54, "", candidateSlots(14));
        Holder holder = new Holder(this, player, previewOnly, layout(menu.size()));
        Inventory inventory = Bukkit.createInventory(holder, holder.layout.size(), menu.title());
        holder.inventory = inventory;
        refresh(holder);
        player.openInventory(inventory);
    }

    void refreshOpenMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Holder holder
                    && owns(holder, player)) refresh(holder);
        }
    }

    void closeAll() {
        clicks.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Holder holder
                    && holder.owner == this) player.closeInventory();
        }
    }

    @EventHandler
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof Holder holder) || holder.owner != this) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != top)
            return;
        if (!owns(holder, player)) return;
        if (event.getRawSlot() == holder.layout.control("close")) {
            player.closeInventory();
            return;
        }
        if (event.getClick() == ClickType.DOUBLE_CLICK || event.getClick().isKeyboardClick())
            return;
        int slot = event.getRawSlot();
        int turn =
                slot == holder.layout.control("previous") && holder.page > 0
                        ? -1
                        : slot == holder.layout.control("next") && holder.page + 1 < holder.pages
                                ? 1
                                : 0;
        GameTypeEnum gameType = holder.gamesBySlot.get(slot);
        if (turn == 0 && gameType == null || !allowClick(player.getUniqueId())) return;
        if (turn != 0) {
            holder.page += turn;
            refresh(holder);
            return;
        }
        if (holder.previewOnly) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_ADMIN);
            return;
        }
        boolean accepted = manager.vote(player, gameType);
        if (player.getOpenInventory().getTopInventory().getHolder() == holder) {
            refresh(holder);
            if (accepted) {
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.26F, 1.15F);
            } else {
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.24F, 1.1F);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder holder
                && holder.owner == this) event.setCancelled(true);
    }

    @EventHandler
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        clicks.remove(event.getPlayer().getUniqueId());
    }

    private void refresh(@NotNull Holder holder) {
        Inventory inventory = holder.inventory;
        inventory.clear();
        holder.gamesBySlot.clear();
        ItemStack border = configured("border", null, Map.of(), Material.BLACK_STAINED_GLASS_PANE);
        for (int slot : holder.layout.border()) inventory.setItem(slot, border);

        List<GameTypeEnum> candidates =
                List.of(GameTypeEnum.values()).stream().filter(manager::isBallotGame).toList();
        holder.page = holder.layout.clampPage(holder.page, candidates.size());
        holder.pages = holder.layout.pageCount(candidates.size());
        List<Integer> slots = holder.layout.pageSlots(holder.page, candidates.size());
        int first = holder.page * holder.layout.content().size();
        int totalVotes = manager.getTotalVoteCount();
        int highestVotes = candidates.stream().mapToInt(manager::getVoteNums).max().orElse(0);
        GameTypeEnum selected = manager.getPlayerVote(holder.viewer);

        for (int index = 0; index < candidates.size() && index < slots.size(); index++) {
            GameTypeEnum gameType = candidates.get(first + index);
            int slot = slots.get(index);
            inventory.setItem(
                    slot,
                    gameItem(gameType, selected == gameType, totalVotes, highestVotes, holder.bar));
            holder.gamesBySlot.put(slot, gameType);
        }
        if (candidates.isEmpty())
            inventory.setItem(
                    holder.emptySlot, configured("empty", null, Map.of(), Material.GRAY_DYE));

        int eligible = manager.getEligibleVoterCount();
        int turnoutPercentage = eligible == 0 ? 0 : (int) Math.round(totalVotes * 100D / eligible);
        String remainingText =
                String.format(
                        Locale.ROOT,
                        "%d:%02d",
                        manager.getRemainingSeconds() / 60,
                        Math.max(0, manager.getRemainingSeconds()) % 60);
        inventory.setItem(
                holder.layout.control("time"),
                configured("time", null, Map.of("time", remainingText), Material.CLOCK));
        inventory.setItem(
                holder.layout.control("overview"),
                overviewItem(candidates, totalVotes, highestVotes));
        inventory.setItem(
                holder.layout.control("turnout"),
                configured(
                        "turnout",
                        null,
                        Map.of(
                                "votes",
                                totalVotes,
                                "eligible",
                                eligible,
                                "percentage",
                                turnoutPercentage,
                                "bar",
                                LegacyText.component(holder.bar.render(totalVotes, eligible))),
                        Material.NAME_TAG));
        inventory.setItem(
                holder.layout.control("my-ballot"),
                configured(
                        "my-ballot",
                        selected == null ? "empty" : "selected",
                        Map.of("game", selected == null ? "" : selected.toString()),
                        Material.WRITABLE_BOOK));
        inventory.setItem(
                holder.layout.control("close"),
                configured("close", null, Map.of(), Material.BARRIER));
        if (holder.page > 0) put(holder, "previous", Map.of());
        if (holder.page + 1 < holder.pages) put(holder, "next", Map.of());
        if (holder.pages > 1)
            put(
                    holder,
                    "page",
                    Map.of(
                            "page",
                            holder.page + 1,
                            "pages",
                            holder.pages,
                            "count",
                            candidates.size()));
    }

    private ItemStack gameItem(
            @NotNull GameTypeEnum gameType,
            boolean selected,
            int totalVotes,
            int highestVotes,
            VoteBar bar) {
        if (!manager.canVoteFor(gameType))
            return configured(
                    "unavailable-game",
                    null,
                    Map.of(
                            "game",
                            gameType.toString(),
                            "reason",
                            manager.unavailableReason(gameType)),
                    Material.GRAY_DYE);
        int votes = manager.getVoteNums(gameType);
        int percentage = totalVotes == 0 ? 0 : (int) Math.round(votes * 100D / totalVotes);
        boolean leading = !manager.hideCounts() && highestVotes > 0 && votes == highestVotes;
        String state = selected ? "selected" : leading ? "leading" : "available";
        Component hidden = manager.hideCounts() ? mask() : null;
        return ConfiguredGui.item(
                GuiConfig.gameCard(
                        MenuId.VOTING_BALLOT,
                        gameType,
                        state,
                        Map.of(
                                "votes",
                                hidden != null ? hidden : votes,
                                "percentage",
                                hidden != null ? hidden : percentage,
                                "bar",
                                hidden != null
                                        ? hidden
                                        : LegacyText.component(
                                                bar.render(votes, Math.max(1, totalVotes))))));
    }

    private Component mask() {
        return LegacyText.component(MessageConfig.codeText("event.vote.mask"));
    }

    private ItemStack overviewItem(
            List<GameTypeEnum> candidates, int totalVotes, int highestVotes) {
        if (manager.hideCounts())
            return configured(
                    "overview",
                    "blind",
                    Map.of(
                            "candidates",
                            candidates.size(),
                            "votes",
                            mask(),
                            "leader",
                            mask(),
                            "count",
                            mask()),
                    Material.NETHER_STAR);
        List<GameTypeEnum> leaders =
                highestVotes == 0
                        ? List.of()
                        : candidates.stream()
                                .filter(game -> manager.getVoteNums(game) == highestVotes)
                                .toList();
        Map<String, Object> placeholders =
                Map.of(
                        "candidates",
                        candidates.size(),
                        "votes",
                        totalVotes,
                        "leader",
                        leaders.isEmpty() ? "" : leaders.getFirst().toString(),
                        "count",
                        leaders.size());
        String state = leaders.isEmpty() ? "empty" : leaders.size() == 1 ? "leading" : "tied";
        return configured("overview", state, placeholders, Material.NETHER_STAR);
    }

    private void put(Holder holder, String item, Map<String, ?> parameters) {
        holder.inventory.setItem(
                holder.layout.control(item), configured(item, null, parameters, Material.PAPER));
    }

    private boolean owns(Holder holder, Player player) {
        return holder.owner == this
                && holder.connection == player
                && holder.viewer.equals(player.getUniqueId())
                && player.isOnline()
                && Bukkit.getPlayer(holder.viewer) == player
                && player.getOpenInventory().getTopInventory() == holder.inventory;
    }

    static MenuLayout layout(int size) {
        return MenuLayout.load(
                MENU_PATH,
                size,
                candidateSlots(14),
                java.util.stream.Stream.concat(
                                MenuLayout.range(0, 9).stream(), MenuLayout.range(45, 54).stream())
                        .toList(),
                Map.of(
                        "time",
                        1,
                        "overview",
                        4,
                        "turnout",
                        7,
                        "my-ballot",
                        40,
                        "close",
                        49,
                        "previous",
                        45,
                        "page",
                        48,
                        "next",
                        53));
    }

    record VoteBar(int length, String filled, String empty) {
        static VoteBar load() {
            return new VoteBar(
                    GuiConfig.integer(MENU_PATH + ".presentation.bar-length", 8),
                    GuiConfig.text(MENU_PATH + ".presentation.bar-filled"),
                    GuiConfig.text(MENU_PATH + ".presentation.bar-empty"));
        }

        String render(int votes, int total) {
            int count =
                    total <= 0
                            ? 0
                            : Math.max(
                                    0,
                                    Math.min(
                                            length,
                                            (int) Math.round(votes * (double) length / total)));
            return filled.repeat(count) + empty.repeat(length - count);
        }
    }

    private static ItemStack configured(
            String item, String state, Map<String, ?> placeholders, Material material) {
        return ConfiguredGui.item(
                MENU_PATH + ".items." + item,
                state,
                placeholders,
                material,
                Component.empty(),
                List.of(),
                false);
    }

    static List<Integer> candidateSlots(int count) {
        if (count <= 0) return List.of();
        if (count <= 7) return centeredRow(18, count);
        List<Integer> slots = new ArrayList<>(count);
        int rows = (count + 6) / 7;
        for (int row = 0, remaining = count; row < rows; row++) {
            int rowCount = (remaining + rows - row - 1) / (rows - row);
            slots.addAll(centeredRow(9 + row * 9, rowCount));
            remaining -= rowCount;
        }
        return slots;
    }

    private static List<Integer> centeredRow(int rowStart, int count) {
        int firstSlot = rowStart + (9 - count) / 2;
        List<Integer> slots = new ArrayList<>(count);
        for (int index = 0; index < count; index++) slots.add(firstSlot + index);
        return slots;
    }

    private static final class Holder implements MenuInventory {
        private final VoteMenu owner;
        private final Player connection;
        private final java.util.UUID viewer;
        private final MenuLayout layout;
        private final VoteBar bar = VoteBar.load();
        private final int emptySlot;
        private int page;
        private int pages = 1;
        private final boolean previewOnly;
        private final Map<Integer, GameTypeEnum> gamesBySlot = new HashMap<>();
        private Inventory inventory;

        private Holder(VoteMenu owner, Player player, boolean previewOnly, MenuLayout layout) {
            this.owner = owner;
            this.connection = player;
            this.viewer = player.getUniqueId();
            this.previewOnly = previewOnly;
            this.layout = layout;
            emptySlot =
                    GuiConfig.slot(
                            MENU_PATH + ".layout.overlay.empty",
                            GuiConfig.slot(MENU_PATH + ".items.empty.slot", 22));
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }
}
