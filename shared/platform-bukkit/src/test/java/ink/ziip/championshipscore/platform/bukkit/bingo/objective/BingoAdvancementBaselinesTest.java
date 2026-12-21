package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class BingoAdvancementBaselinesTest {
    @Test
    void clearsOnlyNewDirectTargetsIncludingWhenTheObjectiveReturnsLater() {
        var baselines = new BingoAdvancementBaselines();
        var first = advancement("story/mine_stone");
        var replacement = advancement("story/obtain_armor");
        var revoked = new ArrayList<Advancement>();
        var player = player(UUID.randomUUID(), revoked);
        baselines.prepare(player, List.of(first, first));
        baselines.prepare(player, List.of(first));
        baselines.prepare(player, List.of(first, replacement));
        assertEquals(2, revoked.size());
        assertSame(first, revoked.get(0));
        assertSame(replacement, revoked.get(1));
        baselines.prepare(player, List.of());
        baselines.prepare(player, List.of(first));
        baselines.prepare(player(UUID.randomUUID(), revoked), List.of(first));
        assertEquals(4, revoked.size());
        assertSame(first, revoked.get(2));
        assertSame(first, revoked.get(3));
    }

    @Test
    void countsOnlyDistinctNonRecipeAdvancementsEarnedDuringThisMatch() {
        var progress = new BingoObjectiveProgressTracker();
        var id = UUID.randomUUID();
        progress.recordAdvancement(id, advancement("recipes/tools/stone_pickaxe"));
        progress.recordAdvancement(id, advancement("story/mine_stone"));
        progress.recordAdvancement(id, advancement("story/mine_stone"));
        progress.recordAdvancement(id, advancement("story/obtain_armor"));
        assertEquals(2, progress.count(id, "advancement_count"));
        progress.resetAll();
        progress.recordAdvancement(id, advancement("story/mine_stone"));
        assertEquals(1, progress.count(id, "advancement_count"));
    }

    private static Advancement advancement(String path) {
        return proxy(
                Advancement.class,
                (p, m, a) -> {
                    assertEquals("key", m.getName());
                    return NamespacedKey.minecraft(path);
                });
    }

    private static Player player(UUID id, List<Advancement> revoked) {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "getAdvancementProgress" ->
                                    proxy(
                                            AdvancementProgress.class,
                                            (o, method, args) ->
                                                    switch (method.getName()) {
                                                        case "getAwardedCriteria" ->
                                                                List.of("criterion");
                                                        case "revokeCriteria" ->
                                                                revoked.add((Advancement) a[0]);
                                                        default ->
                                                                throw new AssertionError(
                                                                        method.getName());
                                                    });
                            default -> throw new AssertionError(m.getName());
                        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
