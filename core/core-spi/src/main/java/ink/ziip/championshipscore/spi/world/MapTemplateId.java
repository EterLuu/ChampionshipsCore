package ink.ziip.championshipscore.spi.world;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Preserve the exact directory name. Only Bukkit world names use normalized slugs. */
public record MapTemplateId(GameTypeEnum game, String map) {
    public static final MapTemplateId RIPTIDE_INTRODUCTION =
            system(GameTypeEnum.RiptideRush, "_introduction");

    public MapTemplateId {
        Objects.requireNonNull(game);
        Objects.requireNonNull(map);
        if (!TemplateConsumptionMode.isTemplateManaged(game)
                || map.isBlank()
                || !map.equals(map.strip())
                || map.startsWith(".")
                || map.endsWith(".")
                || map.contains("..")
                || map.matches("(?s).*[\\p{Cntrl}/\\\\:*?\"<>|].*")
                || map.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid template id");
    }

    public static MapTemplateId system(GameTypeEnum game, String map) {
        if (!map.startsWith("_") || map.length() == 1)
            throw new IllegalArgumentException("Expected an auxiliary map name");
        return new MapTemplateId(game, map);
    }

    public static String gameDirectory(GameTypeEnum game) {
        return switch (game) {
            case DragonEggCarnival -> "decarnival";
            case FrostbiteShowdown -> "frostbite-showdown";
            case FrostbiteConquest -> "frostbite-conquest";
            case Bingo -> throw new IllegalArgumentException("Bingo owns its dimensions");
            default -> game.name().toLowerCase(Locale.ROOT);
        };
    }

    public String gameSlug() {
        return gameDirectory(game);
    }

    public String mapPath() {
        return gameSlug() + "/" + map;
    }

    public String mapSlug() {
        String slug = map.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "_");
        if (slug.length() > 96 || !slug.matches(".*[a-z0-9].*"))
            return "map_" + UUID.nameUUIDFromBytes(map.getBytes(StandardCharsets.UTF_8));
        return slug;
    }

    public String instanceWorldName(int revision) {
        if (revision < 0) throw new IllegalArgumentException("Negative revision");
        return "inst_" + gameSlug() + "_" + mapSlug() + "_r" + revision;
    }

    public String runWorldName(String shortId) {
        if (!shortId.matches("[a-zA-Z0-9_-]+"))
            throw new IllegalArgumentException("Invalid run id");
        return "run_" + gameSlug() + "_" + shortId.toLowerCase(Locale.ROOT);
    }

    public String editWorldName() {
        return "edit_" + gameSlug() + "_" + mapSlug();
    }
}
