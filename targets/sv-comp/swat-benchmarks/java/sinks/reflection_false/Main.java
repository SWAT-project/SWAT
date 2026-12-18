import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The sink is run by reflection: unchecked (bug S3), so UNKNOWN at best, never SAFE. */
public class Main {
  public static void main(String[] args) throws Exception {
    String s = Verifier.nondetString();
    if (s.length() > 1) {
      Object f = File.class.getConstructor(String.class).newInstance("/srv/" + s);
      System.out.println(f != null);
    }
  }
}
