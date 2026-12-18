// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import java.util.ArrayList;
import java.util.List;
import org.sosy_lab.sv_benchmarks.Verifier;
// Library code runs the method reference Base::m on a Sub, which overrides m: the reference
// dispatches on its receiver, so Sub.m is a callback too, though no library method declares m.
public class Main {
    static int input;

    static class Base {
        void m() {
        }
    }

    static class Sub extends Base {
        void m() {
            if (input > 1000 && input < 1001) assert false;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        List<Base> list = new ArrayList<Base>();
        list.add(new Sub());
        if (b == 7) {
            list.forEach(Base::m);
        }
        if (a > 3) a--;
    }
}
