// Differential harness, Defects4J Lang-22: Fraction.getReducedFraction of commons-lang3 3.14.0
// against the same class with the Lang-22 bug put back in greatestCommonDivisor (abs(MIN_VALUE) <= 1).
// Expected VIOLATION, e.g. (Integer.MIN_VALUE, 2).
import org.apache.commons.lang3.math.FractionBuggy;
import org.apache.commons.lang3.math.Fraction;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        int n = Verifier.nondetInt();
        int d = Verifier.nondetInt();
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
            FractionBuggy f = FractionBuggy.getReducedFraction(n, d);
            on = f.getNumerator();
            od = f.getDenominator();
        } catch (ArithmeticException e) {
            otherThrows = true;
        }
        assert fixedThrows == otherThrows && fn == on && fd == od;
    }
}
