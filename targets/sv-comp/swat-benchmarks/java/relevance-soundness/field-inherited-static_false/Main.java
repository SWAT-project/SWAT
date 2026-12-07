// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// The region writes a static field through a subclass (Sub.s), the assert's guard reads it through
// the declaring class (Base.s): one field, so one location.
public class Main {
    static class Base {
        static int s;
    }

    static class Sub extends Base {
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                Sub.s = 1;
            }
        }
        if (Base.s == 1) {
            if (b > 1000 && b < 100000) assert false;
        }
    }
}
