import org.sosy_lab.sv_benchmarks.Verifier;

/** The script is chosen from constants: no input reaches it. The builder is never started. */
public class Main {
  public static void main(String[] args) {
    String s = Verifier.nondetString();
    String script = s.startsWith("v") ? "echo verbose; ls -l | wc -l" : "ls | wc -l";
    ProcessBuilder pb = new ProcessBuilder("sh", "-c", script);
    System.out.println(pb.command().size());
  }
}
