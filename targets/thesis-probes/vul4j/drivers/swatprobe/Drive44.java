package swatprobe;

import org.owasp.esapi.codecs.PercentCodec;

/** CVE-2013-5960 family (VUL4J-44): PercentCodec.encodeCharacter ignores the immune characters and
 *  percent-encodes them anyway. Oracle: a character from the immune set comes back changed. */
public class Drive44 {
    static final char[] IMMUNE = {'%', '!', '$', '*', '+', '-', '.', '=', '?', '@', '^', '_', '|', '~'};

    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0].charAt(0) : 'a'); } catch (AssertionError e) { /* reported by the marker */ }
    }

    public static void drive(char c) {
        String r = new PercentCodec().encodeCharacter(IMMUNE, Character.valueOf(c));
        boolean immune = false;
        for (int i = 0; i < IMMUNE.length; i++) {
            if (IMMUNE[i] == c) { immune = true; }
        }
        if (immune && !(r.length() == 1 && r.charAt(0) == c)) {
            System.out.println("SWAT-PROBE-VIOLATION immune character encoded: " + r);
            throw new AssertionError("SWAT-PROBE-VIOLATION");
        }
    }
}
