import org.sosy_lab.sv_benchmarks.Verifier;

/** The input is single-quoted with quotes escaped: no command can be injected (SAFE or UNKNOWN). */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    if (s.length() > 6) {
      return;
    }
    String quoted = "'" + s.replace("'", "'\\''") + "'";
    ProcessBuilder pb = new ProcessBuilder("sh", "-c", "echo " + quoted);
    System.out.println(pb.command().size());
  }
}
