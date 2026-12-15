// Differential harness, Defects4J Lang-1: createNumber of commons-lang3 3.14.0 against the same
// class with the Lang-1 bug put back (hex numbers with leading zeroes or 8 digits above 7fffffff).
// Expected VIOLATION, e.g. "#80000000" (Integer.decode overflows in the buggy copy).
import org.apache.commons.lang3.math.NumberUtilsBuggy;
import org.apache.commons.lang3.math.NumberUtils;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    static Object run(boolean other, String s) {
        try {
            return other ? NumberUtilsBuggy.createNumber(s) : NumberUtils.createNumber(s);
        } catch (RuntimeException e) {
            return e.getClass();
        }
    }

    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 9);
        Object fixed = run(false, s);
        Object other = run(true, s);
        assert java.util.Objects.equals(fixed, other);
    }
}
