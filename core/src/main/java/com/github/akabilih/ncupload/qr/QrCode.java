package com.github.akabilih.ncupload.qr;

import java.io.UnsupportedEncodingException;

/**
 * A small QR Code encoder (ISO/IEC 18004) for the phone-setup URL: byte mode (or alphanumeric when the text allows
 * it), error correction level M, versions 1-10, best of the 8 masks. Written from the standard (structure follows
 * Project Nayuki's well-known reference design) so the APK needs no library.
 */
public final class QrCode {
    public final int version;
    public final int size;
    public final int mask;
    private final boolean[][] modules;
    private final boolean[][] isFunction;

    // Level M, versions 1..10: EC codewords per block, number of blocks
    private static final int[] ECC_PER_BLOCK = {-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26};
    private static final int[] NUM_BLOCKS = {-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5};
    private static final String ALNUM = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";
    /** Format bits use 00 for level M. */
    private static final int ECL_BITS = 0;

    public boolean get(int x, int y) {
        return x >= 0 && x < size && y >= 0 && y < size && modules[y][x];
    }

    /** Encodes {@code text}; throws IllegalArgumentException if it does not fit in version 10-M. */
    public static QrCode encode(String text) {
        byte[] data;
        try {
            data = text.getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        boolean alnum = true;
        for (int i = 0; i < text.length(); i++)
            if (ALNUM.indexOf(text.charAt(i)) < 0)
                alnum = false;
        for (int v = 1; v <= 10; v++) {
            int capacity = dataCodewords(v) * 8;
            int ccBits = alnum ? (v <= 9 ? 9 : 11) : (v <= 9 ? 8 : 16);
            int bits = 4 + ccBits + (alnum ? text.length() / 2 * 11 + text.length() % 2 * 6 : data.length * 8);
            if (bits <= capacity) {
                BitBuffer bb = new BitBuffer();
                if (alnum) {
                    bb.append(0x2, 4);
                    bb.append(text.length(), ccBits);
                    int i = 0;
                    for (; i + 1 < text.length(); i += 2)
                        bb.append(ALNUM.indexOf(text.charAt(i)) * 45 + ALNUM.indexOf(text.charAt(i + 1)), 11);
                    if (i < text.length())
                        bb.append(ALNUM.indexOf(text.charAt(i)), 6);
                } else {
                    bb.append(0x4, 4);
                    bb.append(data.length, ccBits);
                    for (byte b : data)
                        bb.append(b & 0xFF, 8);
                }
                bb.append(0, Math.min(4, capacity - bb.length));
                bb.append(0, (8 - bb.length % 8) % 8);
                for (int pad = 0xEC; bb.length < capacity; pad ^= 0xEC ^ 0x11)
                    bb.append(pad, 8);
                byte[] cw = new byte[bb.length / 8];
                for (int i = 0; i < bb.length; i++)
                    if (bb.get(i))
                        cw[i >>> 3] |= 1 << (7 - (i & 7));
                return new QrCode(v, cw, -1);
            }
        }
        throw new IllegalArgumentException("text too long for a QR code here");
    }

    /** For tests: the codewords (data + error correction, interleaved) the symbol carries. */
    final byte[] allCodewords;

    QrCode(int version, byte[] dataCodewords, int forcedMask) {
        this.version = version;
        size = version * 4 + 17;
        modules = new boolean[size][size];
        isFunction = new boolean[size][size];
        drawFunctionPatterns();
        allCodewords = addEccAndInterleave(dataCodewords);
        drawCodewords(allCodewords);
        int best = forcedMask;
        if (best < 0) {
            int minPenalty = Integer.MAX_VALUE;
            for (int m = 0; m < 8; m++) {
                applyMask(m);
                drawFormatBits(m);
                int p = penalty();
                if (p < minPenalty) {
                    best = m;
                    minPenalty = p;
                }
                applyMask(m); // XOR undoes it
            }
        }
        mask = best;
        applyMask(mask);
        drawFormatBits(mask);
    }

    // --- structure -----------------------------------------------------------------------------------------

    static int rawModules(int ver) {
        int result = (16 * ver + 128) * ver + 64;
        if (ver >= 2) {
            int n = ver / 7 + 2;
            result -= (25 * n - 10) * n - 55;
            if (ver >= 7)
                result -= 36;
        }
        return result;
    }

    static int dataCodewords(int ver) {
        return rawModules(ver) / 8 - ECC_PER_BLOCK[ver] * NUM_BLOCKS[ver];
    }

    private void drawFunctionPatterns() {
        for (int i = 0; i < size; i++) {
            setFunction(6, i, i % 2 == 0);
            setFunction(i, 6, i % 2 == 0);
        }
        drawFinder(3, 3);
        drawFinder(size - 4, 3);
        drawFinder(3, size - 4);
        int[] align = alignmentPositions();
        int n = align.length;
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++)
                if (!(i == 0 && j == 0 || i == 0 && j == n - 1 || i == n - 1 && j == 0))
                    drawAlignment(align[i], align[j]);
        drawFormatBits(0); // reserves the area; drawn for real later
        drawVersion();
    }

    private void drawFormatBits(int mask) {
        int data = ECL_BITS << 3 | mask;
        int rem = data;
        for (int i = 0; i < 10; i++)
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        int bits = (data << 10 | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++)
            setFunction(8, i, bit(bits, i));
        setFunction(8, 7, bit(bits, 6));
        setFunction(8, 8, bit(bits, 7));
        setFunction(7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++)
            setFunction(14 - i, 8, bit(bits, i));
        for (int i = 0; i < 8; i++)
            setFunction(size - 1 - i, 8, bit(bits, i));
        for (int i = 8; i < 15; i++)
            setFunction(8, size - 15 + i, bit(bits, i));
        setFunction(8, size - 8, true); // dark module
    }

    /** The 15 format bits for a mask (level M), for tests. */
    static int formatBits(int mask) {
        int data = ECL_BITS << 3 | mask;
        int rem = data;
        for (int i = 0; i < 10; i++)
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        return (data << 10 | rem) ^ 0x5412;
    }

    private void drawVersion() {
        if (version < 7)
            return;
        int rem = version;
        for (int i = 0; i < 12; i++)
            rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
        int bits = version << 12 | rem;
        for (int i = 0; i < 18; i++) {
            boolean b = bit(bits, i);
            int a = size - 11 + i % 3;
            int c = i / 3;
            setFunction(a, c, b);
            setFunction(c, a, b);
        }
    }

    private void drawFinder(int x, int y) {
        for (int dy = -4; dy <= 4; dy++)
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                int xx = x + dx;
                int yy = y + dy;
                if (xx >= 0 && xx < size && yy >= 0 && yy < size)
                    setFunction(xx, yy, dist != 2 && dist != 4);
            }
    }

    private void drawAlignment(int x, int y) {
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++)
                setFunction(x + dx, y + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
    }

    private int[] alignmentPositions() {
        if (version == 1)
            return new int[0];
        int num = version / 7 + 2;
        int step = (version * 8 + num * 3 + 5) / (num * 4 - 4) * 2;
        int[] result = new int[num];
        result[0] = 6;
        for (int i = result.length - 1, pos = size - 7; i >= 1; i--, pos -= step)
            result[i] = pos;
        return result;
    }

    private void setFunction(int x, int y, boolean dark) {
        modules[y][x] = dark;
        isFunction[y][x] = true;
    }

    // --- error correction ----------------------------------------------------------------------------------------

    private byte[] addEccAndInterleave(byte[] data) {
        int numBlocks = NUM_BLOCKS[version];
        int blockEcc = ECC_PER_BLOCK[version];
        int raw = rawModules(version) / 8;
        int numShort = numBlocks - raw % numBlocks;
        int shortLen = raw / numBlocks;
        byte[] div = rsDivisor(blockEcc);
        byte[][] blocks = new byte[numBlocks][];
        for (int i = 0, k = 0; i < numBlocks; i++) {
            int dataLen = shortLen - blockEcc + (i < numShort ? 0 : 1);
            byte[] dat = new byte[dataLen];
            System.arraycopy(data, k, dat, 0, dataLen);
            k += dataLen;
            byte[] ecc = rsRemainder(dat, div);
            byte[] block = new byte[shortLen + 1];
            System.arraycopy(dat, 0, block, 0, dataLen);
            // short blocks leave a gap at shortLen - blockEcc, skipped below
            int eccAt = shortLen + 1 - blockEcc;
            System.arraycopy(ecc, 0, block, eccAt, blockEcc);
            blocks[i] = block;
        }
        byte[] out = new byte[raw];
        int n = 0;
        for (int i = 0; i < shortLen + 1; i++)
            for (int j = 0; j < numBlocks; j++)
                if (i != shortLen - blockEcc || j >= numShort)
                    out[n++] = blocks[j][i];
        return out;
    }

    static byte[] rsDivisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < result.length; j++) {
                result[j] = (byte) mul(result[j] & 0xFF, root);
                if (j + 1 < result.length)
                    result[j] ^= result[j + 1];
            }
            root = mul(root, 0x02);
        }
        return result;
    }

    static byte[] rsRemainder(byte[] data, byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (byte b : data) {
            int factor = (b ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++)
                result[i] ^= mul(divisor[i] & 0xFF, factor);
        }
        return result;
    }

    static int mul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z & 0xFF;
    }

    // --- data placement and masking ----------------------------------------------------------------------------

    private void drawCodewords(byte[] data) {
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6)
                right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!isFunction[y][x] && i < data.length * 8) {
                        modules[y][x] = bit(data[i >>> 3], 7 - (i & 7));
                        i++;
                    }
                }
            }
        }
    }

    private void applyMask(int m) {
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                boolean invert;
                switch (m) {
                    case 0:
                        invert = (x + y) % 2 == 0;
                        break;
                    case 1:
                        invert = y % 2 == 0;
                        break;
                    case 2:
                        invert = x % 3 == 0;
                        break;
                    case 3:
                        invert = (x + y) % 3 == 0;
                        break;
                    case 4:
                        invert = (x / 3 + y / 2) % 2 == 0;
                        break;
                    case 5:
                        invert = x * y % 2 + x * y % 3 == 0;
                        break;
                    case 6:
                        invert = (x * y % 2 + x * y % 3) % 2 == 0;
                        break;
                    default:
                        invert = ((x + y) % 2 + x * y % 3) % 2 == 0;
                }
                modules[y][x] ^= invert & !isFunction[y][x];
            }
    }

    private int penalty() {
        int result = 0;
        // Runs of 5+ in rows and columns, and finder-like patterns
        for (int pass = 0; pass < 2; pass++) {
            for (int a = 0; a < size; a++) {
                boolean runColor = false;
                int run = 0;
                int[] history = new int[7];
                for (int b = 0; b < size; b++) {
                    boolean c = pass == 0 ? modules[a][b] : modules[b][a];
                    if (c == runColor) {
                        run++;
                        if (run == 5)
                            result += 3;
                        else if (run > 5)
                            result++;
                    } else {
                        addHistory(run, history);
                        if (!runColor)
                            result += countFinderLike(history) * 40;
                        runColor = c;
                        run = 1;
                    }
                }
                result += terminate(runColor, run, history) * 40;
            }
        }
        // 2x2 blocks
        for (int y = 0; y < size - 1; y++)
            for (int x = 0; x < size - 1; x++) {
                boolean c = modules[y][x];
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1])
                    result += 3;
            }
        // Balance of dark modules
        int dark = 0;
        for (boolean[] row : modules)
            for (boolean c : row)
                if (c)
                    dark++;
        int total = size * size;
        int k = (Math.abs(dark * 20 - total * 10) + total - 1) / total - 1;
        result += k * 10;
        return result;
    }

    private void addHistory(int run, int[] history) {
        if (history[0] == 0)
            run += size; // light border before the first run
        System.arraycopy(history, 0, history, 1, history.length - 1);
        history[0] = run;
    }

    private int countFinderLike(int[] h) {
        int n = h[1];
        boolean core = n > 0 && h[2] == n && h[3] == n * 3 && h[4] == n && h[5] == n;
        return (core && h[0] >= n * 4 && h[6] >= n ? 1 : 0) + (core && h[6] >= n * 4 && h[0] >= n ? 1 : 0);
    }

    private int terminate(boolean color, int run, int[] history) {
        if (color) {
            addHistory(run, history);
            run = 0;
        }
        run += size;
        addHistory(run, history);
        return countFinderLike(history);
    }

    private static boolean bit(int x, int i) {
        return ((x >>> i) & 1) != 0;
    }

    private static final class BitBuffer {
        private byte[] bits = new byte[64];
        int length;

        void append(int val, int len) {
            for (int i = len - 1; i >= 0; i--) {
                if (length == bits.length) {
                    byte[] n = new byte[bits.length * 2];
                    System.arraycopy(bits, 0, n, 0, bits.length);
                    bits = n;
                }
                bits[length++] = (byte) ((val >>> i) & 1);
            }
        }

        boolean get(int i) {
            return bits[i] != 0;
        }
    }
}
