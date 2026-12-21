package ink.ziip.championshipscore.core.world.blueprint;

import ink.ziip.championshipscore.protocol.codec.VarInts;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class BinaryBlueprintCodec {
    private static final byte[] MAGIC =
            "CCBP001".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final int MAX_BLOCKS = 4_000_000, MAX_PALETTE = 65536;

    private BinaryBlueprintCodec() {}

    public record Block(int dx, int dy, int dz, String data) {}

    public record Blueprint(String name, int stars, List<Block> blocks) {
        public Blueprint {
            blocks = List.copyOf(blocks);
        }
    }

    public static byte[] encode(Blueprint blueprint) throws IOException {
        var bytes = new ByteArrayOutputStream();
        bytes.write(MAGIC);
        if (blueprint.blocks().size() > MAX_BLOCKS) throw new IOException("Oversized blueprint");
        try (var out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            var palette = new LinkedHashMap<String, Integer>();
            for (var block : blueprint.blocks())
                palette.computeIfAbsent(block.data(), key -> palette.size());
            if (palette.size() > MAX_PALETTE) throw new IOException("Oversized palette");
            VarInts.write(out, palette.size());
            int chars = 0;
            for (String state : palette.keySet()) {
                chars += state.length();
                if (chars > 8_000_000 || state.isBlank()) throw new IOException("Invalid palette");
                out.writeUTF(state);
            }
            VarInts.write(out, blueprint.blocks().size());
            for (var block : blueprint.blocks()) {
                signed(out, block.dx());
                signed(out, block.dy());
                signed(out, block.dz());
                VarInts.write(out, palette.get(block.data()));
            }
            out.writeUTF(blueprint.name());
            out.writeInt(blueprint.stars());
        }
        return bytes.toByteArray();
    }

    private static void signed(DataOutput out, int value) throws IOException {
        VarInts.write(out, (value << 1) ^ (value >> 31));
    }

    private static int signed(DataInput in) throws IOException {
        int n = VarInts.read(in);
        return (n >>> 1) ^ -(n & 1);
    }

    public static Blueprint decode(byte[] bytes) throws IOException {
        return read(new ByteArrayInputStream(bytes));
    }

    public static Blueprint read(Path path) throws IOException {
        try (var stream = Files.newInputStream(path)) {
            return read(stream);
        }
    }

    private static Blueprint read(InputStream raw) throws IOException {
        if (!Arrays.equals(raw.readNBytes(MAGIC.length), MAGIC))
            throw new IOException("Invalid blueprint header");
        try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)))) {
            int size = VarInts.bounded(in, MAX_PALETTE);
            var palette = new ArrayList<String>();
            int chars = 0;
            for (int i = 0; i < size; i++) {
                String state = in.readUTF();
                chars += state.length();
                if (chars > 8_000_000 || state.isBlank()) throw new IOException("Invalid palette");
                palette.add(state);
            }
            int count = VarInts.bounded(in, MAX_BLOCKS);
            var blocks = new ArrayList<Block>();
            for (int i = 0; i < count; i++)
                blocks.add(
                        new Block(
                                signed(in),
                                signed(in),
                                signed(in),
                                palette.get(VarInts.bounded(in, size - 1))));
            var result = new Blueprint(in.readUTF(), in.readInt(), blocks);
            if (in.read() != -1) throw new IOException("Unexpected blueprint data");
            return result;
        }
    }

    public static void write(Path target, Blueprint blueprint) throws IOException {
        Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), ".ccbp-", ".tmp");
        try {
            Files.write(temp, encode(blueprint));
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
