// Differential harness, Defects4J Lang-24 shape: isCreatable of commons-lang3 3.14.0 against an
// identical copy. SAFE by construction.
import org.apache.commons.lang3.math.NumberUtilsCopy;
import org.apache.commons.lang3.math.NumberUtils;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 2);
        boolean fixed = NumberUtils.isCreatable(s);
        boolean other = NumberUtilsCopy.isCreatable(s);
        assert fixed == other;
    }
}
