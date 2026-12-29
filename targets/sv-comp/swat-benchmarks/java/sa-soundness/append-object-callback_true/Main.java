// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// StringBuilder.append(Object) converts its argument with toString(), which calls back for an
// application object. Appending a String runs only JDK code (NoCallbackModel R1'), so the model
// has to tell the argument apart by what it is, not by the declared parameter type.
public class Main {
    static int input;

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
        StringBuilder sb = new StringBuilder();
        Object text = "text";
        Object item = new Item();
        sb.append(text);
        if (b == 7) {
            sb.append(item);
        }
        if (a > 3) a--;
    }
}
