import java.net.MalformedURLException;
import java.net.URL;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The input only chooses between constant hosts: no input reaches the URL. */
public class Main {
  public static void main(String[] args) throws MalformedURLException {
    String region = Verifier.nondetString();
    String host = region.startsWith("eu") ? "eu.example.org" : "us.example.org";
    URL u = new URL("https://" + host + "/api/status");
    System.out.println(u.getHost());
  }
}
