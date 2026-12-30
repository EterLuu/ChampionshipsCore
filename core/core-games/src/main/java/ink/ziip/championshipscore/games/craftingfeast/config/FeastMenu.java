package ink.ziip.championshipscore.games.craftingfeast.config;

import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes.Reachability;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastCluePricing;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuestProfile;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;

import java.util.*;

public record FeastMenu(
        List<FeastRequest> orders, List<FeastGuestProfile> specials, List<FeastGuestProfile> vips) {
    static FeastMenu read(MapSettings settings, int vipBonus) {
        var orders = requests(settings);
        if (orders.isEmpty()) settings.reject("requests");
        return new FeastMenu(
                orders,
                guests(settings, "special-guests", null),
                guests(settings, "vip-guests", vipBonus));
    }

    private static List<FeastGuestProfile> guests(
            MapSettings settings, String path, Integer vipBonus) {
        if (!settings.has(path)) return List.of();
        var guests = settings.section(path);
        var result = new ArrayList<FeastGuestProfile>();
        for (String id : guests.keys()) {
            var guest = guests.section(id);
            String name = guest.has("name") ? guest.text("name") : id;
            String entity = vipBonus == null ? guest.text("entity") : "VILLAGER";
            Integer bonus = vipBonus;
            if (bonus == null)
                bonus =
                        guest.has("bonus-percent")
                                ? guest.integer("bonus-percent", 0, 300)
                                : Integer.valueOf(0);
            if (name == null || name.isBlank()) guest.reject("name");
            var orders = requests(guest);
            if (orders.isEmpty()) guest.reject("requests");
            if (entity == null
                    || !FeastGuestProfile.ENTITIES.contains(entity)
                    || vipBonus == null && entity.equals("VILLAGER")) {
                guest.reject("entity");
                continue;
            }
            if (bonus == null || orders.isEmpty()) continue;
            int percent = bonus;
            var profile =
                    guest.read("", raw -> new FeastGuestProfile(id, name, entity, percent, orders));
            if (profile != null) result.add(profile);
        }
        return List.copyOf(result);
    }

    static List<FeastRequest> requests(MapSettings parent) {
        if (!parent.has("requests")) return List.of();
        var requests = parent.section("requests");
        var result = new ArrayList<FeastRequest>();
        for (String id : requests.keys()) {
            var order = requests.section(id);
            boolean clue = order.has("answers");
            if (clue && order.has("material")) order.reject("material");
            var name = clue || order.has("name") ? order.text("name") : id;
            var answers = EnumSet.noneOf(Material.class);
            if (clue) {
                var values =
                        order.read("answers", raw -> raw instanceof List<?> list ? list : null);
                if (values != null) {
                    if (values.isEmpty()) order.reject("answers");
                    for (int i = 0; i < values.size(); i++) {
                        Material item =
                                values.get(i) instanceof String key
                                        ? Material.matchMaterial(key)
                                        : null;
                        if (item == null) order.reject("answers[" + i + "]");
                        else answers.add(item);
                    }
                }
            } else {
                var item =
                        order.read(
                                "material",
                                raw ->
                                        raw instanceof String key
                                                ? Material.matchMaterial(key)
                                                : null);
                if (item != null) answers.add(item);
            }
            Integer amount =
                    order.has("amount")
                            ? order.integer("amount", 1, clue ? 1 : 64)
                            : Integer.valueOf(1);
            var points = order.integer("points", 1, 10000);
            var profession = order.has("profession") ? order.text("profession") : null;
            var biome = order.has("biome") ? order.text("biome") : null;
            if (name == null || name.isBlank()) order.reject("name");
            if (profession != null && profession.isBlank()) order.reject("profession");
            if (biome != null && biome.isBlank()) order.reject("biome");
            if (amount == null || points == null || answers.isEmpty() || name == null) continue;
            var request =
                    order.read(
                            "",
                            raw ->
                                    new FeastRequest(
                                            id,
                                            name,
                                            answers,
                                            clue,
                                            amount,
                                            points,
                                            profession,
                                            biome));
            if (request != null) result.add(request);
        }
        return List.copyOf(result);
    }

    private List<FeastRequest> guestOrders() {
        List<FeastRequest> extra = new ArrayList<>();
        specials.forEach(g -> extra.addAll(g.requests()));
        vips.forEach(g -> extra.addAll(g.requests()));
        return extra;
    }

    public List<FeastRequest> allRequests() {
        var result = new ArrayList<>(orders);
        result.addAll(guestOrders());
        return List.copyOf(result);
    }

    FeastMenu resolve(Reachability available, boolean supplement, int vipBonus) {
        if (orders.isEmpty()) return this;
        var combined = this;
        if (supplement) {
            var ids = new HashSet<String>();
            allRequests().forEach(r -> ids.add(r.id()));
            var menu = FeastOrderSupplement.supplementMenu(orders, ids, available);
            menu.forEach(r -> ids.add(r.id()));
            var special = FeastOrderSupplement.supplementSpecialGuests(specials, ids, available);
            special.forEach(g -> g.requests().forEach(r -> ids.add(r.id())));
            var vip = FeastOrderSupplement.supplementVipGuests(vips, vipBonus, ids, available);
            combined = new FeastMenu(menu, special, vip);
        }
        var priced =
                FeastCluePricing.calibrateMenu(
                        combined.orders,
                        combined.guestOrders(),
                        available.raw(),
                        available.available());
        return new FeastMenu(priced, combined.specials, combined.vips);
    }

    void validate(MapSettings settings, Reachability available) {
        Set<String> ids = new HashSet<>();
        validate(settings, available, ids, "requests.", orders);
        for (var guest : specials)
            validate(
                    settings,
                    available,
                    ids,
                    "special-guests." + guest.id() + ".requests.",
                    guest.requests());
        for (var guest : vips)
            validate(
                    settings,
                    available,
                    ids,
                    "vip-guests." + guest.id() + ".requests.",
                    guest.requests());
    }

    private static void validate(
            MapSettings settings,
            Reachability available,
            Set<String> ids,
            String path,
            List<FeastRequest> requests) {
        for (var request : requests) {
            var key = path + request.id();
            if (!ids.add(request.id())) settings.reject(key);
            if (!available.canFulfill(request)) settings.reject(key);
            if (request.answers().stream()
                    .anyMatch(item -> !item.isItem() || request.amount() > item.getMaxStackSize()))
                settings.reject(key);
            if (request.profession() != null)
                settings.read(
                        key + ".profession",
                        ignored ->
                                Registry.VILLAGER_PROFESSION.get(
                                        NamespacedKey.minecraft(request.profession())));
            if (request.biome() != null)
                settings.read(
                        key + ".biome",
                        ignored ->
                                Registry.VILLAGER_TYPE.get(
                                        NamespacedKey.minecraft(request.biome())));
        }
    }
}
