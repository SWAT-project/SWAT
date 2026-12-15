import com.code_intelligence.jazzer.api.FuzzedDataProvider;

// OSS-Fuzz harness ParserFuzzer (google/oss-fuzz projects/apache-commons-cli), unmodified, run on nondet data:
// every consumed String has length <= 6.
public class Main {
    public static void main(String[] args) {
        ParserFuzzer.fuzzerTestOneInput(new FuzzedDataProvider(6));
    }
}
