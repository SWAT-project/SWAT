package org.springframework.security.oauth2.provider.endpoint;

import java.io.IOException;
import java.util.Collections;
import javax.servlet.ServletException;

import org.springframework.expression.ExpressionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** VUL4J-75 (CVE-2016-4977, CWE-19): the whitelabel SpelView resolves "${...}" placeholders recursively, so a
 *  model value containing "${expr}" is parsed and evaluated as SpEL (expression injection).
 *  Input: the value of the model attribute "hit" rendered by the template "${hit}".
 *  Seed (rule S1): "Ouch" (SpelViewTests#sunnyDay). Oracle: SWAT sink check el at
 *  org/springframework/expression/spel/standard/SpelExpressionParser.parseExpression in SpelView's PlaceholderResolver.
 *  SpelView is package-private, hence the driver's package. */
public class Drive75 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "Ouch"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (ExpressionException e) { /* rejected: SpEL parse or evaluation error */ }
        catch (ServletException e) { /* rejected by the view */ }
        catch (IOException e) { /* rejected by the view */ }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    public static void drive(String value) throws Exception {
        SpelView view = new SpelView("${hit}");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        view.render(Collections.singletonMap("hit", value), request, response);
    }
}
