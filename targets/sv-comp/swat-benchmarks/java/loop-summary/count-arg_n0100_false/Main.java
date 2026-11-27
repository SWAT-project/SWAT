// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:100
import org.sosy_lab.sv_benchmarks.Verifier;
// loop-summary/count-arg: a counting loop's closed form is passed to a helper that compares it.
public class Main {
    static void check(int s) {
        if (s == 400) assert false;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int x = 0;
        for (int i = 0; i < val; i++) {
            x += 4;
        }
        check(x);
    }
}
