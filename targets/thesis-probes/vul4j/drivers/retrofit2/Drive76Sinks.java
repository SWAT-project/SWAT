package retrofit2;

import okhttp3.HttpUrl;

/** VUL4J-76 (CVE-2018-1000850, CWE-22): an encoded @Path value with a "." or ".." segment is put into the
 *  relative URL unchanged, and okhttp resolves it against the base URL as a dot segment (path traversal).
 *  Input: the value of the encoded @Path parameter "ping" of GET /foo/bar/{ping}/.
 *  Seed (rule S1): "po%20ng" (RequestFactoryTest#getWithEncodedPathParam).
 *  Oracle: SWAT sink check url at okhttp3/HttpUrl.resolve(String) in RequestBuilder.get (a canary segment
 *  right after a ".." segment of the relative reference).
 *  Package retrofit2: RequestBuilder and its methods are package-private. */
public class Drive76Sinks {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "po%20ng"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (IllegalArgumentException e) { /* rejected (the fixed version's path traversal check): no violation */ }
    }

    public static void drive(String input) {
        // As RequestFactoryTest#encodedPathParametersAndPathTraversal: @GET("/foo/bar/{ping}/") with
        // @Path(value = "ping", encoded = true), base URL http://example.com/.
        RequestBuilder rb = new RequestBuilder("GET", HttpUrl.get("http://example.com/"), "/foo/bar/{ping}/",
                null, null, false, false, false);
        rb.addPathParam("ping", input, true);
        rb.get().build();
    }
}
