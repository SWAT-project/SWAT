package swatprobe;

import org.springframework.security.authentication.encoding.PlaintextPasswordEncoder;

/** VUL4J-73 (CVE-2019-11272, CWE-522): PlaintextPasswordEncoder.isPasswordValid turns a null stored
 *  (encoded) password into the string "null", so a user without a password authenticates with the raw
 *  password "null". Input: the raw password presented for a user whose stored password is null.
 *  Seed (rule S1): "abc123" (PlaintextPasswordEncoderTests#testBasicFunctionality, its raw password).
 *  Oracle: Oracle.authenticates: with no stored credential (encPass null), no raw password is genuine,
 *  so isPasswordValid must return false. */
public class Drive73Oracle {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "abc123"); }
        catch (AssertionError e) { /* reported by its line */ }
        // isPasswordValid documents no exception for rejected input
    }

    @SuppressWarnings("deprecation")
    public static void drive(String raw) {
        boolean valid = new PlaintextPasswordEncoder().isPasswordValid(null, raw, null);
        Oracle.authenticates(valid, false, raw);
    }
}
