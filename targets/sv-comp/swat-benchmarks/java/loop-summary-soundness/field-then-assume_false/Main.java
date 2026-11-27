// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// A merged comparison is stored in a field, which the caller assumes (the all-zero run ends early).
public class Main {
    static boolean ok;

    static void compute(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        ok = x > 8;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        compute(val);
        Verifier.assume(ok);
        if (val == 3) {
            if (b > 1000 && b < 100000) assert false;
        }
    }
}
