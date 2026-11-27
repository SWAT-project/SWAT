// Expected verdict: SAFE. count(val) is a multiple of 4.
// Paired VIOLATION inputs (must not fail here): int:1000
import org.sosy_lab.sv_benchmarks.Verifier;
// loop-summary/count-return: a counting loop's closed form is returned to the caller.
public class Main {
    static int count(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        if (count(val) == 4001) assert false;
    }
}
