import java.io.IOException;
import java.io.PushbackReader;
import java.io.Reader;
import org.sosy_lab.sv_benchmarks.Verifier;

// CallbackAgentSpec: which callbacks from library code into application code the trace reports.
public class Main {
    static int input;

    static class Chars extends Reader {
        public int read() {
            if (input > 3) return 2;
            return 1;
        }

        public int read(char[] buf, int off, int len) {
            return -1;
        }

        public void close() {
        }
    }

    static class Item {
        public String toString() {
            if (input > 5) return "big";
            return "small";
        }
    }

    static class Job implements Runnable {
        public void run() {
            if (input > 7) input--;
        }
    }

    public static void main(String[] args) throws IOException {
        int a = Verifier.nondetInt();
        input = a;
        for (int i = 0; i < 3; i++) {
            new PushbackReader(new Chars()).read(); // DELEGATION
        }
        StringBuilder sb = new StringBuilder();
        sb.append((Object) new Item()); // UNKNOWN_SPACE
        Object o = new Item();
        System.out.println(o.toString().length());
        Runnable r = new Job();
        r.run();
        System.out.println(sb.length() + " " + input);
    }
}
