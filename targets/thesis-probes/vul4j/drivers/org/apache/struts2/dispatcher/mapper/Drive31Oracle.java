package org.apache.struts2.dispatcher.mapper;

import org.apache.struts2.StrutsException;
import swatprobe.Oracle;

/** VUL4J-31 (CVE-2016-4436, CWE not mapped; CWE-20 by the oracle): DefaultActionMapper.cleanupActionName
 *  does not reject an action name outside the allowed-names pattern [a-zA-Z0-9._!/\-]* but "cleans" it by
 *  deleting the offending chunks (S2-035), so "${#foo='action',#foo}" becomes "fooactionfoo".
 *  Input: the raw action (or method) name extracted from the request URI.
 *  Seed (rule S1): "action" (DefaultActionMapperTest#testAllowedActionNames).
 *  Oracle: Oracle.rejects: a name with a character outside the allow-list must be rejected, not returned.
 *  In the library package because cleanupActionName is protected. */
public class Drive31Oracle {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "action"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (StrutsException e) { /* rejected: no violation */ }
    }

    public static void drive(String name) {
        new DefaultActionMapper().cleanupActionName(name);
        Oracle.rejects(true, !allowed(name), name);
    }

    /** The default allowed action names pattern [a-zA-Z0-9._!/\-]*, as a character loop. */
    static boolean allowed(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '!' || c == '/' || c == '-';
            if (!ok) return false;
        }
        return true;
    }
}
