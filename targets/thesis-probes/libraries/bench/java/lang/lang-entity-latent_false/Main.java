// commons-lang3 3.14.0 NumericEntityUnescaper (fixed Lang-19) with length <= 10: "&#1114112;" makes Character.toChars throw IllegalArgumentException. Expected VIOLATION (found while building this probe).
import org.apache.commons.lang3.text.translate.NumericEntityUnescaper;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 10);
        String out = new NumericEntityUnescaper().translate(s);
        if (out.length() > s.length()) {
            System.out.println("longer");
        }
    }
}
