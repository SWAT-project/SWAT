package lib;

import java.io.File;

/** In a jar on the classpath: rewritten at load time, never prepared; the extractor sees the raw call. */
public class Storage {
  public static String open(String name) {
    if (name.length() > 4) {
      return new File("/srv/" + name).getName();
    }
    return "short";
  }
}
