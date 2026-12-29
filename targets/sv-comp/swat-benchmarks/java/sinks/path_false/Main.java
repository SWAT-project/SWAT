import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A file name from the input, appended to a directory: '../' leaves it (no assert in the program). */
public class Main {
  public static void main(String[] args) {
    String name = Verifier.nondetString();
    File f = new File("/srv/files/" + name);
    System.out.println(f.getName());
  }
}
