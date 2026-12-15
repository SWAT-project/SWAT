public class Show { public static void main(String[] a){ String o=com.google.json.JsonSanitizer.sanitize(a[0],10); System.out.println(o+" -> "+com.google.json.JsonSanitizer.sanitize(o)); } }
