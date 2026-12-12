package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.api.game.dodgebolt.model.DodgeboltSide;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.bukkit.*;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class DodgeboltPickupTest {
    private final UUID right = UUID.randomUUID(),
            left = UUID.randomUUID(),
            token = UUID.randomUUID();
    private final List<UUID> removed = new ArrayList<>();
    private Object previous;
    private DodgeboltArea owner, idle;
    private DodgeboltHandler first, second;
    private Item item;
    private Player player;

    @BeforeEach
    void setup() throws Exception {
        previous = field(Bukkit.class, "server").get(null);
        World world = proxy(World.class, (p, m, a) -> null);
        player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> right;
                                    case "getGameMode" -> GameMode.SURVIVAL;
                                    case "getLocation" -> new Location(world, 1, 1, 1);
                                    default -> throw new AssertionError(m);
                                });
        item =
                proxy(
                        Item.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> token;
                                    case "remove" -> {
                                        removed.add(token);
                                        yield null;
                                    }
                                    default -> throw new AssertionError(m);
                                });
        field(Bukkit.class, "server")
                .set(
                        null,
                        proxy(
                                Server.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getPlayer" -> right.equals(a[0]) ? player : null;
                                            case "getEntity" -> token.equals(a[0]) ? item : null;
                                            default -> throw new AssertionError(m);
                                        }));
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "gameManager", allocate(GameManager.class));
        owner = allocate(DodgeboltArea.class);
        set(owner, "plugin", plugin);
        set(owner, "gameStageEnum", GameStageEnum.PROGRESS);
        var config = new DodgeboltConfig(plugin, "owner");
        config.setRightAreaPos1(new Vector(0, 0, 0));
        config.setRightAreaPos2(new Vector(2, 2, 2));
        set(owner, "gameConfig", config);
        var roster = DodgeboltRoster.select(Set.of(right), Set.of(left), Set.of()).orElseThrow();
        roster.startRound();
        set(owner, "roster", roster);
        set(
                owner,
                "rightChampionshipTeam",
                new ChampionshipTeam(1, "red", "red", "", Set.of(right), null) {});
        set(owner, "droppedTokens", new HashMap<>(Map.of(token, DodgeboltSide.RIGHT)));
        idle = allocate(DodgeboltArea.class);
        set(idle, "gameStageEnum", GameStageEnum.WAITING);
        set(idle, "droppedTokens", new HashMap<>());
        first = new DodgeboltHandler(plugin);
        first.setArea(owner);
        second = new DodgeboltHandler(plugin);
        second.setArea(idle);
    }

    @AfterEach
    void restore() throws Exception {
        field(Bukkit.class, "server").set(null, previous);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyOwningMapCanDecidePickupInEitherRegistrationOrder(boolean ownerFirst)
            throws Exception {
        var event = new EntityPickupItemEvent(player, item, 0);
        var handlers = ownerFirst ? List.of(first, second) : List.of(second, first);
        handlers.forEach(handler -> handler.onPickup(event));
        assertFalse(event.isCancelled());
        assertEquals(DodgeboltSide.RIGHT, owner.droppedTokenSide(item));
        var annotation =
                DodgeboltHandler.class
                        .getDeclaredMethod("onPickupComplete", EntityPickupItemEvent.class)
                        .getAnnotation(EventHandler.class);
        assertEquals(EventPriority.MONITOR, annotation.priority());
        assertTrue(annotation.ignoreCancelled());
        handlers.forEach(handler -> handler.onPickupComplete(event));
        assertNull(owner.droppedTokenSide(item));
        owner.clearDroppedTokens();
        assertTrue(removed.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"paused", "other-plugin", "partial", "other-side"})
    void failedOrIncompletePickupRemainsOwnedUntilRoundCleanup(String reason) throws Exception {
        if (reason.equals("paused")) set(owner, "paused", true);
        if (reason.equals("other-side"))
            set(owner, "droppedTokens", new HashMap<>(Map.of(token, DodgeboltSide.LEFT)));
        var event = new EntityPickupItemEvent(player, item, reason.equals("partial") ? 1 : 0);
        first.onPickup(event);
        if (reason.equals("other-plugin")) event.setCancelled(true);
        assertEquals(!reason.equals("partial"), event.isCancelled());
        first.onPickupComplete(event);
        idle.clearDroppedTokens();
        assertTrue(removed.isEmpty());
        assertNotNull(owner.droppedTokenSide(item));
        owner.clearDroppedTokens();
        owner.clearDroppedTokens();
        assertEquals(List.of(token), removed);
        assertNull(owner.droppedTokenSide(item));
    }
}
