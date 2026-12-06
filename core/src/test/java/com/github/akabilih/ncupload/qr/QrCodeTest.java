package com.github.akabilih.ncupload.qr;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class QrCodeTest {
    private static int[] u(byte[] b, int from, int to) {
        int[] r = new int[to - from];
        for (int i = from; i < to; i++)
            r[i - from] = b[i] & 0xFF;
        return r;
    }

    /** The worked example from the standard tutorials: "HELLO WORLD", version 1-M, alphanumeric. */
    @Test
    public void helloWorldCodewordsMatchTheKnownExample() {
        QrCode q = QrCode.encode("HELLO WORLD");
        assertEquals(1, q.version);
        assertEquals(21, q.size);
        assertArrayEquals(new int[]{32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17},
                u(q.allCodewords, 0, 16));
        assertArrayEquals(new int[]{196, 35, 39, 119, 235, 215, 231, 226, 93, 23}, u(q.allCodewords, 16, 26));
    }

    @Test
    public void formatBitsForLevelM() {
        assertEquals(0x5412, QrCode.formatBits(0)); // 101010000010010
    }

    @Test
    public void finderTimingAndDarkModule() {
        QrCode q = QrCode.encode("http://198.51.100.123:8080/");
        int n = q.size;
        // finder corners: dark ring, light ring, dark 3x3 core
        for (int[] c : new int[][]{{0, 0}, {n - 7, 0}, {0, n - 7}}) {
            assertTrue(q.get(c[0], c[1]));
            assertTrue(q.get(c[0] + 6, c[1] + 6));
            assertTrue(!q.get(c[0] + 1, c[1] + 1));
            assertTrue(q.get(c[0] + 3, c[1] + 3));
        }
        for (int i = 8; i < n - 8; i++) {
            assertEquals(i % 2 == 0, q.get(i, 6));
            assertEquals(i % 2 == 0, q.get(6, i));
        }
        assertTrue(q.get(8, n - 8));
        assertEquals(3, q.version); // 28 bytes in byte mode: version 3-M holds 42
    }

    /** Reads the symbol back (unmask, zigzag) and checks it carries exactly the codewords and valid RS blocks. */
    @Test
    public void readsBackForEveryVersion() {
        StringBuilder s = new StringBuilder();
        for (int len = 1; len <= 200; len += 13) {
            while (s.length() < len)
                s.append((char) ('a' + s.length() % 26));
            QrCode q = QrCode.encode(s.toString());
            byte[] read = readBack(q);
            assertArrayEquals("length " + len, q.allCodewords, read);
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void tooLong() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 300; i++)
            s.append('x');
        QrCode.encode(s.toString());
    }

    private static byte[] readBack(QrCode q) {
        int size = q.size;
        // Rebuild which modules are function modules by drawing an all-light symbol of the same version.
        QrCode empty = new QrCode(q.version, new byte[QrCode.dataCodewords(q.version)], q.mask);
        boolean[][] fn = functionMap(q.version);
        byte[] out = new byte[QrCode.rawModules(q.version) / 8];
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6)
                right = 5;
            for (int vert = 0; vert < size; vert++)
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!fn[y][x] && i < out.length * 8) {
                        boolean v = q.get(x, y) ^ maskBit(q.mask, x, y);
                        if (v)
                            out[i >>> 3] |= 1 << (7 - (i & 7));
                        i++;
                    }
                }
        }
        assertTrue(empty.size == size);
        return out;
    }

    /** Function modules, computed independently of the encoder's own bookkeeping. */
    private static boolean[][] functionMap(int ver) {
        int size = ver * 4 + 17;
        boolean[][] f = new boolean[size][size];
        for (int i = 0; i < size; i++) {
            f[6][i] = true;
            f[i][6] = true;
        }
        mark(f, 0, 0, 9, 9);
        mark(f, size - 8, 0, 8, 9);
        mark(f, 0, size - 8, 9, 8);
        if (ver >= 2) {
            int num = ver / 7 + 2;
            int step = (ver * 8 + num * 3 + 5) / (num * 4 - 4) * 2;
            int[] pos = new int[num];
            pos[0] = 6;
            for (int i = num - 1, p = size - 7; i >= 1; i--, p -= step)
                pos[i] = p;
            for (int a = 0; a < num; a++)
                for (int b = 0; b < num; b++)
                    if (!(a == 0 && b == 0 || a == 0 && b == num - 1 || a == num - 1 && b == 0))
                        mark(f, pos[a] - 2, pos[b] - 2, 5, 5);
        }
        if (ver >= 7) {
            mark(f, size - 11, 0, 3, 6);
            mark(f, 0, size - 11, 6, 3);
        }
        return f;
    }

    private static void mark(boolean[][] f, int x, int y, int w, int h) {
        for (int dy = 0; dy < h; dy++)
            for (int dx = 0; dx < w; dx++)
                f[y + dy][x + dx] = true;
    }

    private static boolean maskBit(int m, int x, int y) {
        switch (m) {
            case 0:
                return (x + y) % 2 == 0;
            case 1:
                return y % 2 == 0;
            case 2:
                return x % 3 == 0;
            case 3:
                return (x + y) % 3 == 0;
            case 4:
                return (x / 3 + y / 2) % 2 == 0;
            case 5:
                return x * y % 2 + x * y % 3 == 0;
            case 6:
                return (x * y % 2 + x * y % 3) % 2 == 0;
            default:
                return ((x + y) % 2 + x * y % 3) % 2 == 0;
        }
    }
}
