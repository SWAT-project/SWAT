// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// Throwable's constructor calls fillInStackTrace(), which an application exception overrides:
// super(message) from its constructor calls back. A JDK exception's constructor with a message
// runs only JDK code (NoCallbackModel R5), but only on an object created with new, not as super.
public class Main {
    static int input;

    static class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }

        public synchronized Throwable fillInStackTrace() {
            if (input > 1000 && input < 1001) assert false;
            return this;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            try {
                throw new Failure("seven");
            } catch (Failure f) {
                a++;
            }
        }
        if (a > 3) a--;
    }
}
