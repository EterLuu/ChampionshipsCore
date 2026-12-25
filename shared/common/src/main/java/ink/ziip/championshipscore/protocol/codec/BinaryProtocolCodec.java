package ink.ziip.championshipscore.protocol.codec;

import ink.ziip.championshipscore.protocol.ClockPolicy;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.ManifestPayload;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.BingoDimension;
import ink.ziip.championshipscore.protocol.bingo.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.bingo.BingoManifestPayload;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Dependency-free, length-prefixed wire codec used inside Redis stream payload fields. */
public final class BinaryProtocolCodec {
    private static final int WORLD_MAGIC = 0x43434233; // CCB3
    private static final int BUNDLE_MAGIC = 0x43434232; // CCB2
    private static final int PRESENTATION = 1;
    private static final int LEGACY_MAGIC = 0x43434231; // CCB1
    private static final int MANIFEST = 1;
    private static final int COMMAND = 2;
    private static final int EVENT = 3;
    // Stage-one v13 had only a non-negative freeze time here. Older workers reject this marker.
    private static final int MINEHUNT_SETTINGS = -1;
    private static final int MAX_STRING_BYTES = 4 * 1024 * 1024;

    /** Upper bound for the v13 routing header. SQL inbox updates avoid loading a full deck. */
    public static final int ROUTE_PREFIX_BYTES = 64;

    public static GameType persistedGame(byte[] manifestPrefix) {
        // Before v13 the only game was Bingo. Legacy rows can predate the binary codec.
        if (manifestPrefix == null || manifestPrefix.length < Integer.BYTES) return GameType.BINGO;
        try (var in = new DataInputStream(new ByteArrayInputStream(manifestPrefix))) {
            if (in.readInt() != WORLD_MAGIC) return GameType.BINGO;
            if (in.readUnsignedByte() != MANIFEST || in.readInt() != ProtocolVersion.WORLD_GAMES)
                throw new IOException("Wrong world manifest header");
            return readGame(in, ProtocolVersion.WORLD_GAMES);
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Malformed persisted world route", invalid);
        }
    }

    public byte[] encodeManifest(MatchManifest manifest) {
        ProtocolSupport.required(manifest, "manifest");
        return encode(
                MANIFEST,
                manifest.protocolVersion(),
                manifest.presentationBundleId(),
                out -> {
                    writeHeader(out, manifest.protocolVersion(), manifest.gameType());
                    writeUuid(out, manifest.matchId());
                    out.writeLong(manifest.epoch());
                    out.writeLong(manifest.createdAtEpochMilli());
                    writeString(out, manifest.workerId());
                    writeString(out, manifest.runMode().name());
                    out.writeInt(manifest.durationSeconds());
                    if (manifest.protocolVersion() >= ProtocolVersion.WORLD_GAMES) {
                        var spec = manifest.worldBorder();
                        out.writeInt(spec.overworldDiameter());
                        out.writeInt(spec.netherDiameter());
                        out.writeInt(spec.endDiameter());
                        out.writeInt(spec.overworldRadius());
                        out.writeInt(spec.netherRadius());
                        out.writeInt(spec.endRadius());
                    }
                    switch (manifest.payload()) {
                        case BingoManifestPayload bingo -> {
                            out.writeLong(bingo.cardSeed());
                            writeString(out, manifest.configHash());
                            writeBingoRules(
                                    out, bingo.scoring(), bingo.runtimeRules(), bingo.deck());
                        }
                        case MineHuntManifestPayload hunt -> {
                            writeString(out, manifest.configHash());
                            var settings = hunt.settings();
                            out.writeInt(MINEHUNT_SETTINGS);
                            out.writeInt(settings.hunterFreezeSeconds());
                            out.writeInt(settings.disconnectGraceSeconds());
                            out.writeDouble(settings.bedExplosionMultiplier());
                            out.writeDouble(settings.lavaDamageMultiplier());
                            out.writeDouble(settings.piglinPearlChance());
                            out.writeInt(settings.runnerRingRadius());
                            out.writeInt(settings.runnerRingJitter());
                            out.writeInt(settings.hunterCenterScatterRadius());
                            out.writeInt(settings.compassIntervalTicks());
                            out.writeInt(settings.verticalThreshold());
                            writeFaction(out, hunt.runners());
                            writeFaction(out, hunt.hunters());
                            writeAttributes(out, hunt.messages());
                        }
                        default ->
                                throw new IllegalArgumentException(
                                        "Unsupported world game payload");
                    }

                    writeSize(out, manifest.teams().size());
                    for (TeamSnapshot team : manifest.teams()) {
                        out.writeInt(team.id());
                        writeString(out, team.name());
                        writeString(out, team.colorName());
                        writeString(out, team.colorCode());
                        writeSize(out, team.members().size());
                        for (UUID member : team.members()) writeUuid(out, member);
                        out.writeDouble(team.points());
                    }

                    writeSize(out, manifest.participants().size());
                    for (PlayerSnapshot participant : manifest.participants()) {
                        writeUuid(out, participant.uuid());
                        writeString(out, participant.username());
                        writeString(out, participant.role().name());
                        out.writeBoolean(participant.teamId() != null);
                        if (participant.teamId() != null) out.writeInt(participant.teamId());
                        out.writeBoolean(participant.requiredAtStart());
                        out.writeDouble(participant.points());
                    }
                });
    }

    private static void writeFaction(DataOutputStream out, java.util.Set<UUID> faction)
            throws IOException {
        writeSize(out, faction.size());
        for (UUID id : new java.util.TreeSet<>(faction)) writeUuid(out, id);
    }

    private static java.util.Set<UUID> readFaction(DataInputStream in) throws IOException {
        var faction = new java.util.HashSet<UUID>();
        for (int i = readSize(in, "faction"); i > 0; i--)
            if (!faction.add(readUuid(in))) throw new IOException("Duplicate faction member");
        if (faction.isEmpty()) throw new IOException("Empty faction");
        return faction;
    }

    public MatchManifest decodeManifest(byte[] bytes) {
        return decode(
                bytes,
                MANIFEST,
                in -> {
                    int protocolVersion = in.readInt();
                    GameType game = readGame(in, protocolVersion);
                    UUID matchId = readUuid(in);
                    long epoch = in.readLong();
                    long createdAt = in.readLong();
                    String workerId = readString(in);
                    MatchRunMode runMode = readEnum(in, MatchRunMode.class);
                    int duration = in.readInt();
                    WorldBorderSpec border =
                            protocolVersion < ProtocolVersion.WORLD_GAMES
                                    ? WorldBorderSpec.defaults(game)
                                    : new WorldBorderSpec(
                                            in.readInt(),
                                            in.readInt(),
                                            in.readInt(),
                                            in.readInt(),
                                            in.readInt(),
                                            in.readInt());
                    long seed = game == GameType.BINGO ? in.readLong() : 0;
                    String configHash = readString(in);
                    ManifestPayload payload =
                            switch (game) {
                                case BINGO -> readBingo(in, seed);
                                case MINEHUNT -> {
                                    int first = in.readInt();
                                    if (first != MINEHUNT_SETTINGS)
                                        yield new MineHuntManifestPayload(
                                                first, readFaction(in), readAttributes(in));
                                    var settings =
                                            new MineHuntSettings(
                                                    in.readInt(),
                                                    in.readInt(),
                                                    in.readDouble(),
                                                    in.readDouble(),
                                                    in.readDouble(),
                                                    in.readInt(),
                                                    in.readInt(),
                                                    in.readInt(),
                                                    in.readInt(),
                                                    in.readInt());
                                    yield new MineHuntManifestPayload(
                                            settings,
                                            readFaction(in),
                                            readFaction(in),
                                            readAttributes(in));
                                }
                            };

                    List<TeamSnapshot> teams = new ArrayList<>();
                    for (int remaining = readSize(in, "teams"); remaining > 0; remaining--) {
                        int teamId = in.readInt();
                        String name = readString(in);
                        String colorName = readString(in);
                        String colorCode = readString(in);
                        List<UUID> members = new ArrayList<>();
                        for (int memberCount = readSize(in, "members");
                                memberCount > 0;
                                memberCount--) {
                            members.add(readUuid(in));
                        }
                        teams.add(
                                new TeamSnapshot(
                                        teamId,
                                        name,
                                        colorName,
                                        colorCode,
                                        members,
                                        in.readDouble()));
                    }

                    List<PlayerSnapshot> participants = new ArrayList<>();
                    for (int remaining = readSize(in, "participants"); remaining > 0; remaining--) {
                        UUID uuid = readUuid(in);
                        String username = readString(in);
                        ParticipantRole role = readEnum(in, ParticipantRole.class);
                        Integer teamId = in.readBoolean() ? in.readInt() : null;
                        participants.add(
                                new PlayerSnapshot(
                                        uuid,
                                        username,
                                        role,
                                        teamId,
                                        in.readBoolean(),
                                        in.readDouble()));
                    }
                    return new MatchManifest(
                            protocolVersion,
                            matchId,
                            epoch,
                            createdAt,
                            workerId,
                            runMode,
                            duration,
                            configHash,
                            payload,
                            border,
                            teams,
                            participants,
                            null);
                });
    }

    private static BingoManifestPayload readBingo(DataInputStream in, long seed)
            throws IOException {
        BingoScoringRules scoring = readScoring(in);
        BingoRuntimeRules runtimeRules = readRuntimeRules(in);

        var base = readCard(in);
        Map<Integer, List<BingoTaskSpec>> teamCards = new LinkedHashMap<>();
        for (int i = readSize(in, "team cards"); i > 0; i--)
            if (teamCards.put(in.readInt(), readCard(in)) != null)
                throw new IllegalArgumentException("Duplicate team card");
        Map<UUID, List<BingoTaskSpec>> playerCards = new LinkedHashMap<>();
        for (int i = readSize(in, "player cards"); i > 0; i--)
            if (playerCards.put(readUuid(in), readCard(in)) != null)
                throw new IllegalArgumentException("Duplicate player card");
        List<List<BingoTaskSpec>> batches = new ArrayList<>();
        for (int i = readSize(in, "variations"); i > 0; i--) batches.add(readCard(in));
        var deck = new BingoDeck(base, teamCards, playerCards, batches);

        return new BingoManifestPayload(seed, scoring, runtimeRules, deck);
    }

    private static int magic(int version) {
        return switch (version) {
            case ProtocolVersion.LEGACY -> LEGACY_MAGIC;
            case ProtocolVersion.BUNDLES -> BUNDLE_MAGIC;
            case ProtocolVersion.WORLD_GAMES -> WORLD_MAGIC;
            default -> throw new IllegalArgumentException("Unknown wire protocol " + version);
        };
    }

    private static void writeHeader(DataOutputStream out, int version, GameType game)
            throws IOException {
        out.writeInt(version);
        if (version >= ProtocolVersion.WORLD_GAMES) {
            writeString(out, game.slotId());
            writeString(out, game.name());
            writeString(out, game.clockPolicy().name());
        }
    }

    private static GameType readGame(DataInputStream in, int version) throws IOException {
        if (version < ProtocolVersion.WORLD_GAMES) return GameType.BINGO;
        String slotId = readString(in);
        GameType game = readEnum(in, GameType.class);
        ClockPolicy policy = readEnum(in, ClockPolicy.class);
        if (!game.slotId().equals(slotId) || game.clockPolicy() != policy)
            throw new IOException("Mismatched world game routing");
        return game;
    }

    public byte[] encodeCommand(MatchCommand command) {
        ProtocolSupport.required(command, "command");
        return encode(
                COMMAND,
                command.protocolVersion(),
                null,
                out -> {
                    writeHeader(out, command.protocolVersion(), command.gameType());
                    writeUuid(out, command.messageId());
                    writeUuid(out, command.matchId());
                    out.writeLong(command.epoch());
                    out.writeLong(command.createdAtEpochMilli());
                    writeString(out, command.type().name());
                    writeAttributes(out, command.attributes());
                });
    }

    public MatchCommand decodeCommand(byte[] bytes) {
        return decode(
                bytes,
                COMMAND,
                in -> {
                    int version = in.readInt();
                    GameType game = readGame(in, version);
                    return new MatchCommand(
                            version,
                            readUuid(in),
                            readUuid(in),
                            in.readLong(),
                            in.readLong(),
                            readEnum(in, MatchCommandType.class),
                            readAttributes(in),
                            game);
                });
    }

    public byte[] encodeEvent(MatchEvent event) {
        ProtocolSupport.required(event, "event");
        return encode(
                EVENT,
                event.protocolVersion(),
                null,
                out -> {
                    writeHeader(out, event.protocolVersion(), event.gameType());
                    writeUuid(out, event.messageId());
                    writeUuid(out, event.matchId());
                    out.writeLong(event.epoch());
                    out.writeLong(event.seq());
                    out.writeLong(event.createdAtEpochMilli());
                    writeString(out, event.type().name());
                    writeAttributes(out, event.attributes());
                });
    }

    public MatchEvent decodeEvent(byte[] bytes) {
        return decode(
                bytes,
                EVENT,
                in -> {
                    int version = in.readInt();
                    GameType game = readGame(in, version);
                    return new MatchEvent(
                            version,
                            readUuid(in),
                            readUuid(in),
                            in.readLong(),
                            in.readLong(),
                            in.readLong(),
                            readEnum(in, MatchEventType.class),
                            readAttributes(in),
                            game);
                });
    }

    public static void writeBingoRules(
            DataOutputStream out,
            BingoScoringRules scoring,
            BingoRuntimeRules runtime,
            BingoDeck deck)
            throws IOException {
        writeScoring(out, scoring);
        writeRuntimeRules(out, runtime);
        writeCard(out, deck.base());
        writeSize(out, deck.teams().size());
        for (var entry : deck.teams().entrySet()) {
            out.writeInt(entry.getKey());
            writeCard(out, entry.getValue());
        }
        writeSize(out, deck.players().size());
        for (var entry : deck.players().entrySet()) {
            writeUuid(out, entry.getKey());
            writeCard(out, entry.getValue());
        }
        writeSize(out, deck.variations().size());
        for (var batch : deck.variations()) writeCard(out, batch);
    }

    private static void writeCard(DataOutputStream out, List<BingoTaskSpec> tasks)
            throws IOException {
        writeSize(out, tasks.size());
        for (var task : tasks) {
            out.writeInt(task.cellIndex());
            writeString(out, task.taskId());
            writeString(out, task.taskType());
            writeAttributes(out, task.attributes());
        }
    }

    private static List<BingoTaskSpec> readCard(DataInputStream in) throws IOException {
        List<BingoTaskSpec> tasks = new ArrayList<>();
        for (int i = readSize(in, "tasks"); i > 0; i--)
            tasks.add(
                    new BingoTaskSpec(
                            in.readInt(), readString(in), readString(in), readAttributes(in)));
        return tasks;
    }

    private static void writeScoring(DataOutputStream out, BingoScoringRules scoring)
            throws IOException {
        out.writeInt(scoring.cardWidth());
        writeSize(out, scoring.claimPoints().size());
        for (int points : scoring.claimPoints()) out.writeInt(points);
        out.writeInt(scoring.lineBonus());
        out.writeInt(scoring.lineBonusMajorCount());
        out.writeInt(scoring.lineBonusMinor());
        writeString(out, scoring.variant().mode().name());
        writeString(out, scoring.variant().difficulty().name());
        out.writeInt(scoring.variant().winLines());
        writeString(out, scoring.variant().remix().name());
        writeSize(out, scoring.variant().genesisItems().size());
        for (String item : scoring.variant().genesisItems()) writeString(out, item);
    }

    private static BingoScoringRules readScoring(DataInputStream in) throws IOException {
        int width = in.readInt();
        List<Integer> points = new ArrayList<>();
        for (int remaining = readSize(in, "claimPoints"); remaining > 0; remaining--) {
            points.add(in.readInt());
        }
        int lineBonus = in.readInt();
        int majorLines = in.readInt();
        int minorBonus = in.readInt();
        BingoMode mode = readEnum(in, BingoMode.class);
        BingoDifficulty difficulty = readEnum(in, BingoDifficulty.class);
        int winLines = in.readInt();
        BingoRemix remix = readEnum(in, BingoRemix.class);
        List<String> genesisItems = new ArrayList<>();
        for (int remaining = readSize(in, "genesisItems"); remaining > 0; remaining--)
            genesisItems.add(readString(in));
        BingoVariantRules variant =
                new BingoVariantRules(mode, difficulty, winLines, remix, genesisItems);
        return new BingoScoringRules(width, points, lineBonus, majorLines, minorBonus, variant);
    }

    private static void writeRuntimeRules(DataOutputStream out, BingoRuntimeRules rules)
            throws IOException {
        var start = rules.start();
        out.writeInt(start.preparationSeconds());
        out.writeInt(start.finalCountdownSeconds());
        out.writeInt(start.scatterRadius());
        out.writeInt(start.scatterJitter());
        out.writeInt(start.scatterMaxTries());
        out.writeInt(start.pvpGraceSeconds());
        writeSize(out, start.permanentEffects().size());
        for (String effect : start.permanentEffects()) writeString(out, effect);
        out.writeBoolean(rules.showIntroduction());
        out.writeInt(rules.introductionSeconds());
        writeSize(out, rules.introductionRules().size());
        for (List<String> section : rules.introductionRules()) {
            writeSize(out, section.size());
            for (String line : section) writeString(out, line);
        }
        writeString(out, rules.introductionMode().name());
        writeLocation(out, rules.introductionSpawn());
        writeLocation(out, rules.spectatorSpawn());
        writeAttributes(out, rules.presentation().messages());
    }

    private static BingoRuntimeRules readRuntimeRules(DataInputStream in) throws IOException {
        int preparationSeconds = in.readInt();
        int finalCountdownSeconds = in.readInt();
        int scatterRadius = in.readInt();
        int scatterJitter = in.readInt();
        int scatterMaxTries = in.readInt();
        int pvpGrace = in.readInt();
        List<String> effects = new ArrayList<>();
        for (int remaining = readSize(in, "permanentEffects"); remaining > 0; remaining--) {
            effects.add(readString(in));
        }
        boolean showIntroduction = in.readBoolean();
        int introductionSeconds = in.readInt();
        List<List<String>> rules = new ArrayList<>();
        for (int remaining = readSize(in, "introductionRules"); remaining > 0; remaining--) {
            List<String> section = new ArrayList<>();
            for (int lines = readSize(in, "introductionRuleLines"); lines > 0; lines--) {
                section.add(readString(in));
            }
            rules.add(section);
        }
        BingoIntroductionMode introductionMode = readEnum(in, BingoIntroductionMode.class);
        BingoLocationSnapshot introductionSpawn = readLocation(in);
        BingoLocationSnapshot spectatorSpawn = readLocation(in);
        return new BingoRuntimeRules(
                new BingoStartRules(
                        preparationSeconds,
                        finalCountdownSeconds,
                        scatterRadius,
                        scatterJitter,
                        scatterMaxTries,
                        pvpGrace,
                        effects),
                showIntroduction,
                introductionSeconds,
                rules,
                introductionMode,
                introductionSpawn,
                spectatorSpawn,
                new WorldMatchPresentation(readAttributes(in)));
    }

    private static void writeLocation(DataOutputStream out, BingoLocationSnapshot location)
            throws IOException {
        out.writeBoolean(location != null);
        if (location == null) return;
        writeString(out, location.dimension().name());
        out.writeDouble(location.x());
        out.writeDouble(location.y());
        out.writeDouble(location.z());
        out.writeFloat(location.yaw());
        out.writeFloat(location.pitch());
    }

    private static BingoLocationSnapshot readLocation(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return null;
        return new BingoLocationSnapshot(
                readEnum(in, BingoDimension.class),
                in.readDouble(),
                in.readDouble(),
                in.readDouble(),
                in.readFloat(),
                in.readFloat());
    }

    public static byte[] encodeMessages(Map<String, String> messages) {
        var bytes = new ByteArrayOutputStream();
        try {
            writeAttributes(new DataOutputStream(bytes), messages);
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static PresentationBundle decodeBundle(String id, byte[] bytes) {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var bundle = new PresentationBundle(id, readAttributes(in));
            if (in.available() != 0) throw new IOException("Trailing presentation bytes");
            return bundle;
        } catch (IOException bad) {
            throw new IllegalArgumentException(bad);
        }
    }

    private static void writeAttributes(DataOutputStream out, Map<String, String> attributes)
            throws IOException {
        Map<String, String> sorted = new TreeMap<>(attributes);
        writeSize(out, sorted.size());
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            writeString(out, entry.getKey());
            writeString(out, entry.getValue());
        }
    }

    private static Map<String, String> readAttributes(DataInputStream in) throws IOException {
        Map<String, String> attributes = new LinkedHashMap<>();
        for (int remaining = readSize(in, "attributes"); remaining > 0; remaining--) {
            attributes.put(readString(in), readString(in));
        }
        return Map.copyOf(attributes);
    }

    private static void writeUuid(DataOutputStream out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING_BYTES)
            throw new IllegalArgumentException("String is too large");
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING_BYTES)
            throw new IOException("Invalid string length " + length);
        byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) throw new EOFException("Truncated string payload");
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static void writeSize(DataOutputStream out, int size) throws IOException {
        out.writeInt(ProtocolSupport.checkedSize(size));
    }

    private static int readSize(DataInputStream in, String name) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > ProtocolSupport.MAX_COLLECTION_SIZE)
            throw new IOException("Invalid " + name + " size " + size);
        return size;
    }

    private static <E extends Enum<E>> E readEnum(DataInputStream in, Class<E> type)
            throws IOException {
        String name = readString(in);
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Unknown " + type.getSimpleName() + " value " + name, invalid);
        }
    }

    private static byte[] encode(int kind, int version, String bundle, Writer writer) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(magic(version));
            out.writeByte(kind);
            writer.write(out);
            if (version >= ProtocolVersion.BUNDLES) {
                var frame = new ByteArrayOutputStream();
                if (bundle != null) {
                    var extensions = new DataOutputStream(frame);
                    byte[] payload = bundle.getBytes(StandardCharsets.US_ASCII);
                    VarInts.write(extensions, PRESENTATION);
                    VarInts.write(extensions, payload.length);
                    extensions.write(payload);
                }
                VarInts.write(out, frame.size());
                frame.writeTo(out);
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(
                    "Unable to encode in-memory protocol message", impossible);
        }
    }

    private static <T> T decode(byte[] bytes, int expectedKind, Reader<T> reader) {
        ProtocolSupport.required(bytes, "bytes");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int magic = in.readInt();
            int kind = in.readUnsignedByte();
            if (kind != expectedKind) throw new IOException("Unexpected message kind " + kind);
            in.mark(4);
            if (magic(in.readInt()) != magic) throw new IOException("Version/magic mismatch");
            in.reset();
            T value = reader.read(in);
            if (magic != LEGACY_MAGIC) {
                int length = VarInts.bounded(in, in.available());
                if (length != in.available()) throw new IOException("Invalid extension frame");
                boolean seen = false;
                while (in.available() > 0) {
                    int tag = VarInts.read(in);
                    int size = VarInts.bounded(in, in.available());
                    if (tag == PRESENTATION && value instanceof MatchManifest manifest) {
                        if (seen || size != 64) throw new IOException("Invalid bundle extension");
                        seen = true;
                        String id = new String(in.readNBytes(size), StandardCharsets.US_ASCII);
                        @SuppressWarnings("unchecked")
                        T extended =
                                (T) manifest.withPresentation(id, manifest.payload().messages());
                        value = extended;
                    } else in.skipNBytes(size);
                }
            }
            if (in.available() != 0) throw new IOException("Trailing bytes after protocol message");
            return value;
        } catch (EOFException truncated) {
            throw new IllegalArgumentException("Truncated protocol message", truncated);
        } catch (IOException | RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid protocol message", invalid);
        }
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }
}
