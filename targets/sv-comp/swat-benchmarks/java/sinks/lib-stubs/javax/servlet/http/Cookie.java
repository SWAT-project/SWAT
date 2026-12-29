package javax.servlet.http;

/** A stand-in for the servlet API's Cookie (the sink list matches the call, not the class's code). */
public class Cookie {
  private final String name;
  private String value;

  public Cookie(String name, String value) {
    this.name = name;
    this.value = value;
  }

  public void setValue(String value) {
    this.value = value;
  }

  public String getName() {
    return name;
  }

  public String getValue() {
    return value;
  }
}
