import java.io.PrintWriter;
import java.io.StringWriter;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The input only chooses between constant snippets, one of them with a script: no input in the page. */
public class Main {
  public static void main(String[] args) {
    String theme = Verifier.nondetString();
    String snippet = theme.equals("dark") ? "<script>setTheme('dark')</script>" : "<p>light</p>";
    StringWriter page = new StringWriter();
    PrintWriter out = new PrintWriter(page);
    out.print(snippet);
    out.flush();
    System.out.println(page.toString().length());
  }
}
