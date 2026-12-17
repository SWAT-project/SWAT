// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import com.google.swatscope.Counter;
import org.sosy_lab.sv_benchmarks.Verifier;
// A library method writes a field of its class; the application reads it at the assert. The call is
// a library leaf that writes library state (g:lib), so the read has to be library state too
// (FieldLocations), or the branch around the call is irrelevant and never flipped.
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (b == 7) {
            Counter.bump(1);
        }
        if (a > 1000 && a < 1001) {
            if (Counter.count == 1) assert false;
        }
        if (a > 3) a--;
    }
}
