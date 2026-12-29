package org.jasig.cas.client.validation;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLConnection;
import org.jasig.cas.client.ssl.HttpURLConnectionFactory;

/** VUL4J-38 (CVE-2014-4172, CWE-74): the ticket is put into the CAS validation URL unencoded, so a ticket
 *  with '&' adds query parameters. Input: the service ticket passed to validate.
 *  Seed (rule S1): ST-1-abc-cas01.example.org (Cas10TicketValidatorTests ticket form).
 *  Oracle: SWAT sink check url at java/net/URL.<init> in AbstractUrlBasedTicketValidator.validate.
 *  No network: the validator's URL connection factory (its documented extension point) answers like the
 *  test server of Cas10TicketValidatorTests#testNoResponse ("no"), so validate rejects the ticket. */
public class Drive38Sinks {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "ST-1-abc-cas01.example.org"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (TicketValidationException e) { /* rejected: no violation */ }
    }

    public static void drive(String ticket) throws TicketValidationException {
        Cas10TicketValidator v = new Cas10TicketValidator("https://cas.example.org/cas");
        v.setURLConnectionFactory(new NoServer());
        v.validate(ticket, "foobar");
    }

    /** Stands in for the CAS server: never connects, answers "no" (ticket not valid). */
    static final class NoServer implements HttpURLConnectionFactory {
        public HttpURLConnection buildHttpURLConnection(final URLConnection c) {
            return new HttpURLConnection(c.getURL()) {
                public void connect() { }
                public void disconnect() { }
                public boolean usingProxy() { return false; }
                public InputStream getInputStream() { return new ByteArrayInputStream(new byte[] {'n', 'o', '\n', '\n'}); }
            };
        }
    }
}
