// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import java.io.OutputStream;
import java.io.PrintStream;
import org.sosy_lab.sv_benchmarks.Verifier;
// System.out is replaced by a PrintStream over an application OutputStream, so println calls
// back into the application. A println on the JVM's own System.out runs only JDK code, which the
// extractor may assume only if nothing can replace System.out (NoCallbackModel R4).
public class Main {
    static int input;

    static class AppOut extends OutputStream {
        public void write(int c) {
            if (input > 1000 && input < 1001) assert false;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        System.setOut(new PrintStream(new AppOut()));
        if (b == 7) {
            System.out.println("x");
        }
        if (a > 3) a--;
    }
}
