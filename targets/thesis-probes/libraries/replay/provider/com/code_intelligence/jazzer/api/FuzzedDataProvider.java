package com.code_intelligence.jazzer.api;

import java.util.Random;

/** Random FuzzedDataProvider with the SWAT adapter's semantics (fresh strings of length <= bound). */
public class FuzzedDataProvider {
    public static Random R = new Random(1);
    public static String ALPHA = "";
    public static StringBuilder LOG = new StringBuilder();
    private final int bound;

    public FuzzedDataProvider(int bound) { this.bound = bound; }

    private static final int[] EDGES = {0, 1, -1, 2, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE + 1, 1 << 30, -(1 << 30)};

    public boolean consumeBoolean() { boolean b = R.nextBoolean(); LOG.append("bool:").append(b).append(' '); return b; }
    public byte consumeByte() { return (byte) consumeInt(); }
    public char consumeChar() { return randChar(); }
    public int consumeInt() {
        int v = R.nextInt(3) == 0 ? EDGES[R.nextInt(EDGES.length)] : (R.nextBoolean() ? R.nextInt(41) - 20 : R.nextInt());
        LOG.append("int:").append(v).append(' ');
        return v;
    }
    public int consumeInt(int min, int max) {
        int v = min + R.nextInt(max - min + 1);
        LOG.append("int:").append(v).append(' ');
        return v;
    }
    public long consumeLong() { return consumeInt(); }
    public int remainingBytes() { return bound; }
    private char randChar() {
        int k = R.nextInt(10);
        if (k < 7 && !ALPHA.isEmpty()) return ALPHA.charAt(R.nextInt(ALPHA.length()));
        if (k < 9) return (char) (32 + R.nextInt(95));
        return (char) R.nextInt(0x10000);
    }
    public String consumeString(int maxLength) {
        int n = R.nextInt(Math.min(maxLength, bound) + 1);
        char[] c = new char[n];
        for (int i = 0; i < n; i++) c[i] = randChar();
        String s = new String(c);
        LOG.append("str:").append(escape(s)).append(' ');
        return s;
    }
    public String consumeRemainingAsString() { return consumeString(bound); }
    public String consumeAsciiString(int maxLength) { return consumeString(maxLength); }
    public String consumeRemainingAsAsciiString() { return consumeString(bound); }

    static String escape(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            if (ch >= 32 && ch < 127 && ch != '"' && ch != '\\') b.append(ch);
            else b.append(String.format("\\u%04x", (int) ch));
        }
        return b.append('"').toString();
    }

    public <T> T pickValue(T[] values) {
        return values[consumeInt(0, values.length - 1)];
    }

    public <T> T pickValue(java.util.Collection<T> values) {
        int k = consumeInt(0, values.size() - 1);
        for (T v : values) {
            if (k-- == 0) {
                return v;
            }
        }
        throw new IllegalArgumentException("empty");
    }

    public char pickValue(char[] values) {
        return values[consumeInt(0, values.length - 1)];
    }

    public int pickValue(int[] values) {
        return values[consumeInt(0, values.length - 1)];
    }
}
