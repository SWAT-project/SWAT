package com.opensymphony.xwork2.interceptor;

/** VUL4J-34 (CVE-2016-2162, CWE-79): I18nInterceptor turns the request_locale parameter into a Locale
 *  without checking it against the available locales, and the Locale is later rendered into pages.
 *  Input: the request_locale parameter value. In the library's package because getLocaleFromParam is protected.
 *  Seed (rule S1): "da_DK" (I18nInterceptorTest#testDenmarkLocale). Oracle: SWAT sink check html at
 *  java/io/PrintWriter.print, called by the driver as a page renders the locale (<html lang="...">). */
public class Drive34 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "da_DK"); }
        catch (AssertionError e) { /* reported by its line */ }
    }

    public static void drive(String input) {
        I18nInterceptor interceptor = new I18nInterceptor();
        java.util.Locale locale = interceptor.getLocaleFromParam(input);
        new java.io.PrintWriter(new java.io.StringWriter()).print("<html lang=\"" + locale + "\">");
    }
}
