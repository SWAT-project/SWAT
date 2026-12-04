// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:3
import org.sosy_lab.sv_benchmarks.Verifier;
// javac puts the int y into the slot of the float scratch (both one slot wide, so the class
// preparation keeps the slot), so the extractor saw y typed float and emitted no division guard
// for 100 / y, a branch SWAT reports: a desync, which rules out SAFE (found 2026-12-04). The
// VIOLATION variant must not be SAFE; the SAFE variant stays UNKNOWN while the guard is missing.
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            float scratch = b + 0.5f;
            System.out.println(scratch);
        }
        int y = b + 7;
        int x = 100 / y;
        if (x == 10) {
            if (a > 1000 && a < 1001) assert false;
        }
    }
}
