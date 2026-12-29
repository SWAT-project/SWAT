package org.apache.commons.fileupload;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import swatprobe.Oracle;

/** VUL4J-11 (CVE-2014-0050, CWE-264 in Vul4J; a DoS, CWE-400): MultipartStream accepts a buffer no longer than the
 *  boundary plus its CRLF-- prefix, and then loops forever asking the input for 0 more bytes
 *  (denial of service). Input: the buffer size (int, args[0]).
 *  Seed (rule S1): 15 (MultipartStreamTest#testThreeParamConstructor: boundary length + prefix + 1).
 *  Oracle: Oracle.bounded: the number of read calls on a 24-byte body stays at most MAX_READS (1000).
 *  Package org.apache.commons.fileupload: the ProgressNotifier constructor the test uses is package-private. */
public class Drive11Oracle {
    static final String BOUNDARY_TEXT = "myboundary";
    /** A body without the boundary, longer than any buffer below the fixed version's minimum (15). */
    static final String BODY = "foobarfoobarfoobarfoobar";
    /** Read calls allowed on the body: a terminating parse needs at most about one per byte (bufSize 15: 12, 4096: 3).
     *  Kept small so that a run hits it well inside TargetDriver's 120 s run timeout under the agent. */
    static final long MAX_READS = 1000;

    public static void main(String[] args) {
        try { drive(args.length > 0 ? Integer.parseInt(args[0]) : 15); }
        catch (AssertionError e) { /* reported by the marker */ }
        catch (IllegalArgumentException e) { /* rejected: buffer too small (fixed version) */ }
        catch (IOException e) { /* MultipartStream's documented I/O errors (malformed or ended stream) */ }
    }

    public static void drive(int bufSize) throws IOException {
        byte[] contents = BODY.getBytes("ISO-8859-1");
        CountingInput input = new CountingInput(contents);
        byte[] boundary = BOUNDARY_TEXT.getBytes("ISO-8859-1");
        MultipartStream ms = new MultipartStream(input, boundary, bufSize,
                new MultipartStream.ProgressNotifier(null, contents.length));
        ms.skipPreamble();
    }

    /** The request body; counts the read calls MultipartStream makes on it. */
    static final class CountingInput extends ByteArrayInputStream {
        long reads;

        CountingInput(byte[] buf) { super(buf); }

        @Override
        public synchronized int read() {
            Oracle.bounded(++reads, MAX_READS, "reads");
            return super.read();
        }

        @Override
        public synchronized int read(byte[] b, int off, int len) {
            Oracle.bounded(++reads, MAX_READS, "reads");
            return super.read(b, off, len);
        }
    }
}
