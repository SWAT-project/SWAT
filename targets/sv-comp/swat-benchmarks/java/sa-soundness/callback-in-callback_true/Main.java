// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// The object that reaches the assert is created inside another callback (Maker.toString), which
// only library code calls.
public class Main {
    static int input;
    static class Never {
        public String toString() {
            assert false;
            return "never";
        }
    }
    static class Item {
        public String toString() {
            if (input > 1000 && input < 1001) assert false;
            return "item";
        }
    }

    static class Maker {
        public String toString() {
            return String.valueOf(new Item());
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        Object maker = new Maker();
        if (b == 7) {
            String s = String.valueOf(maker);
        }
        if (a > 3) a--;
    }
}
