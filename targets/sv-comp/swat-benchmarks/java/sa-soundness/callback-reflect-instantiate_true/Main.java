// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// The object is created by reflection: the analysis cannot follow it and must give up (open).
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

    public static void main(String[] args) throws Exception {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        Object o = Item.class.getDeclaredConstructor().newInstance();
        if (b == 7) {
            String s = String.valueOf(o);
        }
        if (a > 3) a--;
    }
}
