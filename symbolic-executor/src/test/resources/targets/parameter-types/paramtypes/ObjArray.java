package paramtypes;

/**
 * Array parameters other than String[] and the 1-D primitive arrays: a project T[] (varargs, like
 * Vul4J 1's Feature... and 48/49's Verifier...) and a 2-D array stay concrete; the other
 * parameters of the window are still lifted. check3: a 1-D primitive array is lifted as before.
 */
public class ObjArray {
  public static class Opt {
    int level = 2;
  }

  public static void main(String[] args) {
    check("seed", new Opt());
    check2("seed", new int[1][1]);
    check3(new int[] {1, 2});
  }

  static void check(String s, Opt... opts) {
    if (s.startsWith("x")) {
      System.out.println("HIT");
    }
    System.out.println("CHECK opts " + opts.length + " " + opts[0].level);
  }

  static void check2(String s, int[][] m) {
    if (s.startsWith("x")) {
      System.out.println("HIT");
    }
    System.out.println("CHECK matrix " + m.length + " " + m[0][0]);
  }

  static void check3(int[] a) {
    if (a.length > 1 && a[1] == 5) {
      System.out.println("HIT");
    }
    System.out.println("CHECK ints " + a.length);
  }
}
