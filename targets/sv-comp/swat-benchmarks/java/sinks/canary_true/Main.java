import org.sosy_lab.sv_benchmarks.Verifier;

/** Input with the canary is rejected. */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    if (s.contains("PWN")) {
      return;
    }
    Mock.run("job " + s);
  }
}
