package paramtypes;

/**
 * A constructor as the window (Vul4J 11: MultipartStream.&lt;init&gt;). The code before the
 * super call creates an object from a parameter; the superclass's constructor is instrumented and
 * gets symbolic arguments. The second window throws before the super call.
 */
public class Ctor extends CtorBase {
  final int n;

  public Ctor(String s, int n) {
    super(new StringBuilder(s).reverse().toString(), n);
    if (n > 3) {
      this.n = n;
    } else {
      this.n = 0;
    }
    if (label.startsWith("x")) {
      System.out.println("X");
    }
  }

  public static void main(String[] args) {
    Ctor c = new Ctor("ab", 5);
    System.out.println("CHECK ctor " + c.n + " " + c.label + " " + c.size);
    try {
      new Ctor(null, 1);
      System.out.println("CHECK no npe");
    } catch (NullPointerException e) {
      System.out.println("CHECK npe");
    }
  }
}

class CtorBase {
  final String label;
  final int size;

  CtorBase(String label, int size) {
    this.label = label;
    if (size > 10) {
      this.size = 10;
    } else {
      this.size = size;
    }
  }
}
