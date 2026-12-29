import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The sink is in a toString() that string concatenation (library code) calls back. */
public class Main {
  static class Item {
    final String name;

    Item(String name) {
      this.name = name;
    }

    @Override
    public String toString() {
      return new File("/srv/" + name).getName();
    }
  }

  public static void main(String[] args) {
    String s = Verifier.nondetString();
    Item item = new Item(s);
    if (s.length() > 2) {
      System.out.println("item " + item);
    }
  }
}
