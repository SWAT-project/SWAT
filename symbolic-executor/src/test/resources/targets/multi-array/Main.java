import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * Array allocations the executor did not model (Vul4J 13: new float[3][wd * ht] in commons-imaging
 * RgbeInfo). The first input selects the case, the second is a dimension:
 * 1: new float[2][n], NegativeArraySizeException for n < 0 (the shadow was built anyway, and
 *    new float[-1] failed inside SWAT);
 * 2: new float[n][3], the same for the outer dimension;
 * 3: new float[2][3][] (fewer dimensions than the type: the leaves are null);
 * 4: new Object[2][n] (object leaves other than String);
 * 5: new Object[n] (ANEWARRAY with a negative size);
 * 6: new float[3][160000], the shape of Vul4J 13: each element was stored into the array's
 *    formula one by one (minutes, and a constraint as long), now a constant array;
 * 0: new float[2][n] as a baseline that SWAT always tracked.
 * After the allocation the target branches on the dimension and on an element, so the trace
 * shows whether the array is still tracked.
 */
public class Main {
    public static void main(String[] args) {
        int which = Verifier.nondetInt();
        int n = Verifier.nondetInt();
        try {
            if (which == 0 || which == 1) {
                float[][] a = new float[2][n];
                a[1][n - 1] = n;
                if (a[1][n - 1] > 2) {
                    System.out.println("float large");
                }
                System.out.println("float " + a.length + " " + a[0].length);
            } else if (which == 2) {
                float[][] a = new float[n][3];
                a[n - 1][2] = n;
                System.out.println("outer " + a.length + " " + a[n - 1][2]);
            } else if (which == 3) {
                float[][][] a = new float[2][n][];
                System.out.println("partial " + a.length + " " + a[1].length + " " + (a[1][0] == null));
                a[1][0] = new float[] {n};
                if (a[1][0][0] > 2) {
                    System.out.println("partial large");
                }
            } else if (which == 4) {
                Object[][] a = new Object[2][n];
                a[1][0] = "x" + n;
                System.out.println("objects " + a.length + " " + a[1].length + " " + a[1][0] + " " + a[0][0]);
            } else if (which == 6) {
                long start = System.nanoTime();
                float[][] a = new float[3][160000];
                long millis = (System.nanoTime() - start) / 1000000;
                a[2][n] = n;
                if (a[2][n] > 2) {
                    System.out.println("big large");
                }
                System.out.println("big " + a[2].length + " allocated in ms " + millis);
            } else if (which == 5) {
                Object[] a = new Object[n];
                System.out.println("anewarray " + a.length);
            }
        } catch (NegativeArraySizeException e) {
            System.out.println("negative " + e.getMessage());
        }
        if (n > 7) {
            System.out.println("bigger");
        }
        System.out.println("done");
    }
}
