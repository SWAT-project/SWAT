import com.code_intelligence.jazzer.api.FuzzedDataProvider;

// OSS-Fuzz harness DenylistFuzzer (google/oss-fuzz projects/json-sanitizer), unmodified, run on nondet data:
// every consumed String has length <= 6.
public class Main {
    public static void main(String[] args) {
        DenylistFuzzer.fuzzerTestOneInput(new FuzzedDataProvider(2));
    }
}
