// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:3 int:1001
import java.util.Arrays;
import java.util.Comparator;
import org.sosy_lab.sv_benchmarks.Verifier;
// A comparator called back by the library returns values computed by a counting loop.
public class Main {
    static int weight(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x;
    }

    static class ByWeight implements Comparator<Integer> {
        public int compare(Integer p, Integer q) {
            return weight(p) - weight(q);
        }
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (val < 0 || val > 10) return;
        Integer[] a = {val, 2};
        Arrays.sort(a, new ByWeight());
        if (a[0] == 2 && val > 2) {
            if (b > 1000 && b < 1001) assert false;
        }
    }
}
