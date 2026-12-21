package ink.ziip.championshipscore.protocol.codec;

import java.io.*;

/** Unsigned LEB128 for 32-bit fields, including zigzag-encoded signed coordinates. */
public final class VarInts {
    private VarInts() {}

    public static void write(DataOutput out, int value) throws IOException {
        while ((value & ~127) != 0) {
            out.writeByte(value | 128);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    public static int read(DataInput in) throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            int b = in.readUnsignedByte();
            if (shift == 28 && b > 15) throw new IOException("Varint overflow");
            value |= (b & 127) << shift;
            if (b < 128) return value;
        }
        throw new IOException("Unterminated varint");
    }

    public static int bounded(DataInput in, int max) throws IOException {
        int value = read(in);
        if (value < 0 || value > max) throw new IOException("Invalid length");
        return value;
    }
}
