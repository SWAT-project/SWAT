// jsoup 1.17.2 Jsoup.clean with the basic safelist (an HTML sanitizer, the use the jsoup OSS-Fuzz
// project and LLM-generated harnesses target): no output may contain "<script". Expected SAFE (the basic
// safelist drops script elements; believed, not proven). jsoup reads its input through a
// java.io.StringReader (CharacterReader), so this task shows what Reader-based input does.
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    public static void main(String[] args) {
        String s = Verifier.nondetString();
        Verifier.assume(s.length() <= 8);
        String out = Jsoup.clean(s, Safelist.basic());
        assert !out.contains("<script");
    }
}
