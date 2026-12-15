package swatprobe;

import org.apache.commons.io.FilenameUtils;

/** CVE-2021-29425 (VUL4J-14): getPrefixLength accepts "//../foo" (and "\\..\foo") as a UNC prefix whose
 *  "host" is a relative path segment, so normalize() keeps a path that escapes. Oracle: a UNC prefix
 *  (starts with two separators, prefix length > 2) whose host part is "." or "..". */
public class Drive14 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "//server/a/b.txt"); } catch (AssertionError e) { /* reported by the marker */ }
    }

    public static void drive(String name) {
        int len = FilenameUtils.getPrefixLength(name);
        if (len > 2 && (name.startsWith("//") || name.startsWith("\\\\"))) {
            String host = name.substring(2, len - 1);
            if (host.equals("..") || host.equals(".")) {
                System.out.println("SWAT-PROBE-VIOLATION UNC host is a relative segment: " + name); throw new AssertionError("SWAT-PROBE-VIOLATION");
            }
        }
    }
}
