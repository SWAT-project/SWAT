package mockjdk;

import java.io.UnsupportedEncodingException;

/**
 * java.net.URLDecoder.decode, re-implemented in application code so that SWAT executes it
 * symbolically (the JDK method is not instrumented and not modelled: a symbolic argument is a
 * context loss). Simplified: a percent escape decodes to the single char of its byte value (no
 * UTF-8 multi-byte sequences), and a malformed escape is kept as it is instead of throwing
 * IllegalArgumentException.
 */
public final class URLDecoder {
    private URLDecoder() {}

    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    public static String decode(String s, String enc) throws UnsupportedEncodingException {
        StringBuilder sb = new StringBuilder();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '+') {
                sb.append(' ');
                i++;
            } else if (c == '%') {
                int hi = i + 1 < n ? hex(s.charAt(i + 1)) : -1;
                int lo = i + 2 < n ? hex(s.charAt(i + 2)) : -1;
                if (hi >= 0 && lo >= 0) {
                    sb.append((char) (hi * 16 + lo));
                    i += 3;
                } else {
                    sb.append(c);
                    i++;
                }
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    public static String decode(String s) {
        try {
            return decode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }
}
