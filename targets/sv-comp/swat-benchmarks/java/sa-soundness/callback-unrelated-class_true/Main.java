// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// Never.toString asserts but no Never is ever created; Item, created on one path, reaches the
// assert through String.valueOf(Object). Only Item's callback may count (InstantiatedTypes).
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

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        Object o = "text";
        if (b == 7) {
            o = new Item();
        }
        String s = String.valueOf(o);
        if (a > 3) a--;
    }
}
