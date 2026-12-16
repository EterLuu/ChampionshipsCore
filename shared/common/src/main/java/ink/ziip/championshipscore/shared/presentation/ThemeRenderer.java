package ink.ziip.championshipscore.shared.presentation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.HashMap;

/** Compile in dependency order so inserts are isolated from the surrounding template. */
public final class ThemeRenderer {
    public static final MiniMessage DEFAULT = create(ThemePalette.DEFAULT);

    private ThemeRenderer() {}

    public static MiniMessage create(ThemePalette theme) {
        var tags = TagResolver.builder().resolver(TagResolver.standard());
        theme.palette()
                .forEach((name, hex) -> tags.tag(name, Tag.styling(TextColor.fromHexString(hex))));
        var colors = MiniMessage.builder().tags(tags.build()).build();
        tags.tag("brand", Tag.selfClosingInserting(colors.deserialize(theme.brand())));
        var branded = MiniMessage.builder().tags(tags.build()).build();
        var prefixes = new HashMap<String, Component>();
        theme.prefixes().forEach((key, value) -> prefixes.put(key, branded.deserialize(value)));
        tags.resolver(
                TagResolver.resolver(
                        "prefix",
                        (args, ctx) -> {
                            String key = args.popOr("Missing prefix key").value();
                            var prefix = prefixes.get(key);
                            if (prefix == null || args.hasNext())
                                throw ctx.newException("Unknown prefix " + key);
                            return Tag.selfClosingInserting(prefix);
                        }));
        return MiniMessage.builder().tags(tags.build()).build();
    }

    /** Escape both backslashes and tag openers, even when an argument ends just before a tag. */
    public static String literal(String value) {
        return value.replace("\\", "\\\\").replace("<", "\\<").replace("§", "");
    }
}
