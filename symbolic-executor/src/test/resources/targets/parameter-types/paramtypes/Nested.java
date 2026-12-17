package paramtypes;

/**
 * Windows entered from within a running window: overloads the pattern also matches (check) and
 * recursion (getValid, like Vul4J 24's XSSAPIImpl.getValidXML). The inner window is a plain call:
 * its parameters keep the outer window's values, so the inner branches are over the outer inputs.
 */
public class Nested {
  public static void main(String[] args) {
    check(3);
    check("seed");
    System.out.println("CHECK valid " + getValid(null, "seed"));
  }

  static void check(int x) {
    check(x, 0);
    if (x == 7) {
      System.out.println("HIT");
    }
    System.out.println("CHECK int " + x);
  }

  static void check(int x, int d) {
    if (x > 100 + d) {
      System.out.println("BIG");
    }
  }

  static void check(String s) {
    check(s, "");
    System.out.println("CHECK string " + s);
  }

  static void check(String s, String t) {
    if (s.equals(t)) {
      System.out.println("SAME");
    }
  }

  static String getValid(String a, String b) {
    if (a == null) {
      return getValid(b, "");
    }
    if (a.startsWith("x")) {
      return "X";
    }
    return a;
  }
}
