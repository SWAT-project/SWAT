import org.sosy_lab.sv_benchmarks.Verifier;

/** A filter that removes the canary once: 'PPWNWN' gets through. */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    Mock.run("job " + s.replace("PWN", ""));
  }
}
