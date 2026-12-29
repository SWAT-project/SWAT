package paramtypes;

/**
 * Object parameters SWAT lifts field by field (UtilInstrumented.liftClass): a null parameter
 * (check), and a parameter with a null object field and an array field (check2). None of them may
 * stop the window.
 */
public class NullObj {
  public static class Inner {
    int v;
  }

  public static class Plain {
    int n;
    String name;
    Inner inner;
  }

  public static class WithArray {
    int n;
    int[] values;
  }

  public static void main(String[] args) {
    check("seed", null);
    Plain p = new Plain();
    p.n = 3;
    p.name = "p";
    WithArray w = new WithArray();
    w.n = 4;
    w.values = new int[] {1, 2};
    check2("seed", p, w);
  }

  static void check(String s, Plain p) {
    if (s.startsWith("x")) {
      System.out.println("HIT");
    }
    System.out.println("CHECK null " + (p == null));
  }

  static void check2(String s, Plain p, WithArray w) {
    if (p.n > 10) {
      System.out.println("HIT");
    }
    System.out.println("CHECK fields " + p.n + " " + (p.inner == null) + " " + w.n + " " + w.values.length);
  }
}
