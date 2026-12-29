// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:1001 int:7
import org.sosy_lab.sv_benchmarks.ObjectFactory;
import org.sosy_lab.sv_benchmarks.Verifier;
// The object comes from Verifier.nondetObject, which calls the factory: the factory creates it.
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
            if (input > 1000 && input < 100000) assert false;
            return "item";
        }
    }

    static class Factory implements ObjectFactory<Object> {
        public Object createObject() {
            return new Item();
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        Object o = Verifier.nondetObject(Object.class, new Factory());
        if (b == 7) {
            String s = String.valueOf(o);
        }
        if (a > 3) a--;
    }
}
