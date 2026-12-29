package swatprobe;

import org.owasp.esapi.codecs.PercentCodec;

/** VUL4J-44 (CVE-2013-5960 entry, CWE-310; the property is CWE-116): PercentCodec.encodeCharacter ignores
 *  the immune characters it is given and percent-encodes them anyway. Input: the character to encode.
 *  Seed (rule S2): 'a' (the PoV's immune '%' replaced by a letter). Oracle: Oracle.keepsImmune: a character
 *  from the immune set comes back unchanged. */
public class Drive44Oracle {
    static final char[] IMMUNE = {'%', '!', '$', '*', '+', '-', '.', '=', '?', '@', '^', '_', '|', '~'};

    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0].charAt(0) : 'a'); }
        catch (AssertionError e) { /* reported by its line */ }
    }

    public static void drive(char c) {
        String r = new PercentCodec().encodeCharacter(IMMUNE, Character.valueOf(c));
        boolean immune = false;
        for (int i = 0; i < IMMUNE.length; i++) {
            if (IMMUNE[i] == c) { immune = true; }
        }
        Oracle.keepsImmune(c, immune, r);
    }
}
