// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// The region writes an inherited field through a subclass reference, the assert's guard reads it
// through a superclass reference. javac names a field reference by the expression's static type
// (A3.x, A1.x); both resolve to the field A1 declares, so they must be one location.
public class Main {
    static class A1 {
        int x;
    }

    static class A2 extends A1 {
    }

    static class A3 extends A2 {
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        A3 a3 = new A3();
        A1 a1 = a3;
        for (int i = 0; i < 10; i++) {
            if (i == val) {
                a3.x = 1;
            }
        }
        if (a1.x == 1) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
