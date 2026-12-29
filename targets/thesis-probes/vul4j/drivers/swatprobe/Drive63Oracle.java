package swatprobe;

import org.onosproject.ovsdb.rfc.utils.VersionUtil;

/** VUL4J-63 (CVE-2018-1000615, CWE-248 denial of service): VersionUtil.versionCompare parses an OVSDB
 *  version string from the network without checking its form and throws NullPointerException,
 *  ArrayIndexOutOfBoundsException or NumberFormatException on a malformed one, crashing the OVSDB handler.
 *  Input: the peer's version string (fromVersion), compared against the constant "1.2.3".
 *  Seed (rule S1): "1.2.3" (VersionUtilTest#testVersionCompare). Oracle: Oracle.robust: versionCompare
 *  documents no exception (only versionMatch documents IllegalArgumentException), so any unchecked
 *  exception escaping it is a crash on untrusted input. The try/catch in drive is the oracle, not a
 *  rejection; it does not catch AssertionError. */
public class Drive63Oracle {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "1.2.3"); }
        catch (AssertionError e) { /* reported by its line */ }
    }

    public static void drive(String v) {
        try {
            VersionUtil.versionCompare(v, "1.2.3");
        } catch (RuntimeException e) {
            Oracle.robust(e, v);
        }
    }
}
