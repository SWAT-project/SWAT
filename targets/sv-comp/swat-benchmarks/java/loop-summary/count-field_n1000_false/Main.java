// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:1000
import org.sosy_lab.sv_benchmarks.Verifier;
// loop-summary/count-field: the closed form is stored in a field, read back and compared.
public class Main {
    static int total;

    static void count(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        total = x;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        count(val);
        if (total == 4000) assert false;
    }
}
