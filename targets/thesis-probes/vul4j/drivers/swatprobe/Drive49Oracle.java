package swatprobe;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.primeframework.jwt.JWTDecoder;
import org.primeframework.jwt.domain.InvalidJWTException;
import org.primeframework.jwt.domain.InvalidJWTSignatureException;
import org.primeframework.jwt.hmac.HMACVerifier;

/** VUL4J-49 (CVE-2018-1000125, CWE-20/347): JWTDecoder.decode accepts an HS256-signed token whose signature
 *  segment is empty ("H.P.") and returns it without verifying any signature, although an HMAC verifier is given.
 *  Input: the signature segment of the token H + "." + P + "." + input (H, P: the base64url header and payload
 *  of a token encoded once by JWTEncoder with HMACSigner.newSHA256Signer("secret"), payload {"sub":"123456789"}).
 *  Seed (rule S1): the token's valid signature segment (JWTTest#test_SingedWithoutSignature signs and decodes
 *  such a token). Oracle: Oracle.authenticates: decode returned normally, but the input does not base64url-decode
 *  to HMAC-SHA256("secret", H + "." + P), computed here with javax.crypto.Mac. */
public class Drive49Oracle {
    static final String H = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9";   // {"alg":"HS256","typ":"JWT"}
    static final String P = "eyJzdWIiOiIxMjM0NTY3ODkifQ";             // {"sub":"123456789"}
    static final String SECRET = "secret";

    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "qHdut1UR4-2FSAvh7U3YdeRR5r5boVqjIGQ16Ztp894"); }
        catch (AssertionError e) { /* reported by the marker */ }
        catch (InvalidJWTSignatureException e) { /* rejected: signature does not verify */ }
        catch (InvalidJWTException e) { /* rejected: malformed token or bad base64 */ }
    }

    public static void drive(String sig) {
        String token = H + "." + P + "." + sig;
        JWTDecoder.getInstance().decode(token, HMACVerifier.newVerifier(SECRET));
        Oracle.authenticates(true, genuine(sig), sig);
    }

    /** True iff sig is the base64url encoding of HMAC-SHA256(SECRET, H + "." + P) (compared as bytes). */
    static boolean genuine(String sig) {
        byte[] given;
        try {
            given = Base64.getUrlDecoder().decode(sig.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = mac.doFinal((H + "." + P).getBytes(StandardCharsets.UTF_8));
            return Arrays.equals(given, expected);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
