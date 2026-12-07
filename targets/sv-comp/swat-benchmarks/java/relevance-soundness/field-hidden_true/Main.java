// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// Hiding declares a field h that hides Base's h. The region writes Hiding's h through a Hiding
// reference and Base's h in a method of Base; the assert's guard reads Base's h through a cast.
// Only the write in Base's method reaches the guard.
public class Main {
    static class Base {
        int h;

        void mark() {
            h = 1;
        }
    }

    static class Hiding extends Base {
        int h;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Hiding hd = new Hiding();
        for (int i = 0; i < 10; i++) {
            if (i < val) {
                hd.h++;
            }
            if (i == val) {
                hd.mark();
            }
        }
        if (((Base) hd).h == 1) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
