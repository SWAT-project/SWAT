import java.io.File;
import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * The program's own assert fails on one input; its only sink gets a constant. A violation of
 * valid-assert, not of no-injection (whose violations are the sink checks' alone).
 */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    assert !s.equals("boom");
    System.out.println(new File("/srv/data.txt").getName() + s.length());
  }
}
