import com.code_intelligence.jazzer.api.FuzzedDataProvider;

// OSS-Fuzz harness EscapeHtmlFuzzer (google/oss-fuzz projects/apache-commons-lang), unmodified, run on nondet data:
// every consumed String has length <= 8.
public class Main {
    public static void main(String[] args) {
        EscapeHtmlFuzzer.fuzzerTestOneInput(new FuzzedDataProvider(8));
    }
}
