import org.sosy_lab.sv_benchmarks.Verifier;

/** sh -c with the input appended unquoted: '; PWN' runs a command. The builder is never started. */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    ProcessBuilder pb = new ProcessBuilder("sh", "-c", "echo " + s);
    System.out.println(pb.command().size());
  }
}
