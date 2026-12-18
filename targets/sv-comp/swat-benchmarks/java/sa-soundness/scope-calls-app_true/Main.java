// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import com.google.swatscope.Relay;
import scopeapp.Hook;
import org.sosy_lab.sv_benchmarks.Verifier;
// A class outside the instrumentation scope calls an application method directly (not an override
// of a library method, so not a callback the extractor would look for). Library code knows no
// application code, so the extractor keeps a class that names an application class
// (ApplicationScope closure).
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Hook.input = a;
        if (b == 7) {
            Relay.run();
        }
        if (a > 3) a--;
    }
}
