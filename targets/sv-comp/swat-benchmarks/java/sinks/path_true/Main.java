import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** Only names from a fixed set reach the sink. */
public class Main {
  public static void main(String[] args) {
    String name = Verifier.nondetString();
    String file;
    if (name.equals("a.txt")) {
      file = "a.txt";
    } else if (name.equals("../b.txt")) {
      file = "b.txt";
    } else {
      return;
    }
    File f = new File("/srv/files/" + file);
    System.out.println(f.getName());
  }
}
