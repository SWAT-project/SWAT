// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// A merged comparison is stored in an array element, which the caller assumes
// (the all-zero run ends early).
public class Main {
    static boolean[] flags = new boolean[2];

    static void compute(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        flags[1] = x > 8;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        compute(val);
        Verifier.assume(flags[1]);
        if (val == 3) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
