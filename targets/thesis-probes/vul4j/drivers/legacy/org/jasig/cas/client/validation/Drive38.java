package org.jasig.cas.client.validation;

/** CVE-2014-4172 (VUL4J-38): the ticket is put into the validation URL unencoded, so a ticket with
 *  '&' adds parameters (parameter injection, CWE-74). Sink check: the query string of the URL sent
 *  to the CAS server has more than the two parameters ticket and service. */
public class Drive38 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "ST-1-abc-cas01.example.org"); } catch (AssertionError e) { /* reported by the marker */ }
    }

    public static void drive(String ticket) {
        Cas10TicketValidator v = new Cas10TicketValidator("https://cas.example.org/cas");
        String url = v.constructValidationUrl(ticket, "foobar");
        int q = url.indexOf('?');
        int params = 1;
        for (int i = q + 1; i < url.length(); i++) {
            if (url.charAt(i) == '&') params++;
        }
        if (params > 2) {
            System.out.println("SWAT-PROBE-VIOLATION injected URL parameter: " + url);
            throw new AssertionError("SWAT-PROBE-VIOLATION");
        }
    }
}
