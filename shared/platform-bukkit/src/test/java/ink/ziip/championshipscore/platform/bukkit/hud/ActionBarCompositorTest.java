package ink.ziip.championshipscore.platform.bukkit.hud;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile.Priority;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleFunction;

class ActionBarCompositorTest {
    final AtomicLong clock = new AtomicLong();
    final ActionBarCompositor bars = new ActionBarCompositor(clock::get);
    final UUID id = UUID.randomUUID();
    static final DoubleFunction<Component> SCORE = amount -> Component.text("+" + (int) amount);

    static String plain(Component value) {
        return PlainTextComponentSerializer.plainText().serialize(value);
    }

    @Test
    void liveStatusAndIdleExpiry() {
        bars.ambient(id, Component.text("start"));
        assertEquals("start │ refill", plain(bars.pushToast(id, "kit", Component.text("refill"))));
        for (int tick = 1; tick < 44; tick++) {
            clock.addAndGet(50);
            assertEquals(tick + " │ refill", plain(bars.ambient(id, Component.text(tick))));
        }
        var sent = new ArrayList<Component>();
        clock.addAndGet(50);
        bars.expire((player, line) -> sent.add(line));
        bars.expire((player, line) -> sent.add(line));
        assertEquals(List.of(Component.text(43)), sent);
        clock.addAndGet(1600);
        assertEquals("+4", plain(bars.pushScoreToast(id, "self", 4, SCORE)));
        clock.addAndGet(2200);
        bars.expire((player, line) -> sent.add(line));
        assertEquals(Component.empty(), sent.getLast());
        assertEquals("new", plain(bars.ambient(id, Component.text("new"))));
    }

    @Test
    void rollingMergeWindowIsPerPlayerAndCategory() {
        bars.ambient(id, Component.text("hud"));
        clock.set(1500);
        assertEquals("hud │ +4", plain(bars.pushScoreToast(id, "self", 4, SCORE)));
        clock.addAndGet(1000);
        assertEquals("+8", plain(bars.pushScoreToast(id, "self", 4, SCORE)));
        clock.addAndGet(999);
        assertEquals("+12", plain(bars.pushScoreToast(id, "self", 4, SCORE)));
        assertEquals("+4", plain(bars.pushScoreToast(UUID.randomUUID(), "self", 4, SCORE)));
        clock.addAndGet(1001);
        assertEquals("+4", plain(bars.pushScoreToast(id, "self", 4, SCORE)));
        assertEquals("+5", plain(bars.pushScoreToast(id, "team", 5, SCORE)));
        bars.clear(id);
        assertEquals("next", plain(bars.ambient(id, Component.text("next"))));
    }

    @Test
    void microThrottleIgnoresSuppressedTicksAndOtherPlayers() {
        var profile = new SoundCueProfile(clock::get);
        assertTrue(profile.allowMicro(id));
        clock.set(799);
        assertFalse(profile.allowMicro(id));
        assertTrue(profile.allowMicro(UUID.randomUUID()));
        clock.set(800);
        assertTrue(profile.allowMicro(id));
        profile.clear(id);
        assertTrue(profile.allowMicro(id));
    }

    @Test
    void suppressedMicroDoesNotPostponeTheNextAudibleAward() {
        var profile = new SoundCueProfile(clock::get);
        assertTrue(profile.claimScore(id, Priority.MICRO));
        clock.set(799);
        assertFalse(profile.claimScore(id, Priority.MICRO));
        clock.set(800);
        assertTrue(profile.claimScore(id, Priority.MICRO));
    }

    @Test
    void awardsLandingTogetherSoundOnceAtTheStrongestLevel() {
        var profile = new SoundCueProfile(clock::get);
        assertTrue(profile.claimScore(id, Priority.PERSONAL));
        assertFalse(profile.claimScore(id, Priority.PERSONAL));
        assertFalse(profile.claimScore(id, Priority.MICRO));
        assertTrue(profile.claimScore(UUID.randomUUID(), Priority.MICRO));
        assertTrue(
                profile.claimScore(id, Priority.KILL),
                "a kill still confirms over a smaller award");
        assertFalse(profile.claimScore(id, Priority.TEAM), "the kill cue absorbs its own points");
        clock.set(250);
        assertTrue(profile.claimScore(id, Priority.MICRO));
        profile.clear(id);
        assertTrue(profile.claimScore(id, Priority.MICRO));
    }

    @Test
    void focusYieldsToGameplayAndKeepsScorePills() {
        var focus = Component.text("focus");
        assertEquals("focus", plain(bars.fallback(id, focus)));
        assertEquals("game", plain(bars.ambient(id, Component.text("game"))));
        assertNull(bars.fallback(id, focus));
        clock.set(1600);
        bars.pushToast(id, "score", Component.text("+15"));
        assertEquals("focus │ +15", plain(bars.fallback(id, focus)));
        assertEquals("next │ +15", plain(bars.fallback(id, Component.text("next"))));
    }
}
