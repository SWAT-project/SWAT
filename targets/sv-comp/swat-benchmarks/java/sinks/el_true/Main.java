import ognl.Ognl;
import org.sosy_lab.sv_benchmarks.Verifier;

/** The input only chooses between constant expressions. */
public class Main {
  public static void main(String[] args) {
    String sort = Verifier.nondetString();
    String expr = sort.startsWith("n") ? "user.name" : "user.id";
    Object tree = Ognl.parseExpression(expr);
    System.out.println(tree != null);
  }
}
