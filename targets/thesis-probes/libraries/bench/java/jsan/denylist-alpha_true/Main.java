// OSS-Fuzz harness DenylistFuzzer (google/oss-fuzz projects/json-sanitizer), unmodified, on nondet Strings of
// length <= 6 over the alphabet of RestrictedProvider (a domain restriction, not Jazzer's).
public class Main {
    public static void main(String[] args) {
        DenylistFuzzer.fuzzerTestOneInput(new RestrictedProvider(6));
    }
}
