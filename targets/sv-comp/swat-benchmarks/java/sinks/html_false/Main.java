import java.io.PrintWriter;
import java.io.StringWriter;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A comment from the input, written into the page unescaped (stored XSS). */
public class Main {
  public static void main(String[] args) {
    String comment = Verifier.nondetString();
    StringWriter page = new StringWriter();
    PrintWriter out = new PrintWriter(page);
    out.print("<div class=\"comment\">" + comment + "</div>");
    out.flush();
    System.out.println(page.toString().length());
  }
}
