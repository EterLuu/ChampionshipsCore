package ink.ziip.championshipscore.protocol;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class WorldProtocolTest {
    private final BinaryProtocolCodec codec = new BinaryProtocolCodec();
    private final UUID id = UUID.randomUUID();
    private final UUID runner = UUID.randomUUID();
    private final UUID hunter = UUID.randomUUID();
    private final UUID spectator = UUID.randomUUID();

    private MatchManifest hunt(int version, MatchRunMode mode, int duration, Set<UUID> runners) {
        return hunt(
                version,
                mode,
                duration,
                new MineHuntManifestPayload(30, runners, Map.of("title", "MineHunt")));
    }

    private MatchManifest hunt(
            int version, MatchRunMode mode, int duration, ManifestPayload payload) {
        return new MatchManifest(
                version,
                id,
                2,
                1234,
                "world-1",
                mode,
                duration,
                "config",
                payload,
                WorldBorderSpec.defaults(GameType.MINEHUNT),
                List.of(
                        new TeamSnapshot(1, "A", "RED", "#FF0000", List.of(runner)),
                        new TeamSnapshot(2, "B", "BLUE", "#0000FF", List.of(hunter))),
                List.of(
                        new PlayerSnapshot(runner, "Runner", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(hunter, "Hunter", ParticipantRole.PLAYER, 2),
                        new PlayerSnapshot(spectator, "Viewer", ParticipantRole.SPECTATOR, null)),
                null);
    }

    @Test
    void unrecognizedPayloadCannotImpersonateASupportedGame() {
        ManifestPayload unknown =
                new ManifestPayload() {
                    public GameType gameType() {
                        return GameType.MINEHUNT;
                    }

                    public Map<String, String> messages() {
                        return Map.of();
                    }

                    public ManifestPayload withMessages(Map<String, String> messages) {
                        return this;
                    }
                };
        assertThrows(
                IllegalArgumentException.class,
                () -> hunt(ProtocolVersion.CURRENT, MatchRunMode.DAILY, 0, unknown));
    }

    @Test
    void mineHuntHasNoBingoRulesAndCarriesAllThreeDimensions() {
        var original = hunt(13, MatchRunMode.DAILY, 0, Set.of(runner));
        assertEquals(new WorldBorderSpec(6000, 2000, 4000, 384, 192, 0), original.worldBorder());
        var overridden =
                original.withWorldBorder(new WorldBorderSpec(8000, 3000, 2000, 64, 128, 256));
        var decoded = codec.decodeManifest(codec.encodeManifest(overridden));
        assertEquals(overridden, decoded);
        assertEquals(GameType.MINEHUNT, decoded.gameType());
        assertEquals("minehunt", decoded.slotId());
        assertEquals(ClockPolicy.ELAPSED, decoded.clockPolicy());
        assertInstanceOf(MineHuntManifestPayload.class, decoded.payload());
        assertThrows(IllegalStateException.class, decoded::deck);
        var bundle = PresentationBundle.of(decoded.payload().messages());
        var compact = decoded.withPresentation(bundle.bundleId(), Map.of());
        assertEquals(compact, codec.decodeManifest(codec.encodeManifest(compact)));
        assertEquals(overridden, compact.withPresentation(null, decoded.payload().messages()));
    }

    @Test
    void nonDefaultSettingsAndBothFactionsSurviveCompaction() {
        var settings = new MineHuntSettings(45, 15, .45, .65, .20, 128, 8, 6, 5, 18);
        var payload =
                new MineHuntManifestPayload(
                        settings, Set.of(runner), Set.of(hunter), Map.of("game.name", "Hunt"));
        var manifest = hunt(13, MatchRunMode.DAILY, 0, payload);
        var bundle = PresentationBundle.of(payload.messages());
        var packed = manifest.withPresentation(bundle.bundleId(), Map.of());
        var received = codec.decodeManifest(codec.encodeManifest(packed));
        assertEquals(manifest, received.withPresentation(null, payload.messages()));
        assertEquals(Set.of(hunter), ((MineHuntManifestPayload) received.payload()).hunters());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        hunt(
                                13,
                                MatchRunMode.DAILY,
                                0,
                                new MineHuntManifestPayload(
                                        settings, Set.of(runner), Set.of(spectator), Map.of())));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new MineHuntManifestPayload(
                                settings, Set.of(runner), Set.of(runner), Map.of()));
    }

    @Test
    void validatesFrozenSettings() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntSettings(1, 2, .3, .7, 1.01, 180, 24, 8, 20, 12));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntSettings(1, 2, .3, Double.NaN, .15, 180, 24, 8, 20, 12));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntSettings(1, 2, -1, .7, .15, 180, 24, 8, 20, 12));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntSettings(1, 2, .3, .7, .15, 20, 24, 8, 20, 12));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MineHuntSettings(1, 2, .3, .7, .15, 180, 24, 8, 0, 12));
    }

    @Test
    void rejectsInvalidGenerationAndRoster() {
        assertThrows(
                IllegalArgumentException.class,
                () -> hunt(12, MatchRunMode.DAILY, 0, Set.of(runner)));
        assertThrows(
                IllegalArgumentException.class,
                () -> hunt(13, MatchRunMode.EVENT, 0, Set.of(runner)));
        assertThrows(
                IllegalArgumentException.class,
                () -> hunt(13, MatchRunMode.DAILY, 60, Set.of(runner)));
        assertThrows(
                IllegalArgumentException.class,
                () -> hunt(13, MatchRunMode.DAILY, 0, Set.of(spectator)));
        assertThrows(
                IllegalArgumentException.class,
                () -> hunt(13, MatchRunMode.DAILY, 0, Set.of(runner, hunter)));
        assertThrows(
                IllegalArgumentException.class, () -> hunt(13, MatchRunMode.DAILY, 0, Set.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorldBorderSpec(2000, 500, 2000, 500, 251, 0));
        assertThrows(
                IllegalArgumentException.class, () -> new WorldBorderSpec(2000, 500, 100, 0, 0, 0));
    }

    @Test
    void checksFrameVersionSlotAndClockBeforeDispatch() {
        var command = MatchMessages.command(id, 1, MatchCommandType.PREPARE).withSlot("minehunt");
        var event =
                MatchMessages.event(
                                id,
                                1,
                                2,
                                MatchEventType.HEARTBEAT,
                                Map.of("online", "1"),
                                Clock.systemUTC())
                        .withSlot("minehunt");
        assertEquals(command, codec.decodeCommand(codec.encodeCommand(command)));
        assertSame(command, command.withSlot(command.slotId()));
        assertSame(event, event.withSlot(event.slotId()));
        assertEquals(event, codec.decodeEvent(codec.encodeEvent(event)));
        assertEquals(ClockPolicy.ELAPSED, event.clockPolicy());
        var bytes = codec.encodeCommand(command);
        bytes[3] = '2';
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(bytes));
        bytes[3] = '3';
        bytes[13] = 'b';
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(bytes));
        assertThrows(IllegalArgumentException.class, () -> event.withSlot("world"));
    }

    @Test
    void legacyReceiptsAndCommandsAlwaysBelongToBingo() {
        for (int version : List.of(11, 12)) {
            var event =
                    new MatchEvent(
                            version,
                            UUID.randomUUID(),
                            id,
                            2,
                            4,
                            100,
                            MatchEventType.RELEASED,
                            Map.of("worlds", "reset"));
            var command =
                    new MatchCommand(
                            version,
                            UUID.randomUUID(),
                            id,
                            2,
                            100,
                            MatchCommandType.ABORT,
                            Map.of());
            assertEquals(event, codec.decodeEvent(codec.encodeEvent(event)));
            assertEquals(command, codec.decodeCommand(codec.encodeCommand(command)));
            assertSame(command, command.withSlot(command.slotId()));
            assertSame(event, event.withSlot(event.slotId()));
            assertEquals(GameType.BINGO, event.gameType());
            assertEquals(ClockPolicy.COUNTDOWN, command.clockPolicy());
            assertThrows(IllegalArgumentException.class, () -> event.withSlot("minehunt"));
        }
    }
}
