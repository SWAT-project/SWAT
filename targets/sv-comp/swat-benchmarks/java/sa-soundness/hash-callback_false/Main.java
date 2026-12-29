// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:1001 int:7
import java.util.HashMap;
import org.sosy_lab.sv_benchmarks.Verifier;
// HashMap.put calls the key's hashCode(), which calls back for an application key. Collections
// are not in the built-in no-callback model (NoCallbackModel).
public class Main {
    static int input;

    static class Key {
        public int hashCode() {
            if (input > 1000 && input < 100000) assert false;
            return 1;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        HashMap<Object, Integer> map = new HashMap<>();
        Key key = new Key();
        if (b == 7) {
            map.put(key, 1);
        }
        if (a > 3) a--;
    }
}
