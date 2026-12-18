import org.sosy_lab.sv_benchmarks.Verifier;

/** The listed sink called through a subclass that inherits it: not checked, so never SAFE. */
public class Main {
  public static void main(String[] args) {
    String user = Verifier.nondetString();
    int rows = new AuditDb().query("SELECT * FROM users WHERE name = '" + user + "'");
    System.out.println(rows);
  }
}
