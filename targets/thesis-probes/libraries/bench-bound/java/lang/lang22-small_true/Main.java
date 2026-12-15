// Differential harness, Defects4J Lang-22 shape: Fraction.getReducedFraction of commons-lang3
// 3.14.0 against an identical copy. SAFE by construction.
import org.apache.commons.lang3.math.FractionCopy;
import org.apache.commons.lang3.math.Fraction;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        int n = Verifier.nondetInt();
        int d = Verifier.nondetInt();
        Verifier.assume(n >= -64 && n <= 64 && d >= -64 && d <= 64);
        boolean fixedThrows = false;
        boolean otherThrows = false;
        int fn = 0, fd = 0, on = 0, od = 0;
        try {
            Fraction f = Fraction.getReducedFraction(n, d);
            fn = f.getNumerator();
            fd = f.getDenominator();
        } catch (ArithmeticException e) {
            fixedThrows = true;
        }
        try {
            FractionCopy f = FractionCopy.getReducedFraction(n, d);
            on = f.getNumerator();
            od = f.getDenominator();
        } catch (ArithmeticException e) {
            otherThrows = true;
        }
        assert fixedThrows == otherThrows && fn == on && fd == od;
    }
}
