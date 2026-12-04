// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:3
import org.sosy_lab.sv_benchmarks.Verifier;
// javac puts sh into the slot of the int scratch, whose scope has ended, so the extractor saw sh
// typed int. The receiver resolution skipped the definition r = sh as one that cannot hold a
// Shape, r.area(a) got a call edge to Square.area only, and the assert in Circle.area was not in
// the graph (found 2026-12-04: a false SAFE). The assert on args keeps the graph's target points
// non-empty, without it the explorer would not use the graph at all.
public class Main {
    interface Shape {
        int area(int a);
    }

    static class Circle implements Shape {
        public int area(int a) {
            if (a > 1000 && a < 1001) assert false;
            return 1;
        }
    }

    static class Square implements Shape {
        public int area(int a) {
            return 2;
        }
    }

    public static void main(String[] args) {
        assert args != null;
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            int scratch = b + 1;
            System.out.println(scratch);
        }
        Shape sh = new Circle();
        Shape r;
        if (b == 3) {
            r = sh;
        } else {
            r = new Square();
        }
        r.area(a);
    }
}
