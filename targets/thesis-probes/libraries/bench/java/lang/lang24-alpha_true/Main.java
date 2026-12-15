// Restricted to the alphabet 0-9 . e E L l x X - + f d. Differential harness, Defects4J Lang-24 shape: isCreatable of commons-lang3 3.14.0 against an
// identical copy. SAFE by construction.
import org.apache.commons.lang3.math.NumberUtilsCopy;
import org.apache.commons.lang3.math.NumberUtils;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 5);
        for (int i = 0; i < s.length(); i++) {
            Verifier.assume("0123456789.eELlxX-+fd".indexOf(s.charAt(i)) >= 0);
        }
        boolean fixed = NumberUtils.isCreatable(s);
        boolean other = NumberUtilsCopy.isCreatable(s);
        assert fixed == other;
    }
}
