// OSS-Fuzz harness IdempotenceFuzzer (google/oss-fuzz projects/json-sanitizer), unmodified, on nondet Strings of
// length <= 6 over the alphabet of RestrictedProvider (a domain restriction, not Jazzer's).
public class Main {
    public static void main(String[] args) {
        IdempotenceFuzzer.fuzzerTestOneInput(new RestrictedProvider(6));
    }
}
