// Differential harness, Defects4J Lang-1 shape: createNumber of commons-lang3 3.14.0 against an
// identical copy of the class. SAFE by construction (deterministic, same code).
import org.apache.commons.lang3.math.NumberUtilsCopy;
import org.apache.commons.lang3.math.NumberUtils;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    static Object run(boolean other, String s) {
        try {
            return other ? NumberUtilsCopy.createNumber(s) : NumberUtils.createNumber(s);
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
