import com.code_intelligence.jazzer.api.FuzzedDataProvider;

// OSS-Fuzz harness LanguageStringEncoderFuzzer (google/oss-fuzz projects/apache-commons-codec), unmodified, run on nondet data:
// every consumed String has length <= 6.
public class Main {
    public static void main(String[] args) {
        LanguageStringEncoderFuzzer.fuzzerTestOneInput(new FuzzedDataProvider(6));
    }
}
