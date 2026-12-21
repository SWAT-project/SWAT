import javax.servlet.http.Cookie;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A language from the input, stored in a cookie: a line break starts a header of its own. */
public class Main {
  public static void main(String[] args) {
    String lang = Verifier.nondetString();
    Cookie c = new Cookie("lang", lang);
    System.out.println(c.getName());
  }
}
