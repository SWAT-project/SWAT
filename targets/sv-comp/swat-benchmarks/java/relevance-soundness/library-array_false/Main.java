// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// The region passes an array to a library call that writes its elements (Arrays.fill), and the
// assert's guard reads them. The control for library-array-reused-slot: here the array has a local
// slot of its own.
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        int[] marks = new int[1];
        {
            int scratch = val + 1;
            System.out.println(scratch);
        }
        if (val == 3) {
            java.util.Arrays.fill(marks, 1);
        }
        if (marks[0] == 1) {
            if (b > 1000 && b < 100000) assert false;
        }
    }
}
