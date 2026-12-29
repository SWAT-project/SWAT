// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// The assert is in a static method called through a subclass that only inherits it
// (invokestatic Main$Sub.check, declared in Main$Base). The extractor found no Main$Sub.check
// in its view and left the call a library leaf: no CALL edge, no assertion point behind it.
public class Main {
    static class Base {
        static void check(int a) {
            if (a > 1000 && a < 1001) assert false;
        }
    }

    static class Sub extends Base {
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (b == 7) {
            Sub.check(a);
        }
        if (a > 3) a--;
    }
}
