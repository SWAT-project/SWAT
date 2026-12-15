import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The probe's FuzzedDataProvider with every char of a consumed String drawn from ALPHABET. */
public class RestrictedProvider extends FuzzedDataProvider {
    static final String ALPHABET = "\"\\<>/!-]sc";

    public RestrictedProvider(int bound) {
        super(bound);
    }

    @Override
    public String consumeString(int maxLength) {
        String s = super.consumeString(maxLength);
        for (int i = 0; i < s.length(); i++) {
            Verifier.assume(ALPHABET.indexOf(s.charAt(i)) >= 0);
        }
        return s;
    }
}
