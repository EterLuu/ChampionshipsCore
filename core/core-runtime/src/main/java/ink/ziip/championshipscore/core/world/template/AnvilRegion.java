package ink.ziip.championshipscore.core.world.template;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.function.*;
import java.util.zip.*;

/** Sector-aligned moves preserve the slot index, including in negative regions. */
final class AnvilRegion {
    private static final int SECTOR = 4096;
    private static final int MAX_NBT = 32 * 1024 * 1024;

    private AnvilRegion() {}

    static void rewrite(
            Path source, Path target, IntPredicate keep, Consumer<AnvilNbtCodec.Compound> transform)
            throws IOException {
        Files.createDirectories(target.getParent());
        boolean empty = true;
        try (var input = new RandomAccessFile(source.toFile(), "r");
                var output = new RandomAccessFile(target.toFile(), "rw")) {
            byte[] header = new byte[2 * SECTOR];
            input.readFully(header);
            var slots = ByteBuffer.wrap(header);
            int next = 2;
            for (int slot = 0; slot < 1024; slot++) {
                int location = slots.getInt(slot * 4);
                if (location == 0) continue;
                if (!keep.test(slot)) {
                    slots.putInt(slot * 4, 0);
                    slots.putInt(SECTOR + slot * 4, 0);
                    continue;
                }
                empty = false;
                var chunk = checkSlot(input, location, slot);
                int length = chunk.length(), scheme = chunk.scheme();
                byte[] payload = new byte[length - 1];
                input.readFully(payload);
                if (transform != null) payload = transform(payload, scheme, transform);
                int sectors = (payload.length + 5 + SECTOR - 1) / SECTOR;
                if (sectors > 255) throw new IOException("Chunk requires external storage");
                slots.putInt(slot * 4, (next << 8) | sectors);
                output.seek((long) next * SECTOR);
                output.writeInt(payload.length + 1);
                output.writeByte(scheme);
                output.write(payload);
                next += sectors;
            }
            output.setLength((long) next * SECTOR);
            output.seek(0);
            output.write(header);
        }
        if (empty && transform == null) Files.delete(target);
    }

    static void inspect(Path file, java.util.function.ObjIntConsumer<Integer> visitor)
            throws IOException {
        try (var input = new RandomAccessFile(file.toFile(), "r")) {
            if (input.length() == 0) return;
            byte[] header = new byte[SECTOR * 2];
            input.readFully(header);
            var slots = ByteBuffer.wrap(header);
            for (int slot = 0; slot < 1024; slot++) {
                int location = slots.getInt(slot * 4);
                if (location == 0) continue;
                var chunk = checkSlot(input, location, slot);
                byte[] payload = new byte[chunk.length() - 1];
                input.readFully(payload);
                try (var stream = decode(payload, chunk.scheme())) {
                    visitor.accept(slot, AnvilNbtCodec.dataVersion(stream, MAX_NBT));
                }
            }
        }
    }

    private static InputStream decode(byte[] payload, int scheme) throws IOException {
        var bytes = new ByteArrayInputStream(payload);
        return switch (scheme) {
            case 1 -> new GZIPInputStream(bytes);
            case 2 -> new InflaterInputStream(bytes);
            default -> bytes;
        };
    }

    private record Chunk(int length, int scheme) {}

    private static Chunk checkSlot(RandomAccessFile input, int location, int slot)
            throws IOException {
        int offset = location >>> 8, count = location & 255;
        long start = (long) offset * SECTOR;
        long fileLength = input.length();
        // Minecraft's RegionFile does not always zero-pad the final chunk sector to 4 KiB.
        if (offset < 2 || count == 0 || start + 5L > fileLength)
            throw new IOException("Invalid region slot " + slot);
        input.seek(start);
        int length = input.readInt();
        if (length <= 1 || length > count * SECTOR - 4 || start + 4L + length > fileLength)
            throw new IOException("Invalid chunk length");
        int scheme = input.readUnsignedByte();
        if (scheme < 1 || scheme > 3) throw new IOException("Unsupported compression " + scheme);
        return new Chunk(length, scheme);
    }

    private static byte[] transform(
            byte[] payload, int scheme, Consumer<AnvilNbtCodec.Compound> transform)
            throws IOException {
        var result = new ByteArrayOutputStream();
        try (InputStream input = decode(payload, scheme);
                var output =
                        new DataOutputStream(
                                switch (scheme) {
                                    case 1 -> new GZIPOutputStream(result);
                                    case 2 -> new DeflaterOutputStream(result);
                                    default -> result;
                                })) {
            var decoded = input.readNBytes(MAX_NBT + 1);
            if (decoded.length > MAX_NBT) throw new IOException("Chunk exceeds NBT limit");
            var root = AnvilNbtCodec.read(decoded);
            transform.accept(root.data());
            AnvilNbtCodec.write(root, output);
        }
        return result.toByteArray();
    }
}
