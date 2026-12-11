package me.ghui.v2er.network.bean;

import org.junit.Test;

import java.util.Map;

import me.ghui.v2er.network.APIService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class LoginParamTest {

    @Test
    public void parsesDesktopEnglishFormAndVisibleProblem() {
        String html = "<html><body>"
                + "<div id=\"problem\" class=\"problem topic_content markdown_body\" "
                + "style=\"display: none;\"></div>"
                + "<div class=\"problem\">Please fix following problems and submit again:"
                + "<ul><li>请输入密码</li></ul></div>"
                + "<form method=\"post\" action=\"/signin\">"
                + "<input type=\"text\" class=\"sl\" name=\"userField\" "
                + "autofocus=\"autofocus\" placeholder=\"Username or Email\">"
                + "<input type=\"hidden\" value=\"12345\" name=\"once\">"
                + "<input type=\"password\" class=\"sl\" name=\"pwdField\">"
                + "<input type=\"text\" class=\"sl\" name=\"codeField\" "
                + "placeholder=\"Enter the code above\">"
                + "</form></body></html>";

        LoginParam param = APIService.fruit().fromHtml(html, LoginParam.class);

        assertNotNull(param);
        assertTrue(param.isValid());
        assertEquals("userField", param.getNameParam());
        assertEquals("pwdField", param.getPswParam());
        assertEquals("codeField", param.getCaptchaParam());
        assertEquals("12345", param.getOnce());
        assertTrue(param.needCaptcha());
        assertTrue(param.getProblem().contains("请输入密码"));
    }

    @Test
    public void parsesMobileChineseForm() {
        String html = "<html><body>"
                + "<div id=\"problem\" class=\"problem topic_content markdown_body\" "
                + "style=\"display: none;\"></div>"
                + "<form method=\"post\" action=\"/signin\">"
                + "<input type=\"text\" class=\"sl\" name=\"userField\">"
                + "<input type=\"hidden\" value=\"67890\" name=\"once\">"
                + "<input type=\"password\" class=\"sl\" name=\"pwdField\">"
                + "<input type=\"text\" class=\"sl\" name=\"codeField\" "
                + "placeholder=\"请输入上图中的验证码\">"
                + "</form></body></html>";

        LoginParam param = APIService.fruit().fromHtml(html, LoginParam.class);

        assertNotNull(param);
        assertTrue(param.isValid());
        assertEquals("userField", param.getNameParam());
        assertEquals("codeField", param.getCaptchaParam());
        assertTrue(param.needCaptcha());
    }

    @Test
    public void omitsNullCaptchaFieldFromFormMap() {
        String html = "<html><body>"
                + "<form method=\"post\" action=\"/signin\">"
                + "<input type=\"text\" class=\"sl\" name=\"userField\">"
                + "<input type=\"hidden\" value=\"12345\" name=\"once\">"
                + "<input type=\"password\" class=\"sl\" name=\"pwdField\">"
                + "</form></body></html>";

        LoginParam param = APIService.fruit().fromHtml(html, LoginParam.class);

        assertNotNull(param);
        assertFalse(param.needCaptcha());
        Map<String, String> form = param.toMap("alice", "secret", "");
        assertFalse(form.containsKey(null));
        assertEquals(4, form.size());
        assertEquals("alice", form.get("userField"));
        assertEquals("secret", form.get("pwdField"));
        assertEquals("12345", form.get("once"));
        assertEquals("/mission/daily", form.get("next"));
    }
}
