// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// The region writes an array element that a callee reads. javac puts the double[] d into the slot
// of the int[] scratch, whose scope has ended; SootUp's frontend types a slot's local by the first
// value stored in it, so d's local is typed int[] and d[0] = 1.0 wrote int array elements, while
// read() reads its double[] parameter (found 2026-12-04: a false SAFE).
public class Main {
    static int read(double[] p) {
        return (int) p[0];
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            int[] scratch = new int[1];
            scratch[0] = val;
            System.out.println(scratch[0]);
        }
        double[] d = new double[1];
        if (val == 3) {
            d[0] = 1.0;
        }
        if (read(d) == 1) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
