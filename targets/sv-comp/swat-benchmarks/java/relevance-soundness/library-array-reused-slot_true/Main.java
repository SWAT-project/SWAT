// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// As library-array, but javac puts the array into the local slot of the int scratch, whose scope
// has ended. SootUp's frontend types a slot's local by the first value stored in it, so the
// array's local is typed int, and the data-flow facts of Arrays.fill lacked the write to the array
// elements (found 2026-12-03: a false SAFE).
public class Main {
    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            int scratch = val + 1;
            System.out.println(scratch);
        }
        int[] marks = new int[1];
        if (val == 3) {
            java.util.Arrays.fill(marks, 1);
        }
        if (marks[0] == 1) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
