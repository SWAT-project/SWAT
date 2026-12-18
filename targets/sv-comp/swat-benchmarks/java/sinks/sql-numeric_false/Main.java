import org.sosy_lab.sv_benchmarks.Verifier;

/** An id spliced without quotes after a check that it does not start with a quote. */
public class Main {
  public static void main(String[] args) {
    String id = Verifier.nondetString();
    if (id.startsWith("'")) {
      return;
    }
    int rows = new Db().query("SELECT * FROM users WHERE id = " + id);
    System.out.println(rows);
  }
}
