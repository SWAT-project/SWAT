// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// Creating a lambda initializes the superinterfaces of its functional interface that declare a
// default method (JVMS 5.5): here Base, whose static initializer reaches the assert. The
// invokedynamic is the only trigger of that initializer, so it has to count as one
// (ClinitTargets); creating the lambda is not a callback (NoCallbackModel R3).
public class Main {
    static int input;

    static class Helper {
        static int k() {
            if (input > 1000 && input < 1001) assert false;
            return 1;
        }
    }

    interface Base {
        int K = Helper.k();

        default int base() {
            return K;
        }
    }

    interface Fn extends Base {
        int apply(int x);
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            Fn f = x -> x + 1;
        }
        if (a > 3) a--;
    }
}
