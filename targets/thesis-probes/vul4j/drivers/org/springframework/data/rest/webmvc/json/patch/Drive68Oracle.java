package org.springframework.data.rest.webmvc.json.patch;

import org.springframework.expression.ExpressionException;

import swatprobe.Oracle;

/** VUL4J-68 (CVE-2017-8046, CWE-20): a JSON Patch path is turned into a SpEL expression and evaluated
 *  without checking that it names a property of the target type, so a path can call methods.
 *  Input: the "path" of a replace operation. In the driver's package because perform is package-private.
 *  Seed (rule S1): "/description" (ReplaceOperationTests.replaceTextPropertyValue, without the list index).
 *  Attack (canary form of the CVE's /T(...).exec(...)/x): "/PWN()/description", SpEL PWN().description.
 *  Oracle: Oracle.gadget: the evaluation called Bean.PWN(), a method no property path names. */
public class Drive68Oracle {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "/description"); }
        catch (AssertionError e) { /* reported by the marker */ }
        catch (PatchException e) { /* rejected: path not a property of the type (the fix's check) */ }
        catch (ExpressionException e) { /* rejected: path not parseable or not evaluable as SpEL */ }
    }

    public static void drive(String path) {
        Bean target = new Bean();
        new ReplaceOperation(path, "bar").perform(target, Bean.class);
    }

    /** The patched entity: one String property, and a gadget method that no property path reaches. */
    public static class Bean {
        private String description = "A";
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public Object PWN() { Oracle.gadget("PWN()"); return null; }
    }
}
