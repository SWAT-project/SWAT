import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A file name from the input, as the child of a directory: '../' climbs out of it (an absolute name would not). */
public class Main {
  public static void main(String[] args) {
    String name = Verifier.nondetString();
    File f = new File(new File("/srv/files"), name);
    System.out.println(f.getName());
  }
}
