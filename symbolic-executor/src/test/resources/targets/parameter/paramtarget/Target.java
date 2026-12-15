package paramtarget;

/**
 * Target for the agent test of PARAMETER mode: check is the symbolic method, and main calls it
 * once with fixed values, which the explorer's assignments (-Dswat.assignment.*) replace.
 */
public class Target {
  public static void main(String[] args) {
    check(7, "seed", 'a');
  }

  static void check(int i, String s, char c) {
    StringBuilder codes = new StringBuilder();
    for (int k = 0; k < s.length(); k++) {
      codes.append(' ').append((int) s.charAt(k));
    }
    System.out.println("CHECK " + i + " " + (int) c + " :" + codes);
  }
}
