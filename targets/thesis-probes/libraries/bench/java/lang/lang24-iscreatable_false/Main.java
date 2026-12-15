// Differential harness, Defects4J Lang-24: isCreatable of commons-lang3 3.14.0 against the same
// class with the Lang-24 bug put back (an L suffix is accepted after a decimal point).
// Expected VIOLATION, e.g. "1.L".
import org.apache.commons.lang3.math.NumberUtilsBuggy;
import org.apache.commons.lang3.math.NumberUtils;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 5);
        boolean fixed = NumberUtils.isCreatable(s);
        boolean other = NumberUtilsBuggy.isCreatable(s);
        assert fixed == other;
    }
}
