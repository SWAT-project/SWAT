import org.apache.commons.lang3.math.*;
import org.apache.commons.lang3.text.translate.*;
public class Check {
    static Object run(boolean b, String s) { try { return b ? NumberUtilsBuggy.createNumber(s) : NumberUtils.createNumber(s); } catch (RuntimeException e) { return e.getClass(); } }
    static String fr(boolean b, int n, int d) { try { if (b) { FractionBuggy f = FractionBuggy.getReducedFraction(n, d); return f.getNumerator()+"/"+f.getDenominator(); } Fraction f = Fraction.getReducedFraction(n, d); return f.getNumerator()+"/"+f.getDenominator(); } catch (ArithmeticException e) { return "AE"; } }
    static String un(boolean b, String s) { try { return b ? new NumericEntityUnescaperBuggy().translate(s) : new NumericEntityUnescaper().translate(s); } catch (RuntimeException e) { return e.toString(); } }
    public static void main(String[] a) {
        for (String s : new String[]{"#80000000", "0x80000000", "0x000000001", "1"}) System.out.println("lang1 " + s + ": " + run(false, s) + " vs " + run(true, s));
        System.out.println("lang22: " + fr(false, Integer.MIN_VALUE, 2) + " vs " + fr(true, Integer.MIN_VALUE, 2));
        for (String s : new String[]{"&#", "&#1", "&#12;", "&#1114112;", "&#x10FFFF", "&#999999"}) System.out.println("unesc " + s + ": fixed=" + un(false, s) .replace("\n","") + " buggy=" + un(true, s));
    }
}
