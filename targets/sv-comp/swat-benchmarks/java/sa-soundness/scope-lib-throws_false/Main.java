// Expected verdict: VIOLATION. Violating inputs (nondet call order): int:7
import com.google.swatscope.Arr;
import org.sosy_lab.sv_benchmarks.Verifier;
// A library method (outside the executor's scope) indexes an array; under no-runtime-exception the
// RuntimeException it may raise must stay a target. With the scope the class is a library leaf and
// the pre-check's site facts take the call as unable to raise (left to the callee): the extractor
// therefore gets no scope under no-runtime-exception (StaticPreAnalysis).
public class Main {
    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int[] arr = new int[2];
        if (a == 7) {
            Arr.get(arr, 5);
        }
        System.out.println("done");
    }
}
