// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:3 int:1001
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.sosy_lab.sv_benchmarks.Verifier;
// A returned closed form is the length of a stream read, which the executor ignores (concrete).
public class Main {
    static int count(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x;
    }

    public static void main(String[] args) throws IOException {
        int val = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (val < 0 || val > 10) return;
        InputStream in = new ByteArrayInputStream(new byte[64]);
        byte[] buf = new byte[64];
        int r = in.read(buf, 0, count(val));
        if (r == 12) {
            if (b > 1000 && b < 100000) assert false;
        }
    }
}
