// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// The region only picks the receiver of a later call, and the callee that runs decides the result
// the assert's guard reads. The call is a branch on its receiver; the relevance analysis did not
// count the receiver as read by it (found 2026-12-04: a false SAFE).
public class Main {
    interface Shape {
        int area();
    }

    static class Circle implements Shape {
        public int area() {
            return 1;
        }
    }

    static class Square implements Shape {
        public int area() {
            return 2;
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        Shape r;
        if (val == 3) {
            r = new Circle();
        } else {
            r = new Square();
        }
        if (r.area() == 1) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
