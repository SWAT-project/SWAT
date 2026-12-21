import java.net.MalformedURLException;
import java.net.URL;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A ticket from the input, put into a validation URL unencoded: '&' adds a parameter of its own. */
public class Main {
  public static void main(String[] args) throws MalformedURLException {
    String ticket = Verifier.nondetString();
    URL u = new URL("https://cas.example.org/validate?ticket=" + ticket + "&service=app");
    System.out.println(u.getQuery());
  }
}
