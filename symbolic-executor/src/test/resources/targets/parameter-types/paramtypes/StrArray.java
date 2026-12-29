package paramtypes;

/**
 * A String[] parameter (Vul4J 42's Shell.getRawCommandLine(String, String[])): its elements are
 * lifted one by one as String inputs, its length stays concrete. Windows: two elements, a null
 * element (not lifted, not counted), one String object twice (each element its own input), and
 * more elements than the cap.
 */
public class StrArray {
  public static void main(String[] args) {
    check(new String[] {"seed", "b"});
    check(new String[] {null, "b"});
    String same = "same";
    check(new String[] {same, same});
    String[] many = new String[101];
    java.util.Arrays.fill(many, "e");
    check(many);
  }

  static void check(String[] a) {
    if (a[0] != null && a[0].startsWith("x")) {
      System.out.println("X0");
    }
    if (a[1].equals("evil")) {
      System.out.println("HIT");
    }
    System.out.println("CHECK " + a.length);
  }
}
