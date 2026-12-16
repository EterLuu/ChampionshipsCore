package ink.ziip.championshipscore.core.world.template;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;

/** Named, big-endian Java NBT. DataInput/DataOutput implement the required modified UTF-8. */
final class AnvilNbtCodec {
    private AnvilNbtCodec() {}

    record Root(String name, Compound data) {}

    record Sequence(int type, List<Object> elements) {}

    static final class Compound extends LinkedHashMap<String, Object> {
        void each(String key, Consumer<Compound> action) {
            if (get(key) instanceof Sequence(int type, var elements) && type == 10)
                for (Object value : elements) action.accept((Compound) value);
        }

        void shift(String key, int delta) {
            if (get(key) instanceof Integer n) put(key, Math.addExact(n, delta));
        }
    }

    /** Skip unrelated tags without allocating chunk sections or palettes. */
    static int dataVersion(InputStream stream, int limit) throws IOException {
        try (var in =
                new DataInputStream(
                        new BufferedInputStream(stream) {
                            private int remaining = limit;

                            @Override
                            public synchronized long skip(long n) throws IOException {
                                if (n > remaining) throw new IOException("Chunk exceeds NBT limit");
                                long skipped = super.skip(n);
                                remaining -= (int) skipped;
                                return skipped;
                            }

                            @Override
                            public synchronized int read() throws IOException {
                                if (--remaining < 0)
                                    throw new IOException("Chunk exceeds NBT limit");
                                return super.read();
                            }

                            @Override
                            public synchronized int read(byte[] b, int off, int len)
                                    throws IOException {
                                if (len > remaining)
                                    throw new IOException("Chunk exceeds NBT limit");
                                int n = super.read(b, off, len);
                                if (n > 0) remaining -= n;
                                return n;
                            }
                        })) {
            if (in.readUnsignedByte() != 10) throw new IOException("Expected a root compound");
            in.readUTF();
            int type;
            while ((type = in.readUnsignedByte()) != 0) {
                if (in.readUTF().equals("DataVersion")) {
                    if (type != 3) throw new IOException("Invalid DataVersion");
                    return Math.max(0, in.readInt());
                }
                skipTag(in, type, 0);
            }
            return 0;
        }
    }

    private static void skipTag(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 512) throw new IOException("Excessive NBT nesting");
        switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3, 5 -> in.readInt();
            case 4, 6 -> in.readLong();
            case 8 -> in.skipNBytes(in.readUnsignedShort());
            case 7, 11, 12 -> {
                int size = in.readInt();
                if (size < 0) throw new IOException("Invalid array");
                in.skipNBytes(size * (type == 7 ? 1L : type == 11 ? 4L : 8L));
            }
            case 9 -> {
                int element = in.readUnsignedByte(), n = in.readInt();
                if (n < 0) throw new IOException("Invalid list");
                for (int i = 0; i < n; i++) skipTag(in, element, depth + 1);
            }
            case 10 -> {
                int child;
                while ((child = in.readUnsignedByte()) != 0) {
                    in.skipNBytes(in.readUnsignedShort());
                    skipTag(in, child, depth + 1);
                }
            }
            default -> throw new IOException("Unknown tag");
        }
    }

    static Root read(byte[] bytes) throws IOException {
        var input = new DataInputStream(new ByteArrayInputStream(bytes));
        if (input.readUnsignedByte() != 10) throw new IOException("Expected a root compound");
        Root root = new Root(input.readUTF(), (Compound) readValue(input, 10, 0));
        if (input.available() != 0) throw new IOException("Trailing chunk data");
        return root;
    }

    private static int length(DataInputStream in, int width) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > in.available() / width) throw new IOException("Invalid NBT length");
        return n;
    }

    private static Object readValue(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 512) throw new IOException("Excessive NBT nesting");
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> in.readNBytes(length(in, 1));
            case 8 -> in.readUTF();
            case 9 -> {
                int element = in.readUnsignedByte(), n = length(in, 1);
                if (element > 12 || element == 0 && n > 0)
                    throw new IOException("Invalid list type");
                List<Object> items = new ArrayList<>();
                for (int i = 0; i < n; i++) items.add(readValue(in, element, depth + 1));
                yield new Sequence(element, items);
            }
            case 10 -> {
                Compound tags = new Compound();
                int next;
                while ((next = in.readUnsignedByte()) != 0) {
                    String key = in.readUTF();
                    if (tags.put(key, readValue(in, next, depth + 1)) != null)
                        throw new IOException("Duplicate tag " + key);
                }
                yield tags;
            }
            case 11 -> {
                int[] data = new int[length(in, 4)];
                for (int i = 0; i < data.length; i++) data[i] = in.readInt();
                yield data;
            }
            case 12 -> {
                long[] data = new long[length(in, 8)];
                for (int i = 0; i < data.length; i++) data[i] = in.readLong();
                yield data;
            }
            default -> throw new IOException("Unknown NBT type " + type);
        };
    }

    static void write(Root root, DataOutput out) throws IOException {
        out.writeByte(10);
        out.writeUTF(root.name());
        writeValue(root.data(), out);
    }

    private static int typeOf(Object value) throws IOException {
        return switch (value) {
            case Byte b -> 1;
            case Short s -> 2;
            case Integer i -> 3;
            case Long l -> 4;
            case Float f -> 5;
            case Double d -> 6;
            case byte[] bytes -> 7;
            case String s -> 8;
            case Sequence list -> 9;
            case Compound compound -> 10;
            case int[] ints -> 11;
            case long[] longs -> 12;
            default -> throw new IOException("Invalid tag value");
        };
    }

    private static void writeValue(Object value, DataOutput out) throws IOException {
        switch (value) {
            case Byte b -> out.writeByte(b);
            case Short s -> out.writeShort(s);
            case Integer i -> out.writeInt(i);
            case Long l -> out.writeLong(l);
            case Float f -> out.writeFloat(f);
            case Double d -> out.writeDouble(d);
            case byte[] data -> {
                out.writeInt(data.length);
                out.write(data);
            }
            case String s -> out.writeUTF(s);
            case Sequence(int type, var elements) -> {
                out.writeByte(type);
                out.writeInt(elements.size());
                for (var item : elements) {
                    if (typeOf(item) != type) throw new IOException("Inconsistent list type");
                    writeValue(item, out);
                }
            }
            case Compound tags -> {
                for (var entry : tags.entrySet()) {
                    out.writeByte(typeOf(entry.getValue()));
                    out.writeUTF(entry.getKey());
                    writeValue(entry.getValue(), out);
                }
                out.writeByte(0);
            }
            case int[] data -> {
                out.writeInt(data.length);
                for (int i : data) out.writeInt(i);
            }
            case long[] data -> {
                out.writeInt(data.length);
                for (long l : data) out.writeLong(l);
            }
            default -> throw new IOException("Invalid tag value");
        }
    }
}
