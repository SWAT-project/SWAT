package swatprobe;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.HttpRange;

/** VUL4J-70 (CVE-2018-15756, CWE-400): HttpRange accepts any number of overlapping ranges, so one
 *  request makes the server send the resource many times over (amplification). Input: the Range header value.
 *  Seed (rule S1): "bytes=0-1,2-3" (HttpRangeTests.toResourceRegionsValidations, "below length").
 *  Oracle: Oracle.bounded: the regions served for a 5-byte resource total at most 5 bytes. */
public class Drive70Oracle {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "bytes=0-1,2-3"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (IllegalArgumentException e) { /* rejected: malformed range, too many ranges, or sum too large */ }
    }

    public static void drive(String range) {
        ByteArrayResource resource = new ByteArrayResource("12345".getBytes(StandardCharsets.UTF_8));
        List<ResourceRegion> regions = HttpRange.toResourceRegions(HttpRange.parseRanges(range), resource);
        long total = 0;
        for (int i = 0; i < regions.size(); i++) {
            total += regions.get(i).getCount();
        }
        Oracle.bounded(total, 5, "bytes served for a 5-byte resource");
    }
}
