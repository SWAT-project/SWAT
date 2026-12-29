package swatprobe;

import org.springframework.data.mapping.PropertyPath;
import org.springframework.data.mapping.PropertyReferenceException;

/** VUL4J-67 (CVE-2018-1274, CWE-770): PropertyPath.from parses a dotted property path of any depth, so an
 *  attacker-supplied path makes it build an unbounded chain of PropertyPath objects. Input: a dotted property
 *  path on Left, doubled ({@code p + "." + p}) 8 times as the PoV does (it doubles 9 times).
 *  Seed (rule S1): foo.bar (PropertyPathUnitTests#rejectsTooLongPath). Oracle: Oracle.bounded: the parsed
 *  path has at most 1000 segments (the depth the fix documents as the limit). */
public class Drive67Oracle {
    static final int DOUBLINGS = 8;

    static class Left { Right foo; }
    static class Right { Left bar; }

    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "foo.bar"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (IllegalArgumentException e) { /* rejected: path too deep or empty */ }
        catch (PropertyReferenceException e) { /* rejected: no such property */ }
    }

    public static void drive(String input) {
        String source = input;
        for (int i = 0; i < DOUBLINGS; i++) {
            source = source + "." + source;
        }
        PropertyPath path = PropertyPath.from(source, Left.class);
        long segments = 0;
        for (PropertyPath p = path; p != null; p = p.next()) {
            segments++;
        }
        Oracle.bounded(segments, 1000, "path segments");
    }
}
