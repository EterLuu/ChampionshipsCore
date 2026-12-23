package ink.ziip.championshipscore.games.craftingfeast.config;

import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastCluePricing;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuestProfile;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Loads the bundled supplementary order catalog ({@code craftingfeast/order-pool.yml}) and merges
 * only the orders that are reachable from a map's own supplies, resource blocks, and workstations
 * without shadowing any map-authored request ID, exact dish material, or clue description.
 */
public final class FeastOrderSupplement {
    public static final String RESOURCE_PATH = "craftingfeast/order-pool.yml";

    public record VipEntry(String id, String name, List<FeastRequest> requests) {
        public VipEntry {
            requests = requests == null ? List.of() : List.copyOf(requests);
        }

        public boolean isStandaloneProfile() {
            return name != null && !name.isBlank();
        }
    }

    public record Catalog(
            List<FeastRequest> menuRequests,
            Map<String, List<FeastRequest>> specialByEntity,
            Map<String, VipEntry> vipEntries) {
        public Catalog {
            menuRequests = menuRequests == null ? List.of() : List.copyOf(menuRequests);
            specialByEntity =
                    specialByEntity == null
                            ? Map.of()
                            : Collections.unmodifiableMap(new LinkedHashMap<>(specialByEntity));
            vipEntries =
                    vipEntries == null
                            ? Map.of()
                            : Collections.unmodifiableMap(new LinkedHashMap<>(vipEntries));
        }
    }

    private static volatile Catalog cachedCatalog;

    private FeastOrderSupplement() {}

    public static Catalog catalog() {
        Catalog local = cachedCatalog;
        if (local != null) return local;
        synchronized (FeastOrderSupplement.class) {
            if (cachedCatalog == null) cachedCatalog = loadBundledCatalog();
            return cachedCatalog;
        }
    }

    static Catalog loadBundledCatalog() {
        try (InputStream stream =
                FeastOrderSupplement.class.getClassLoader().getResourceAsStream(RESOURCE_PATH)) {
            if (stream == null)
                throw new IllegalStateException(
                        "Missing bundled Crafting Feast order pool: " + RESOURCE_PATH);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            return parseCatalog(yaml);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE_PATH, e);
        } catch (InvalidConfigurationException e) {
            throw new IllegalStateException("Malformed bundled order pool: " + RESOURCE_PATH, e);
        }
    }

    public static Catalog parseCatalog(ConfigurationSection root) {
        if (root == null) return new Catalog(List.of(), Map.of(), Map.of());
        List<FeastRequest> menu =
                CraftingFeastConfig.parseRequests(root.getConfigurationSection("requests"));

        Map<String, List<FeastRequest>> specials = new LinkedHashMap<>();
        ConfigurationSection specialSection = root.getConfigurationSection("special-guests");
        if (specialSection != null) {
            for (String entityKey : specialSection.getKeys(false)) {
                ConfigurationSection entry = specialSection.getConfigurationSection(entityKey);
                if (entry == null) continue;
                String normalized = entityKey.toUpperCase(Locale.ROOT);
                specials.put(
                        normalized,
                        CraftingFeastConfig.parseRequests(
                                entry.getConfigurationSection("requests")));
            }
        }

        Map<String, VipEntry> vips = new LinkedHashMap<>();
        ConfigurationSection vipSection = root.getConfigurationSection("vip-guests");
        if (vipSection != null) {
            for (String vipId : vipSection.getKeys(false)) {
                ConfigurationSection entry = vipSection.getConfigurationSection(vipId);
                if (entry == null) continue;
                vips.put(
                        vipId,
                        new VipEntry(
                                vipId,
                                entry.getString("name"),
                                CraftingFeastConfig.parseRequests(
                                        entry.getConfigurationSection("requests"))));
            }
        }
        return new Catalog(menu, specials, vips);
    }

    public static List<FeastRequest> supplementMenu(
            List<FeastRequest> rawMenu,
            Set<String> reservedIds,
            FeastVanillaRecipes.Reachability reachability) {
        if (rawMenu == null
                || rawMenu.isEmpty()
                || reachability == null
                || reachability.made().isEmpty()) {
            return rawMenu == null ? List.of() : List.copyOf(rawMenu);
        }
        Set<String> usedIds = new HashSet<>(reservedIds);
        rawMenu.forEach(r -> usedIds.add(r.id()));
        Set<Material> existingExactMaterials = EnumSet.noneOf(Material.class);
        Set<String> existingClueNames = new HashSet<>();
        for (FeastRequest req : rawMenu) {
            if (req.clue()) existingClueNames.add(req.name().trim());
            else existingExactMaterials.add(req.material());
        }
        boolean netheriteToolsReachable =
                !Collections.disjoint(reachability.available(), FeastRequest.KITCHEN_TOOLS)
                        || !Collections.disjoint(
                                existingExactMaterials, FeastRequest.KITCHEN_TOOLS);

        List<FeastRequest> combined = new ArrayList<>(rawMenu);
        for (FeastRequest candidate : catalog().menuRequests()) {
            if (usedIds.contains(candidate.id())) continue;
            if (candidate.clue()) {
                if (existingClueNames.contains(candidate.name().trim())) continue;
                Set<Material> sanitized =
                        FeastCluePricing.sanitizeAnswers(
                                candidate.answers(), netheriteToolsReachable);
                if (Collections.disjoint(sanitized, reachability.available())) continue;
                usedIds.add(candidate.id());
                existingClueNames.add(candidate.name().trim());
                combined.add(
                        sanitized.equals(candidate.answers())
                                ? candidate
                                : new FeastRequest(
                                        candidate.id(),
                                        candidate.name(),
                                        sanitized,
                                        true,
                                        candidate.amount(),
                                        candidate.points(),
                                        candidate.profession(),
                                        candidate.biome()));
            } else {
                Material material = candidate.material();
                if (existingExactMaterials.contains(material)) continue;
                if (!reachability.made().contains(material)) continue;
                usedIds.add(candidate.id());
                existingExactMaterials.add(material);
                combined.add(candidate);
            }
        }
        return List.copyOf(combined);
    }

    public static List<FeastGuestProfile> supplementSpecialGuests(
            List<FeastGuestProfile> rawSpecials,
            Set<String> reservedIds,
            FeastVanillaRecipes.Reachability reachability) {
        if (rawSpecials == null
                || rawSpecials.isEmpty()
                || reachability == null
                || reachability.made().isEmpty()) {
            return rawSpecials == null ? List.of() : List.copyOf(rawSpecials);
        }
        Set<String> usedIds = new HashSet<>(reservedIds);
        for (FeastGuestProfile profile : rawSpecials)
            profile.requests().forEach(r -> usedIds.add(r.id()));

        Map<String, List<FeastRequest>> byEntity = catalog().specialByEntity();
        List<FeastGuestProfile> result = new ArrayList<>(rawSpecials.size());
        for (FeastGuestProfile profile : rawSpecials) {
            List<FeastRequest> extras = byEntity.get(profile.entity());
            if (extras == null || extras.isEmpty()) {
                result.add(profile);
                continue;
            }
            Set<Material> existingMaterials = EnumSet.noneOf(Material.class);
            for (FeastRequest req : profile.requests())
                if (!req.clue()) existingMaterials.add(req.material());

            List<FeastRequest> merged = new ArrayList<>(profile.requests());
            for (FeastRequest extra : extras) {
                if (usedIds.contains(extra.id())) continue;
                if (!extra.clue() && existingMaterials.contains(extra.material())) continue;
                if (!reachability.canFulfill(extra)) continue;
                usedIds.add(extra.id());
                if (!extra.clue()) existingMaterials.add(extra.material());
                merged.add(extra);
            }
            result.add(
                    merged.size() == profile.requests().size()
                            ? profile
                            : new FeastGuestProfile(
                                    profile.id(),
                                    profile.name(),
                                    profile.entity(),
                                    profile.bonusPercent(),
                                    merged));
        }
        return List.copyOf(result);
    }

    public static List<FeastGuestProfile> supplementVipGuests(
            List<FeastGuestProfile> rawVips,
            int vipBonusPercent,
            Set<String> reservedIds,
            FeastVanillaRecipes.Reachability reachability) {
        if (rawVips == null
                || rawVips.isEmpty()
                || reachability == null
                || reachability.made().isEmpty()) {
            return rawVips == null ? List.of() : List.copyOf(rawVips);
        }
        Set<String> usedIds = new HashSet<>(reservedIds);
        Set<String> existingProfileIds = new HashSet<>();
        for (FeastGuestProfile profile : rawVips) {
            existingProfileIds.add(profile.id());
            profile.requests().forEach(r -> usedIds.add(r.id()));
        }

        Map<String, VipEntry> vipEntries = catalog().vipEntries();
        List<FeastGuestProfile> result = new ArrayList<>();
        for (FeastGuestProfile profile : rawVips) {
            VipEntry supplement = vipEntries.get(profile.id());
            if (supplement == null || supplement.requests().isEmpty()) {
                result.add(profile);
                continue;
            }
            Set<Material> existingMaterials = EnumSet.noneOf(Material.class);
            for (FeastRequest req : profile.requests())
                if (!req.clue()) existingMaterials.add(req.material());

            List<FeastRequest> merged = new ArrayList<>(profile.requests());
            for (FeastRequest extra : supplement.requests()) {
                if (usedIds.contains(extra.id())) continue;
                if (!extra.clue() && existingMaterials.contains(extra.material())) continue;
                if (!reachability.canFulfill(extra)) continue;
                usedIds.add(extra.id());
                if (!extra.clue()) existingMaterials.add(extra.material());
                merged.add(extra);
            }
            result.add(
                    merged.size() == profile.requests().size()
                            ? profile
                            : new FeastGuestProfile(
                                    profile.id(),
                                    profile.name(),
                                    profile.entity(),
                                    profile.bonusPercent(),
                                    merged));
        }

        for (VipEntry entry : vipEntries.values()) {
            if (existingProfileIds.contains(entry.id()) || !entry.isStandaloneProfile()) continue;
            List<FeastRequest> reachableRequests = new ArrayList<>();
            Set<String> candidateIds = new HashSet<>();
            for (FeastRequest req : entry.requests()) {
                if (usedIds.contains(req.id())
                        || candidateIds.contains(req.id())
                        || !reachability.canFulfill(req)) continue;
                candidateIds.add(req.id());
                reachableRequests.add(req);
            }
            if (reachableRequests.size() >= 2) {
                usedIds.addAll(candidateIds);
                result.add(
                        new FeastGuestProfile(
                                entry.id(),
                                entry.name(),
                                "VILLAGER",
                                vipBonusPercent,
                                reachableRequests));
            }
        }
        return List.copyOf(result);
    }
}
