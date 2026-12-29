package ognl;

/** A stand-in for OGNL's facade (the sink list matches the call, not the class's code). */
public final class Ognl {
  private Ognl() {}

  public static Object parseExpression(String expression) {
    return expression.trim();
  }
}
