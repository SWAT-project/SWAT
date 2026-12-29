// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import com.google.swatscope.Spawner;
import org.sosy_lab.sv_benchmarks.Verifier;
// A class outside the instrumentation scope runs application code on a thread of its own. The
// graph cannot show that code (it is outside main's call tree), so the extractor lists the class
// (libraryAsyncEntries) and SWAT must not use the graph; the job's write must also reach the
// assert's condition as a callback effect.
public class Main {
    static boolean done;

    static class Job implements Runnable {
        public void run() {
            done = true;
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        if (b == 7) {
            Spawner.spawn(new Job());
        }
        if (a > 1000 && a < 1001) {
            if (done) assert false;
        }
        if (a > 3) a--;
    }
}
