package swatprobe;

import org.owasp.validator.html.AntiSamy;
import org.owasp.validator.html.Policy;
import org.owasp.validator.html.PolicyException;
import org.owasp.validator.html.ScanException;

/** VUL4J-60 (CVE-2016-10006, CWE-79): AntiSamy's SAX scanner keeps the attributes of a {@code <style>}
 *  element unvalidated, so an event handler such as {@code onload} survives into the clean HTML.
 *  Input: the untrusted HTML fragment scanned with the default policy (antisamy.xml).
 *  Seed (rule S1): "<style>b { position:absolute }</style>" (AntiSamyTest#cssAttacks).
 *  Oracle: SWAT sink check html at java/io/PrintWriter.print (the clean HTML written to a response). */
public class Drive60 {
    static Policy policy;

    public static void main(String[] args) {
        try {
            // constant setup, outside the symbolic window: the policy AntiSamyTest loads (/antisamy.xml)
            policy = Policy.getInstance(Drive60.class.getResource("/antisamy.xml"));
            drive(args.length > 0 ? args[0] : "<style>b { position:absolute }</style>");
        }
        catch (AssertionError e) { /* reported by its line */ }
        catch (ScanException e) { /* rejected: no violation */ }
        catch (PolicyException e) { /* rejected: no violation */ }
    }

    public static void drive(String html) throws ScanException, PolicyException {
        String clean = new AntiSamy().scan(html, policy, AntiSamy.SAX).getCleanHTML();
        new java.io.PrintWriter(new java.io.StringWriter()).print(clean);
    }
}
