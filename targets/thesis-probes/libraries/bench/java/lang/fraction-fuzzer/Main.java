import com.code_intelligence.jazzer.api.FuzzedDataProvider;

// OSS-Fuzz harness FractionFuzzer (google/oss-fuzz projects/apache-commons-lang), unmodified, run on nondet data:
// every consumed String has length <= 6.
public class Main {
    public static void main(String[] args) {
        FractionFuzzer.fuzzerTestOneInput(new FuzzedDataProvider(6));
    }
}
