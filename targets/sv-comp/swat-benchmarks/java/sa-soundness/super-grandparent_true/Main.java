// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// The assert is in an instance method declared two classes up and called with super.check(a):
// javac names the direct superclass (invokespecial Main$Mid.check), which does not declare it.
public class Main {
    static class Base {
        void check(int a) {
            if (a > 1000 && a < 1001) assert false;
        }
    }

    static class Mid extends Base {
    }

    static class Leaf extends Mid {
        int cnt;

        void check(int a) {
            cnt++;
        }

        void run(int a) {
            super.check(a);
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (b == 7) {
            new Leaf().run(a);
        }
        if (a > 3) a--;
    }
}
