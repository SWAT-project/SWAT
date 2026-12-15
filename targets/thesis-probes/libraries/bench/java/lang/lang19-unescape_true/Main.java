// Defects4J Lang-19, fixed: commons-lang3 3.14.0 NumericEntityUnescaper. SAFE for length <= 8: an entity above 0x10FFFF (Character.toChars throws) needs 7 decimal or 6 hex digits, 9 chars.
import org.apache.commons.lang3.text.translate.NumericEntityUnescaper;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 8);
        String out = new NumericEntityUnescaper().translate(s);
        if (out.length() > s.length()) {
            System.out.println("longer");
        }
    }
}
