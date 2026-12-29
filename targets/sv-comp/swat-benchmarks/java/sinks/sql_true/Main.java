import org.sosy_lab.sv_benchmarks.Verifier;

/** Quotes are doubled: the input stays inside its literal (SAFE or UNKNOWN). */
public class Main {
  public static void main(String[] args) {
    String user = Verifier.nondetString();
    if (user.length() > 5) {
      return;
    }
    int rows = new Db().query("SELECT * FROM users WHERE name = '" + user.replace("'", "''") + "'");
    System.out.println(rows);
  }
}
