// Expected verdict: SAFE. scan(val) is at most n.
// Paired VIOLATION inputs (must not fail here): int:997
import org.sosy_lab.sv_benchmarks.Verifier;
// loop-summary/ternary-return-in-loop: a counter merged by a diamond per iteration is returned.
public class Main {
    static int scan(int val) {
        int c = 0;
        for (int i = 0; i < 1000; i++) {
            if (i < val) {
                c++;
            }
        }
        return c;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        if (scan(val) == 1001) assert false;
    }
}
