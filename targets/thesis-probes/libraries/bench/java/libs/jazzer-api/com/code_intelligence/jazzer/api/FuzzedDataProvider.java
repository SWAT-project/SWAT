package com.code_intelligence.jazzer.api;

import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * Jazzer's FuzzedDataProvider backed by SV-COMP nondet values, for running unmodified OSS-Fuzz
 * harnesses under SWAT. Every String is a fresh nondet String whose length is at most
 * min(maxLength, bound); the bound is the task's, given by Main. remainingBytes() is the bound
 * (each consume is independent, unlike Jazzer, where one byte stream is split).
 */
public class FuzzedDataProvider {
    private final int bound;

    public FuzzedDataProvider(int bound) {
        this.bound = bound;
    }

    public boolean consumeBoolean() {
        return Verifier.nondetBoolean();
    }

    public byte consumeByte() {
        return Verifier.nondetByte();
    }

    public char consumeChar() {
        return Verifier.nondetChar();
    }

    public int consumeInt() {
        return Verifier.nondetInt();
    }

    public int consumeInt(int min, int max) {
        int v = Verifier.nondetInt();
        Verifier.assume(v >= min && v <= max);
        return v;
    }

    public long consumeLong() {
        return Verifier.nondetLong();
    }

    public int remainingBytes() {
        return bound;
    }

    public String consumeString(int maxLength) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= Math.min(maxLength, bound));
        return s;
    }

    public String consumeRemainingAsString() {
        return consumeString(bound);
    }

    public String consumeAsciiString(int maxLength) {
        String s = consumeString(maxLength);
        for (int i = 0; i < s.length(); i++) {
            Verifier.assume(s.charAt(i) < 128);
        }
        return s;
    }

    public String consumeRemainingAsAsciiString() {
        return consumeAsciiString(bound);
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
