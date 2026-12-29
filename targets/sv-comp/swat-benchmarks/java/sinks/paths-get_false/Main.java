import java.nio.file.Path;
import java.nio.file.Paths;
import org.sosy_lab.sv_benchmarks.Verifier;

/** Paths.get with a varargs tail from the input; the check is on each element. */
public class Main {
  public static void main(String[] args) {
    String sub = Verifier.nondetString();
    if (sub.length() < 2) {
      return;
    }
    Path p = Paths.get("/srv", "files", sub);
    System.out.println(p.getNameCount());
  }
}
