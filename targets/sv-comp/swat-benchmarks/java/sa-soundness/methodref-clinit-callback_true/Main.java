// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import java.util.stream.IntStream;
import org.sosy_lab.sv_benchmarks.Verifier;
// Library code runs the method reference Foo::m; running it initializes Foo (JVMS 5.5), whose
// static initializer reaches the assert. Creating the method reference names no class to
// initialize, and Foo.m reaches no assert itself, so the callback has to count through its class
// (ClinitTargets.mayReachTarget).
public class Main {
    static int input;

    static class Helper {
        static int k() {
            if (input > 1000 && input < 1001) assert false;
            return 1;
        }
    }

    static class Foo {
        static int K = Helper.k();

        static int m(int x) {
            return x;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            IntStream.of(1).map(Foo::m).sum();
        }
        if (a > 3) a--;
    }
}
