package org.owasp.esapi;

/** Identity: in the injection tests ESAPI only encodes output written after the sink. */
public class Encoder {
    public String encodeForHTML(String s) { return s; }
    public String encodeForHTMLAttribute(String s) { return s; }
    public String encodeForJavaScript(String s) { return s; }
    public String encodeForURL(String s) { return s; }
    public String decodeForHTML(String s) { return s; }
    public String decodeFromURL(String s) { return s; }
}
