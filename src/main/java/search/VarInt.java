package search;

import java.io.ByteArrayOutputStream;

/** Variable-length numbers. Small numbers take 1 byte. This makes the index much smaller. */
public final class VarInt {
    private VarInt() {}

    public static void write(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    /** Reads at pos[0] and moves pos[0] forward. */
    public static int read(byte[] b, int[] pos) {
        int result = 0, shift = 0, p = pos[0];
        while (true) {
            int x = b[p++];
            result |= (x & 0x7F) << shift;
            if ((x & 0x80) == 0) break;
            shift += 7;
        }
        pos[0] = p;
        return result;
    }
}
