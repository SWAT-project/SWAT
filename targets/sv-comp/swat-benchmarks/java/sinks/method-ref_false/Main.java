import java.io.File;
import java.util.Optional;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A constructor reference to the sink: no call instruction in the program (bug S4). */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    if (s.length() > 1) {
      Optional<File> f = Optional.of("/srv/" + s).map(File::new);
      System.out.println(f.isPresent());
    }
  }
}
