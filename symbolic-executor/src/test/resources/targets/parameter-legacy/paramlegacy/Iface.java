package paramlegacy;

/**
 * Compiled with -source 7 -target 7 (class version 51), like xwork's OgnlTask and
 * commons-fileupload's ProgressListener (Vul4J 33 and 11): an interface parameter of the symbolic
 * method (check) and an interface field of a parameter's class (check2). Below version 52 an
 * interface method with code is a ClassFormatError, so SWAT must not add its lifting method there.
 */
public class Iface {
  public interface Listener {
    void on(String s);
  }

  public static class Holder {
    Listener listener;
    int count;

    Holder(Listener listener) {
      this.listener = listener;
    }
  }

  public static void main(String[] args) {
    Listener listener = new Listener() {
      public void on(String s) {
        System.out.println("ON " + s.length());
      }
    };
    check("seed", listener);
    check2("seed", new Holder(listener));
  }

  static void check(String s, Listener l) {
    if (s.startsWith("x")) {
      System.out.println("HIT");
    }
    l.on(s);
    System.out.println("CHECK iface");
  }

  static void check2(String s, Holder h) {
    if (s.startsWith("x")) {
      System.out.println("HIT");
    }
    h.listener.on(s);
    System.out.println("CHECK holder " + h.count);
  }
}
