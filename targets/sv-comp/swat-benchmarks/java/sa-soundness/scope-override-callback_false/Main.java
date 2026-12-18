// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:1001 int:7
import com.google.swatscope.Base;
import org.sosy_lab.sv_benchmarks.Verifier;
// An application class overrides a method of a class outside the instrumentation scope, which
// calls it back: a callback like one from the JDK (CallbackTargets), now from a classpath library.
public class Main {
    static int input;

    static class Mine extends Base {
        public void hook() {
            if (input > 1000 && input < 100000) assert false;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            Base.runHook(new Mine());
        }
        if (a > 3) a--;
    }
}
