// Expected verdict: SAFE. the assert needs x > 1000 && x < 1001 for an int x: unsatisfiable.
// Paired VIOLATION inputs (must not fail here): int:1001 int:7
import org.sosy_lab.sv_benchmarks.Verifier;
// Res.getBundle names Main$Res but runs ResourceBundle.getBundle, which loads the class named by
// a computed string and creates it: the analysis must check the code that runs, not the class
// the call names, and give up (open). Res is never created by the program itself.
public class Main {
    static int input;

    public static class Res extends java.util.ListResourceBundle {
        protected Object[][] getContents() {
            if (input > 1000 && input < 1001) assert false;
            return new Object[][] {{"k", "v"}};
        }
    }

    public static void main(String[] args) {
        int a = Verifier.nondetInt();
        int b = Verifier.nondetInt();
        input = a;
        if (b == 7) {
            String n = new StringBuilder("Main").append('$').append("Res").toString();
            Res r = (Res) Res.getBundle(n);
            r.getString("k");
        }
        if (a > 3) a--;
    }
}
