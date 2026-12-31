package ink.ziip.championshipscore.platform.bukkit.player;

import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;

/** Frozen vocabulary with bundled defaults for older world manifests. */
public final class SpectatorStyle {
    private static final String PREFIX = "spectator.view.";
    private static final Map<String, String> DEFAULTS = defaults();
    private final Map<String, String> values;
    private final RichMessageFormat format;

    private static Map<String, String> defaults() {
        try (var in =
                SpectatorStyle.class.getResourceAsStream("/presentation/spectator-view.yml")) {
            var yaml =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(in), StandardCharsets.UTF_8));
            var result = new HashMap<String, String>();
            for (var key : yaml.getKeys(true))
                if (yaml.isString(key)) result.put(PREFIX + key, yaml.getString(key));
            return Map.copyOf(result);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public static Map<String, String> snapshot(Function<String, String> read) {
        var result = new HashMap<String, String>();
        DEFAULTS.forEach(
                (key, fallback) -> {
                    var value = read.apply(key);
                    result.put(key, value == null || key.equals(value) ? fallback : value);
                });
        return Map.copyOf(result);
    }

    public SpectatorStyle(Map<String, String> values, RichMessageFormat format) {
        this.values = values;
        this.format = format;
    }

    public String raw(String key) {
        return values.getOrDefault(PREFIX + key, DEFAULTS.get(PREFIX + key));
    }

    public Component text(String key, Map<String, Component> args) {
        return ComponentTemplates.render(format.parse(raw(key)), args)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
    }

    public String roleName(SpectatorRole role) {
        return raw("role." + role.name().toLowerCase(Locale.ROOT));
    }

    public Component role(SpectatorRole role) {
        return Component.text(roleName(role), role.color());
    }

    public Component name(SpectatorRole role, String name) {
        return Component.text("[" + roleName(role) + "] " + name, role.color());
    }

    /** Reserve a spacer before consuming a row. Never displace scores or the footer. */
    public List<Component> sidebar(List<Component> source, SpectatorRole role, Component team) {
        if (!role.watching() || source.isEmpty()) return source;
        var lines = new ArrayList<>(source);
        var row =
                team == null
                        ? text("identity", Map.of("%status%", role(role)))
                        : text("own-team", Map.of("%status%", role(role), "%team%", team));
        for (int i = 0; i < lines.size() - 1; i++) {
            var plain =
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                            .plainText()
                            .serialize(lines.get(i));
            if (plain.isBlank()
                    || plain.codePoints()
                            .allMatch(
                                    cp ->
                                            Character.UnicodeBlock.of(cp)
                                                    == Character.UnicodeBlock.BOX_DRAWING)) {
                lines.set(i, row);
                return lines;
            }
        }
        if (lines.size() < 15) lines.add(Math.min(2, lines.size() - 1), row);
        else lines.set(0, lines.getFirst().append(Component.space()).append(row));
        return lines;
    }

    public ItemStack button(SpectatorView view) {
        var item =
                new ItemStack(
                        switch (view) {
                            case DIM -> Material.GLASS;
                            case HIDDEN -> Material.GRAY_DYE;
                            case FULL -> Material.ENDER_EYE;
                        });
        item.editMeta(
                meta -> {
                    var mode = Component.text(raw("mode." + view.name().toLowerCase(Locale.ROOT)));
                    meta.displayName(text("button", Map.of("%mode%", mode)));
                    meta.lore(List.of(text("hint", Map.of())));
                });
        return item;
    }
}
