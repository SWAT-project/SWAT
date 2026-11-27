// Expected verdict: SAFE. total(val) is 1 more than a multiple of 4.
// Paired VIOLATION inputs (must not fail here): int:1000
import org.sosy_lab.sv_benchmarks.Verifier;
// loop-summary/count-return-chain: the closed form is returned through two levels of calls.
public class Main {
    static int count(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x;
    }

    static int total(int b) {
        return count(b) + 1;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        if (total(val) == 4002) assert false;
    }
}
