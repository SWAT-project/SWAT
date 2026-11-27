import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * Target of LoopSummaryAgentSpec: counting loops whose merged values leave their method. mode 0:
 * a merged comparison is returned and assumed (assume(false) for val < 3 ends the run before the
 * executor, one instruction behind, has visited the call); mode 1: the closed form is returned
 * and only compared; mode 2: it is returned and printed; mode 3: the merged comparison is returned
 * and only branched on; mode 4: the closed form is the length of a stream read, which the executor
 * ignores.
 */
public class Main {
    static int count(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x;
    }

    static boolean big(int b) {
        int x = 0;
        for (int i = 0; i < b; i++) {
            x += 4;
        }
        return x > 8;
    }

    public static void main(String[] args) {
        int mode = Verifier.nondetInt();
        int val = Verifier.nondetInt();
        if (mode == 0) {
            Verifier.assume(big(val));
        } else if (mode == 1) {
            if (count(val) == 12) {
                System.out.println("twelve");
            }
        } else if (mode == 2) {
            System.out.println(count(val));
        } else if (mode == 3) {
            if (big(val)) {
                System.out.println("big");
            }
        } else {
            java.io.InputStream in = new java.io.ByteArrayInputStream(new byte[64]);
            try {
                System.out.println(in.read(new byte[64], 0, count(val)));
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        }
    }
}
