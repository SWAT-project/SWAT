// Defects4J Lang-19, buggy NumericEntityUnescaper (put back into 3.14.0): "&#" or "&#1" read past the end (StringIndexOutOfBoundsException). Expected VIOLATION.
import org.apache.commons.lang3.text.translate.NumericEntityUnescaperBuggy;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 8);
        String out = new NumericEntityUnescaperBuggy().translate(s);
        if (out.length() > s.length()) {
            System.out.println("longer");
        }
    }
}
