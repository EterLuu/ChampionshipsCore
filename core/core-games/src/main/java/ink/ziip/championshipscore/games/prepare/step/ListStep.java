package ink.ziip.championshipscore.games.prepare.step;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A list of configured locations (e.g. {@code escapee-spawn-points}). Add appends the player's
 * current location; clear empties the list. Considered set when the list is non-empty. Managed
 * through a small sub-GUI ({@code ListStepGui}) rather than a direct click.
 */
public class ListStep extends PrepareStep {

    private final Predicate<SetupTarget> emptyPredicate;
    private final Function<SetupTarget, List<ConfiguredLocation>> getter;
    private final BiConsumer<SetupTarget, List<ConfiguredLocation>> setter;
    private final BiConsumer<SetupTarget, ConfiguredLocation> adder;
    private final Consumer<SetupTarget> clearer;
    private final Function<SetupTarget, Integer> counter;

    public ListStep(
            @NotNull String key,
            @NotNull Component name,
            @NotNull Component description,
            @NotNull Material icon,
            @NotNull Function<SetupTarget, List<ConfiguredLocation>> getter,
            @NotNull BiConsumer<SetupTarget, List<ConfiguredLocation>> setter,
            @NotNull Predicate<SetupTarget> emptyPredicate,
            @NotNull BiConsumer<SetupTarget, ConfiguredLocation> adder,
            @NotNull Consumer<SetupTarget> clearer,
            @NotNull Function<SetupTarget, Integer> counter) {
        super(key, name, description, icon, StepCaptureType.LIST);
        this.getter = getter;
        this.setter = setter;
        this.emptyPredicate = emptyPredicate;
        this.adder = adder;
        this.clearer = clearer;
        this.counter = counter;
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return session != null && !emptyPredicate.test(session.getTarget());
    }

    protected ConfiguredLocation capturePoint(PrepareSession session, Player player) {
        return session.getTarget()
                .config()
                .capturePoint(TeleportPositions.centerOnBlock(player.getLocation()));
    }

    @Override
    public String listAdd(@NotNull PrepareSession session, @NotNull Player player) {
        adder.accept(session.getTarget(), capturePoint(session, player));
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_POINT_ADDED_CURRENT.replace(
                        "%count%", String.valueOf(listCount(session))));
    }

    @Override
    public String listClear(@NotNull PrepareSession session, @NotNull Player player) {
        clearer.accept(session.getTarget());
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_POINT_LIST_CLEARED);
    }

    @Override
    public int listCount(@NotNull PrepareSession session) {
        return counter.apply(session.getTarget());
    }

    @Override
    public @NotNull List<ListEntry> listEntries(@NotNull PrepareSession session) {
        List<ListEntry> entries = new ArrayList<>();
        List<ConfiguredLocation> values = values(session);
        for (int i = 0; i < values.size(); i++) {
            ConfiguredLocation value = values.get(i);
            entries.add(
                    new ListEntry(
                            GuiConfig.text(
                                    "map-editor.menus.list-editor.items.entry.title",
                                    java.util.Map.of("title", i + 1)),
                            List.of(formatLocation(value))));
        }
        return entries;
    }

    @Override
    public String listEdit(@NotNull PrepareSession session, @NotNull Player player, int index) {
        List<ConfiguredLocation> values = values(session);
        if (index < 0 || index >= values.size()) return null;
        values.set(index, capturePoint(session, player));
        setter.accept(session.getTarget(), values);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_UPDATED.replace(
                        "%order%", String.valueOf(index + 1)));
    }

    @Override
    public String listSetOrder(
            @NotNull PrepareSession session, @NotNull Player player, int index, int newOrder) {
        List<ConfiguredLocation> values = values(session);
        if (index < 0 || index >= values.size() || newOrder < 1 || newOrder > values.size())
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_SERIAL_NUMBER_BETWEEN.replace(
                            "%max%", String.valueOf(values.size())));
        ConfiguredLocation value = values.remove(index);
        values.add(newOrder - 1, value);
        setter.accept(session.getTarget(), values);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_POINT_ADJUSTED_TO.replace(
                        "%order%", String.valueOf(newOrder)));
    }

    @Override
    public String listRemove(@NotNull PrepareSession session, @NotNull Player player, int index) {
        List<ConfiguredLocation> values = values(session);
        if (index < 0 || index >= values.size()) return null;
        values.remove(index);
        setter.accept(session.getTarget(), values);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_DELETED.replace(
                        "%order%", String.valueOf(index + 1)));
    }

    public List<ConfiguredLocation> coordinates(PrepareSession session) {
        var rows = getter.apply(session.getTarget());
        return rows == null ? List.of() : rows;
    }

    public Location point(PrepareSession session, int index) {
        var points = getter.apply(session.getTarget());
        if (points == null || index < 0 || index >= points.size()) return null;
        return session.getTarget().config().runtimePoint(points.get(index));
    }

    private List<ConfiguredLocation> values(@NotNull PrepareSession session) {
        return values(getter.apply(session.getTarget()));
    }

    private static List<ConfiguredLocation> values(List<ConfiguredLocation> values) {
        return values == null ? new ArrayList<>() : new ArrayList<>(values);
    }

    private static String formatLocation(ConfiguredLocation location) {
        String prefix = location.world() == null ? "" : location.world() + " @ ";
        return prefix
                + format(location.x())
                + ", "
                + format(location.y())
                + ", "
                + format(location.z());
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
