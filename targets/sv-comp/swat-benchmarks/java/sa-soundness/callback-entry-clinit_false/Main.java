// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// The object that calls back is created by the entry class's static initializer, which runs
// before main.
public class Main {
    static int input;
    static Object ITEM = new Item();
    static class Never {
        public String toString() {
            assert false;
            return "never";
        }
    }
    static class Item {
        public String toString() {
            if (input > 1000 && input < 100000) assert false;
            return "item";
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            String s = String.valueOf(ITEM);
        }
        if (a > 3) a--;
    }
}
