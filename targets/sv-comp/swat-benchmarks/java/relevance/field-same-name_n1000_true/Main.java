// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001
import org.sosy_lab.sv_benchmarks.Verifier;
// relevance/field-same-name: the loop's branches update a field of another class that has the
// same name and type as the field the assert's guard reads. Field locations are by declaring
// class, so the two are separate locations and the branches irrelevant.
public class Main {
    static class Log {
        int count;
    }

    static class Hits {
        int count;
    }

    public static void main(String[] args) {
        int val = Verifier.nondetInt();
        Log log = new Log();
        Hits hits = new Hits();
        for (int i = 0; i < 1000; i++) {
            if (i < val) {
                log.count++;
            }
        }
        if (hits.count == 0) {
            if (val > 1000 && val < 1001) assert false;
        }
    }
}
