package org.owasp.esapi;

/** Only the encoder; the tests use it for output after the sink, which has no oracle here. */
public class ESAPI {
    private static final Encoder ENCODER = new Encoder();
    public static Encoder encoder() { return ENCODER; }
}
