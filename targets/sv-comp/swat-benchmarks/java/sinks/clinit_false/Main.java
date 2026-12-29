import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The sink is in a static initializer, run after an input branch (bug S1 in RESULTS.md). */
public class Main {
  static String input;

  static class Store {
    static final File DIR = new File("/srv/" + Main.input);

    static void touch() {
    }
  }

  public static void main(String[] args) {
    input = Verifier.nondetString();
    if (input.length() > 3) {
      Store.touch();
    }
  }
}
