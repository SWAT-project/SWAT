// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import java.util.Optional;
import java.util.function.Supplier;
import org.sosy_lab.sv_benchmarks.Verifier;
// The object is created by library code running a constructor reference (Item::new); no `new
// Item` appears in the program.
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
        Supplier<Object> make = Item::new;
        Object o = Optional.empty().orElseGet(make);
        if (b == 7) {
            String s = String.valueOf(o);
        }
        if (a > 3) a--;
    }
}
