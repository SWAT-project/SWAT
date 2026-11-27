// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// A merged comparison is returned and assumed by the caller: assume(false) for val < 3
// (the all-zero run ends early there) must not hide the larger trip counts.
public class Main {
    static boolean big(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x > 8;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Verifier.assume(big(val));
        if (val == 3) {
            if (b > 1000 && b < 100000) assert false;
        }
    }
}
