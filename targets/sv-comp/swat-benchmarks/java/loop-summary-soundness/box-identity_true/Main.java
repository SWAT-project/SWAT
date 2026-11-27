// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// A returned closed form is boxed and compared by reference (the Integer cache).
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
        int b = Verifier.nondetInt();
        if (val < 0 || val > 10) return;
        Integer p = count(val);
        Integer q = 12;
        if (p == q) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
