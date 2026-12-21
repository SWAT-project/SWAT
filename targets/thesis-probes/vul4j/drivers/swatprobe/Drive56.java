package swatprobe;

import hudson.tasks.junit.XMLEntityResolver;
import java.io.IOException;
import java.net.MalformedURLException;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/** VUL4J-56 (CVE-2018-1000056, CWE-918/611): XMLEntityResolver returns null for a system id that is not
 *  TestNG's, so the SAX parser fetches the (attacker's) external entity URL itself (XXE/SSRF). Input: the
 *  system id of an external entity/DTD in a test-result XML file.
 *  Seed (rule S2): oobxml. Oracle: SWAT sink check url at java/net/URL.<init>(String), called with the URL
 *  the parser would open. */
public class Drive56 {
    public static void main(String[] args) throws IOException, SAXException {
        try { drive(args.length > 0 ? args[0] : "oobxml"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (MalformedURLException e) { /* not a URL: the parser cannot open it, no violation */ }
    }

    public static void drive(String systemId) throws IOException, SAXException {
        InputSource in = new XMLEntityResolver().resolveEntity(null, systemId);
        // What the SAX parser does with the resolver's answer: null means "open the system id yourself";
        // an InputSource is opened by its own system id (if it has neither a system id nor a stream,
        // nothing is fetched).
        String fetched = in == null ? systemId : in.getSystemId();
        if (fetched != null) {
            new java.net.URL(fetched);
        }
    }
}
