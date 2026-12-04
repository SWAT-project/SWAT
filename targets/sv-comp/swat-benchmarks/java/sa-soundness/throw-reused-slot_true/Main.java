// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:3
import org.sosy_lab.sv_benchmarks.Verifier;
// As receiver-reused-slot for a thrown exception: sh sits in the slot of the int scratch, so the
// extractor's trace of the thrown x through q skipped q = sh, and the throw's THROW edge led only
// to the IllegalArgumentException handler. The throw's pseudo exception edges still reach the
// IllegalStateException handler with the assert, so this was no false SAFE (2026-12-04): the walk
// resyncs there.
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        {
            int scratch = b + 1;
            System.out.println(scratch);
        }
        RuntimeException sh = new IllegalStateException();
        RuntimeException q;
        if (b == 3) {
            q = sh;
        } else {
            q = new IllegalArgumentException();
        }
        try {
            RuntimeException x = q;
            throw x;
        } catch (IllegalStateException e) {
            if (a > 1000 && a < 1001) assert false;
        } catch (IllegalArgumentException e) {
            System.out.println("iae");
        }
    }
}
