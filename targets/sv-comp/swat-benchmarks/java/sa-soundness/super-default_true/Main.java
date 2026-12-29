// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// The assert is in an interface default method reached with super.check(a) from a subclass of
// the implementing class: invokespecial Main$Impl.check, which resolves to Main$Checker.check.
public class Main {
    interface Checker {
        default void check(int a) {
            if (a > 1000 && a < 1001) assert false;
        }
    }

    static class Impl implements Checker {
    }

    static class Sub extends Impl {
        int cnt;

        public void check(int a) {
            cnt++;
        }

        void run(int a) {
            super.check(a);
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (b == 7) {
            new Sub().run(a);
        }
        if (a > 3) a--;
    }
}
