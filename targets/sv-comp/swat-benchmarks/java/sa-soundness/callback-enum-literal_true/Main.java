// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import java.util.EnumSet;
import org.sosy_lab.sv_benchmarks.Verifier;
// The enum constant (an anonymous subclass) is created by the enum's static initializer, which
// library code runs from the class literal (EnumSet.allOf); its toString reaches the assert.
public class Main {
    static int input;
    static class Never {
        public String toString() {
            assert false;
            return "never";
        }
    }
    enum Kind {
        A {
            public String toString() {
                if (input > 1000 && input < 1001) assert false;
                return "a";
            }
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            String s = EnumSet.allOf(Kind.class).toString();
        }
        if (a > 3) a--;
    }
}
