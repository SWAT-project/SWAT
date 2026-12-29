package swatprobe;

import org.apache.commons.io.FilenameUtils;

/** VUL4J-14 (CVE-2021-29425, CWE-20) as legacy Drive14, without a hand-written check: FilenameUtils.normalize
 *  accepts "//../foo" (and "\\..\foo") as a UNC prefix whose "host" is "..", so the normalized name
 *  still climbs out of the directory an application joins it to. Input: a file name to sanitize.
 *  Seed (rule S1): "//server/a/b.txt" (FilenameUtilsTestCase, UNC names; as legacy Drive14). Oracle: SWAT
 *  sink check subpath at java/io/File.<init>(String,String) (the child argument), in drive. */
public class Drive14 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "//server/a/b.txt"); } catch (AssertionError e) { /* reported by the oracle's line */ }
    }

    public static void drive(String name) {
        String clean = FilenameUtils.normalize(name);
        if (clean != null) {
            new java.io.File("/srv/base", clean);
        }
    }
}
