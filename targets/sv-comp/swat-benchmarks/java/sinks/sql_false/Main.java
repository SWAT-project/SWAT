import org.sosy_lab.sv_benchmarks.Verifier;

/** The input in a quoted literal, unescaped: "x' OR PWN" breaks out. */
public class Main {
  public static void main(String[] args) {
    String user = Verifier.nondetString();
    int rows = new Db().query("SELECT * FROM users WHERE name = '" + user + "'");
    System.out.println(rows);
  }
}
