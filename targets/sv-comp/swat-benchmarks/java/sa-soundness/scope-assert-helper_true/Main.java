// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import com.google.swatscope.Checker;
import org.sosy_lab.sv_benchmarks.Verifier;
// The assert is in a class outside the instrumentation scope. Library code reaches no assert, so
// the extractor keeps a class that names AssertionError in the graph (ApplicationScope hazard);
// as a library leaf, the call would be pruned.
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (b == 7) {
            if (a > 1000 && a < 1001) Checker.fail();
        }
        if (a > 3) a--;
    }
}
