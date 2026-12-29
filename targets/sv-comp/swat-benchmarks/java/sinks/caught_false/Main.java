import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The program catches every Throwable around the sink: the oracle's line still counts. */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    try {
      System.out.println(new File("/srv/" + s).getName());
    } catch (Throwable t) {
      System.out.println("error");
    }
  }
}
