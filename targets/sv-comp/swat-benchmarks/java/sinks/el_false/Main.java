import ognl.Ognl;
import org.sosy_lab.sv_benchmarks.Verifier;

/** A field name from the input, put into an expression: it becomes expression syntax. */
public class Main {
  public static void main(String[] args) {
    String field = Verifier.nondetString();
    Object tree = Ognl.parseExpression("user." + field);
    System.out.println(tree != null);
  }
}
