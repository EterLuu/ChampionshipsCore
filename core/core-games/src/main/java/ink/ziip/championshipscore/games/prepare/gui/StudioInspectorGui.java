package ink.ziip.championshipscore.games.prepare.gui;

import static java.util.Map.entry;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.config.FourArenaConfig;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.core.gui.MenuLayout;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.prepare.*;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.skyisland.model.SkyIslandSettings;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;

/**
 * A single read-only inventory. Every rendered row owns its click target until the next refresh.
 */
public final class StudioInspectorGui extends PrepareMenu {
    static final Map<String, Integer> CONTROLS =
            Map.ofEntries(
                    entry("spatial", 0),
                    entry("replication", 1),
                    entry("settings", 2),
                    entry("preview", 3),
                    entry("badge", 8),
                    entry("previous", 45),
                    entry("visualizer", 46),
                    entry("teleport", 47),
                    entry("save-draft", 48),
                    entry("discard-draft", 49),
                    entry("publish-stay", 50),
                    entry("publish", 51),
                    entry("exit", 52),
                    entry("next", 53),
                    entry("back", 53));

    enum Tab {
        SPATIAL,
        REPLICATION,
        SETTINGS,
        PREVIEW;

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Tab forStep(PrepareStep step) {
            if (step.captureType() == StepCaptureType.STAMP || step.key().startsWith("spawns_area"))
                return REPLICATION;
            return switch (step.key()) {
                case "area_type", "elimination_height", "introduction_game_mode" -> SETTINGS;
                default -> SPATIAL;
            };
        }
    }

    static final class Confirmation {
        private String key;
        private long start;

        boolean pending(String action, long now) {
            return action.equals(key) && now - start < 15_000 && now >= start;
        }

        boolean confirm(String action, long now) {
            if (pending(action, now)) {
                key = null;
                return true;
            }
            key = action;
            start = now;
            return false;
        }
    }

    @FunctionalInterface
    private interface Action {
        void click(PrepareSessionManager manager, Player player, ClickType click);
    }

    private record Row(Supplier<ItemStack> icon, Action action) {}

    private final List<Row> rows = new ArrayList<>();
    private final Confirmation confirmation = new Confirmation();
    private Tab tab = Tab.SPATIAL;
    private int page;

    private StudioInspectorGui(Player player, PrepareSession session) {
        super(
                player,
                session,
                MenuId.MAP_EDITOR_STEP_LIST,
                54,
                MenuLayout.range(9, 45),
                List.of(),
                CONTROLS,
                Map.of());
    }

    static void open(Player player, PrepareSession session) {
        var menu = new StudioInspectorGui(player, session);
        menu.refresh();
        player.openInventory(menu.inventory);
    }

    private void navigate(Tab next) {
        tab = next;
        page = 0;
    }

    private static ItemStack icon(Material material, String title, String... lore) {
        return PrepareKeys.item(
                material,
                Component.text(title, NamedTextColor.AQUA),
                Arrays.stream(lore)
                        .map(line -> (Component) Component.text(line, NamedTextColor.GRAY))
                        .toList());
    }

    private void row(Material material, String name, Action action, String... lore) {
        rows.add(new Row(() -> icon(material, name, lore), action));
    }

    private String status() {
        if (!session.replication().supported())
            return GuiConfig.text("map-editor.menus.step-list.labels.single");
        if (!session.replication().generated())
            return GuiConfig.text("map-editor.menus.step-list.labels.prebuilt");
        return session.replicasOutdated()
                ? GuiConfig.text("map-editor.menus.step-list.labels.pending")
                : GuiConfig.text("map-editor.menus.step-list.labels.synced");
    }

    private void refresh() {
        clear();
        rows.clear();
        var config = session.getTarget().config();
        boolean sandbox = session.sandbox();
        for (Tab t : Tab.values()) {
            var item = item(t.id(), null, Map.of("status", status()));
            item.editMeta(meta -> meta.setEnchantmentGlintOverride(t == tab));
            inventory.setItem(layout.control(t.id()), item);
        }
        for (int i = 4; i < 8; i++)
            if (inventory.getItem(i) == null) inventory.setItem(i, item("border", null, Map.of()));
        put(
                "badge",
                null,
                Map.of(
                        "game",
                        session.getGameType().configurationName(),
                        "map",
                        session.getAreaName(),
                        "world",
                        sandbox
                                ? session.getTarget().worldName()
                                : GuiConfig.text("map-editor.menus.step-list.labels.bingo"),
                        "revision",
                        Objects.requireNonNullElse(config.getPrepareRevision(), 0),
                        "done",
                        session.doneCount(),
                        "total",
                        session.totalSteps(),
                        "status",
                        status()));
        if (tab == Tab.REPLICATION) replication();
        if (tab == Tab.SETTINGS) MapSettingsTab.settings(config).forEach(this::setting);
        if (tab == Tab.PREVIEW) preview();
        for (var step : session.getSteps()) {
            if (Tab.forStep(step) != tab || step.captureType() == StepCaptureType.STAMP) continue;
            if (step.captureType() == StepCaptureType.SCHEMATIC) {
                if (session.applicable(step)) source(step);
                continue;
            }
            if (!session.applicable(step)
                    || step.key().equals("area_type")
                    || step.key().equals("elimination_height")) continue;
            int index = rows.size() + 1;
            rows.add(
                    new Row(
                            () -> StepMenuGui.stepItem(session, step, index),
                            (m, p, click) -> spatial(m, p, click, step)));
        }
        page = layout.clampPage(page, rows.size());
        int pages = layout.pageCount(rows.size());
        for (int slot : layout.pageSlots(page, rows.size()))
            inventory.setItem(slot, rows.get(layout.index(page, slot, rows.size())).icon().get());
        if (page > 0) put("previous", null, Map.of());
        if (page + 1 < pages) put("next", null, Map.of("page", page + 2, "pages", pages));
        else inventory.setItem(layout.control("next"), item("back", null, Map.of()));
        put("visualizer", null, Map.of("state", visualizerState()));
        for (String action : ACTIONS) {
            if (!sandbox && action.equals("teleport")) continue;
            put(
                    action,
                    confirmation.pending(action, System.currentTimeMillis()) ? "confirm" : null,
                    Map.of());
        }
    }

    private static final List<String> ACTIONS =
            List.of("teleport", "save-draft", "discard-draft", "publish-stay", "publish", "exit");

    static Tab tabAt(MenuLayout layout, int slot) {
        for (Tab t : Tab.values()) if (layout.control(t.id()) == slot) return t;
        return null;
    }

    static String actionAt(MenuLayout layout, int slot) {
        for (String action : ACTIONS) if (layout.control(action) == slot) return action;
        return null;
    }

    private String visualizerState() {
        return !session.sandbox()
                ? GuiConfig.text("map-editor.menus.step-list.labels.local")
                : session.visualizerEnabled() ? "ON" : "OFF";
    }

    private void toggle(Player player) {
        if (!session.sandbox()) return;
        session.toggleVisualizer();
        if (session.visualizerEnabled()) StudioVisualizer.render(session, player);
    }

    private void source(PrepareStep step) {
        var region = session.replication().source();
        row(
                Material.STRUCTURE_BLOCK,
                session.replication().generated()
                        ? GuiConfig.text("map-editor.menus.step-list.labels.source")
                        : GuiConfig.text("map-editor.menus.step-list.labels.prebuilt-bounds"),
                (m, p, click) -> {
                    if (click.isRightClick()) {
                        p.closeInventory();
                        StudioGeometry.inspect(session, p, step.key());
                        return;
                    }
                    if (!session.correctWorld(p)) return;
                    var selection =
                            session.getPlugin().getWorldEditManager().getPlayerSelection(p, true);
                    session.replication().selectSource(selection[0], selection[1]);
                },
                region == null
                        ? GuiConfig.text("map-editor.menus.step-list.labels.unconfigured")
                        : region.min() + " → " + region.max(),
                GuiConfig.text("map-editor.menus.step-list.labels.capture"),
                GuiConfig.text("map-editor.menus.step-list.labels.restore"));
    }

    private void spatial(
            PrepareSessionManager manager, Player player, ClickType click, PrepareStep step) {
        if (click == ClickType.SHIFT_RIGHT && step.key().equals("introduction_spawn")) {
            session.getTarget().config().setIntroductionSpawnPoint(null);
            session.markDirty();
        } else if (click.isRightClick()
                && session.sandbox()
                && (step.captureType() == StepCaptureType.STAND_AND_RUN
                        || step.captureType() == StepCaptureType.WE_SELECTION
                        || step.key().equals("countdown_block_disappearance"))) {
            player.closeInventory();
            StudioGeometry.inspect(session, player, step.key());
        } else manager.handleStepClick(player, session, step.key());
    }

    private void replication() {
        var r = session.replication();
        if (!r.supported()) {
            row(
                    Material.GRASS_BLOCK,
                    GuiConfig.text("map-editor.menus.step-list.labels.single-title"),
                    (m, p, c) -> navigate(Tab.SPATIAL),
                    GuiConfig.text("map-editor.menus.step-list.labels.single-hint"),
                    GuiConfig.text("map-editor.menus.step-list.labels.spatial-return"));
            return;
        }
        var config = session.getTarget().config();
        if (config instanceof FourArenaConfig || config instanceof HotyCodyDuskyConfig)
            row(
                    Material.REPEATER,
                    GuiConfig.text("map-editor.menus.step-list.labels.mode") + r.mode(),
                    (m, p, c) -> {
                        if (confirmation.confirm("mode", System.currentTimeMillis()))
                            r.toggleMode();
                    },
                    r.generated()
                            ? GuiConfig.text("map-editor.menus.step-list.labels.switch-prebuilt")
                            : GuiConfig.text("map-editor.menus.step-list.labels.switch-generated"),
                    confirmation.pending("mode", System.currentTimeMillis())
                            ? GuiConfig.text("map-editor.menus.step-list.labels.switch-confirm")
                            : GuiConfig.text("map-editor.menus.step-list.labels.switch-hint"));
        if (config instanceof FourArenaConfig || !r.generated())
            row(
                    Material.BRICKS,
                    GuiConfig.text("map-editor.menus.step-list.labels.fixed-count") + r.count(),
                    (m, p, c) -> {},
                    GuiConfig.text("map-editor.menus.step-list.labels.fixed"));
        else
            setting(
                    StudioSetting.integer(
                            "replication.count",
                            GuiConfig.text("map-editor.menus.step-list.labels.count"),
                            r::count,
                            r::changeCount,
                            1,
                            r.maxCount(),
                            1,
                            null));
        if (!r.generated() && config instanceof FrostbiteConfig frost)
            setting(
                    StudioSetting.number(
                            "replication.spacing",
                            GuiConfig.text("map-editor.menus.step-list.labels.spacing"),
                            frost::getCopySpacing,
                            frost::setCopySpacing,
                            64,
                            4096));
        if (r.generated()) {
            row(
                    Material.PISTON,
                    GuiConfig.text("map-editor.menus.step-list.labels.sync"),
                    (m, p, c) -> {
                        if (r.source() == null && !(config instanceof RobotConfig)) {
                            if (!session.correctWorld(p)) return;
                            var selection =
                                    session.getPlugin()
                                            .getWorldEditManager()
                                            .getPlayerSelection(p, true);
                            r.selectSource(selection[0], selection[1]);
                        }
                        m.sync(p, session, false);
                    },
                    status(),
                    GuiConfig.text("map-editor.menus.step-list.labels.sync-hint"),
                    r.source() == null
                            ? GuiConfig.text("map-editor.menus.step-list.labels.sync-selection")
                            : GuiConfig.text("map-editor.menus.step-list.labels.auto-sync"));
        }
        if (session.step("spawns") != null
                && !r.generated()
                && config
                        instanceof
                        ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig) {
            var first = session.step("spawns");
            rows.add(
                    new Row(
                            () -> StepMenuGui.stepItem(session, first, 1),
                            (m, p, c) -> m.handleStepClick(p, session, first.key())));
        }
    }

    private void setting(StudioSetting s) {
        var config = session.getTarget().config();
        var lore = new ArrayList<String>();
        lore.add(s.key());
        String value = s.value();
        if (s.key().equals("timer"))
            value =
                    config.timerOverride() == null
                            ? GuiConfig.text(
                                    "map-editor.menus.step-list.labels.inherited",
                                    Map.of("value", value))
                            : GuiConfig.text(
                                    "map-editor.menus.step-list.labels.override",
                                    Map.of("value", value));
        if (s.decimal() && config instanceof TNTRunConfig c && c.getEliminationY() == null)
            value =
                    c.hasEliminationHeight()
                            ? GuiConfig.text("map-editor.menus.step-list.labels.floor")
                                    + value
                                    + ")"
                            : GuiConfig.text("map-editor.menus.step-list.labels.suggested") + value;
        lore.add(GuiConfig.text("map-editor.menus.step-list.labels.current") + value);
        if (s.text()) lore.add(GuiConfig.text("map-editor.menus.step-list.labels.phase-hint"));
        else if (!s.choices().isEmpty())
            lore.add(GuiConfig.text("map-editor.menus.step-list.labels.cycle"));
        else {
            lore.add(
                    GuiConfig.text(
                            "map-editor.menus.step-list.labels.adjust", Map.of("step", s.step())));
            lore.add(GuiConfig.text("map-editor.menus.step-list.labels.exact"));
        }
        if (s.reset() != null)
            lore.add(
                    s.text()
                            ? GuiConfig.text("map-editor.menus.step-list.labels.delete-phase")
                            : GuiConfig.text("map-editor.menus.step-list.labels.reset"));
        row(
                s.key().equals("timer")
                        ? Material.CLOCK
                        : s.text()
                                ? Material.PAPER
                                : !s.choices().isEmpty() ? Material.LEVER : Material.COMPARATOR,
                s.name(),
                (m, p, c) -> {
                    if (c == ClickType.SHIFT_RIGHT && s.reset() != null) edit(m, p, s.reset());
                    else if (s.text() || c.isShiftClick() && s.choices().isEmpty()) {
                        String initial = s.current().get();
                        AnvilInputGui.openEditorText(
                                p,
                                session,
                                s.name(),
                                "null".equals(initial) ? "" : initial,
                                text -> validateInput(s, text),
                                text -> {
                                    if (!usable(m, p)) return;
                                    edit(m, p, () -> s.exact(text));
                                    refresh();
                                    p.openInventory(inventory);
                                },
                                () -> {
                                    if (usable(m, p)) p.openInventory(inventory);
                                });
                    } else edit(m, p, () -> s.adjust(c.isRightClick()));
                },
                lore.toArray(String[]::new));
    }

    private static String validateInput(StudioSetting setting, String input) {
        try {
            if (setting.text()) {
                String[] parts = input.split(":", -1);
                if (parts.length != 4)
                    return GuiConfig.text("map-editor.menus.step-list.labels.phase-format");
                for (String part : parts) Integer.parseInt(part);
            } else if (setting.decimal()) {
                if (!Double.isFinite(Double.parseDouble(input)))
                    return MapEditorMessages.MAP_EDITOR_INPUT_INVALID_NUMBER;
            } else Long.parseLong(input);
            return null;
        } catch (NumberFormatException invalid) {
            return MapEditorMessages.MAP_EDITOR_INPUT_INVALID_NUMBER;
        }
    }

    private void edit(PrepareSessionManager m, Player p, Runnable change) {
        var config = session.getTarget().config();
        String before =
                config instanceof SkyIslandConfig ? config.captureRuntimeConfiguration() : null;
        try {
            change.run();
            if (config instanceof SkyIslandConfig sky) SkyIslandSettings.from(sky);
        } catch (IllegalArgumentException invalid) {
            if (before != null) config.restoreRuntimeConfiguration(before);
            CoreMessages.sendAdminError(p, invalid.getMessage());
            return;
        }
        session.markDirty();
        m.refreshSidebar(p);
    }

    private void preview() {
        row(
                Material.SPYGLASS,
                GuiConfig.text("map-editor.menus.step-list.labels.visualizer") + visualizerState(),
                (m, p, c) -> toggle(p),
                GuiConfig.text("map-editor.menus.step-list.labels.visualizer-hint"));
        if (session.sandbox()) revisions();
        var errors = session.getFlow().validate(session);
        row(
                errors.isEmpty() ? Material.LIME_DYE : Material.BOOK,
                GuiConfig.text("map-editor.menus.step-list.labels.validation")
                        + (errors.isEmpty()
                                ? GuiConfig.text("map-editor.menus.step-list.labels.passed")
                                : errors.size()
                                        + GuiConfig.text(
                                                "map-editor.menus.step-list.labels.pending-count")),
                (m, p, c) -> {},
                GuiConfig.text("map-editor.menus.step-list.labels.recheck"));
        for (String error : errors) {
            var step =
                    session.getSteps().stream()
                            .filter(session::applicable)
                            .filter(s -> Objects.equals(error, session.validationLabel(s)))
                            .findFirst()
                            .orElse(null);
            row(
                    Material.RED_DYE,
                    Objects.toString(
                            error, GuiConfig.text("map-editor.menus.step-list.labels.invalid")),
                    (m, p, c) -> {
                        if (step != null
                                && (step.captureType() == StepCaptureType.LIST
                                        || step.captureType() == StepCaptureType.SELECT
                                                && Tab.forStep(step) == Tab.SPATIAL))
                            m.handleStepClick(p, session, step.key());
                        else navigate(step == null ? errorTab(error) : Tab.forStep(step));
                    },
                    GuiConfig.text("map-editor.menus.step-list.labels.locate"));
        }
    }

    private Tab errorTab(String error) {
        String text = Objects.toString(error, "");
        if (text.startsWith("area1") && session.replication().generated()) return Tab.SPATIAL;
        if (text.startsWith("area") || text.contains("replication.")) return Tab.REPLICATION;
        if (text.contains("time") || text.contains("shrink") || text.contains("boundary"))
            return Tab.SETTINGS;
        return Tab.SPATIAL;
    }

    private void revisions() {
        try {
            var id = new MapTemplateId(session.getGameType(), session.getAreaName());
            var store = session.getPlugin().getWorldManager().templates();
            var manifest = store.readManifest(id).orElse(null);
            int previous = manifest == null ? 0 : manifest.previousRevision();
            var mode =
                    manifest == null
                            ? TemplateConsumptionMode.defaultFor(session.getGameType())
                            : manifest.consumptionMode();
            row(
                    Material.BOOKSHELF,
                    GuiConfig.text("map-editor.menus.step-list.labels.current-revision")
                            + (manifest == null ? 0 : manifest.currentRevision()),
                    (m, p, c) -> {},
                    GuiConfig.text("map-editor.menus.step-list.labels.previous-revision")
                            + (previous > 0
                                    ? "rev_" + previous
                                    : GuiConfig.text("map-editor.menus.step-list.labels.none")),
                    GuiConfig.text("map-editor.menus.step-list.labels.consumption") + mode,
                    GuiConfig.text("map-editor.menus.step-list.labels.draft")
                            + (store.hasDraft(id)
                                    ? GuiConfig.text("map-editor.menus.step-list.labels.present")
                                    : GuiConfig.text("map-editor.menus.step-list.labels.none")));
            if (previous > 0) {
                String action = "rollback-" + previous;
                row(
                        Material.RECOVERY_COMPASS,
                        GuiConfig.text("map-editor.menus.step-list.labels.rollback") + previous,
                        (m, p, c) -> {
                            if (confirmation.confirm(action, System.currentTimeMillis())) {
                                p.closeInventory();
                                m.handleActionClick(p, session, "rollback");
                            }
                        },
                        GuiConfig.text("map-editor.menus.step-list.labels.rollback-hint"),
                        confirmation.pending(action, System.currentTimeMillis())
                                ? GuiConfig.text(
                                        "map-editor.menus.step-list.labels.rollback-confirm")
                                : GuiConfig.text("map-editor.menus.step-list.labels.confirm"));
            }
        } catch (IOException e) {
            row(
                    Material.BARRIER,
                    GuiConfig.text("map-editor.menus.step-list.labels.unavailable"),
                    (m, p, c) -> {},
                    e.getMessage());
        }
    }

    private boolean usable(PrepareSessionManager m, Player p) {
        return m.currentConnection(p, session)
                && p.hasPermission("cc.admin")
                && session.getTarget().canSaveMap()
                && session.getFlow().canEdit(m, p, session);
    }

    public void handleClick(PrepareSessionManager m, InventoryClickEvent event, Player p) {
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()
                || !available(m, p)
                || !usable(m, p)) return;
        var click = event.getClick();
        if (!(click == ClickType.LEFT
                || click == ClickType.RIGHT
                || click == ClickType.SHIFT_LEFT
                || click == ClickType.SHIFT_RIGHT)) return;
        int slot = event.getRawSlot();
        try {
            var selected = tabAt(layout, slot);
            if (selected != null) {
                navigate(selected);
                refresh();
                return;
            }
            if (slot == layout.control("previous")) page = Math.max(0, page - 1);
            else if (slot == layout.control("next")) {
                if (page + 1 >= layout.pageCount(rows.size())) {
                    p.closeInventory();
                    return;
                }
                page++;
            } else if (slot == layout.control("visualizer")) toggle(p);
            else {
                var action = actionAt(layout, slot);
                if (action != null) {
                    if (action.equals("teleport") && !session.sandbox()) return;
                    if (action.equals("discard-draft")
                            && !confirmation.confirm(action, System.currentTimeMillis())) {
                        refresh();
                        return;
                    }
                    p.closeInventory();
                    m.handleActionClick(p, session, action);
                    return;
                }
                int index = layout.index(page, slot, rows.size());
                if (index < 0 || index >= rows.size()) return;
                rows.get(index).action().click(m, p, click);
            }
        } catch (RuntimeException invalid) {
            CoreMessages.sendAdminError(
                    p,
                    Objects.toString(
                            invalid.getMessage(),
                            MapEditorMessages.MAP_EDITOR_STEP_SELECT_TWO_WORLDEDIT_ENDPOINTS));
        }
        if (m.getSession(p) == session
                && p.getOpenInventory().getTopInventory().getHolder() == this) {
            m.refreshSidebar(p);
            refresh();
        }
    }
}
