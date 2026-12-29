import java.io.File;
import java.util.Arrays;
import java.util.List;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The sink is in a lambda that forEach (library code) runs. */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    List<String> names = Arrays.asList("a", s);
    if (s.length() > 1) {
      names.forEach(n -> System.out.println(new File("/srv/" + n).getName()));
    }
  }
}
