package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.UserSession
import org.jsoup.Jsoup

object AuthParser {

    fun parseLoginParam(html: String): LoginParam {
        val doc = Jsoup.parse(html)
        val nameParam = doc.selectFirst("input.sl[type=text]")?.attr("name")?.trim().orEmpty()
        val pswParam = doc.selectFirst("input[type=password]")?.attr("name")?.trim().orEmpty()
        val once = doc.selectFirst("input[name=once]")?.attr("value")?.trim().orEmpty()
        val captchaParam = doc.selectFirst("input.sl[type=text][placeholder]:not([autofocus])")
            ?.attr("name")
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != nameParam }
        val problemHtml = doc.selectFirst("div.problem:not(#problem)")?.html()?.trim()
            ?.takeIf { it.isNotEmpty() }

        return LoginParam(
            usernameField = nameParam,
            passwordField = pswParam,
            once = once,
            captchaField = captchaParam,
            problemHtml = problemHtml,
        )
    }

    /**
     * Parses the HTML response of `POST /signin` into one of 3 states:
     * - [AuthResult.TwoFactorRequired] when V2EX renders the `/2fa` form
     * - [AuthResult.Error] when V2EX re-renders `/signin` with a problem or login form
     * - [AuthResult.Success] when redirected to `/mission/daily` or home with a logged-in user
     */
    fun parseLoginResponse(html: String, finalUrl: String? = null): AuthResult {
        val doc = Jsoup.parse(html)

        // 1. Check for 2FA form
        val twoFactorForm = doc.selectFirst("form[action*=/2fa], form[method=post]")
        val twoFactorTitle = twoFactorForm?.selectFirst("tr:first-child")?.text()?.trim().orEmpty()
        val twoFactorOnce = twoFactorForm?.selectFirst("input[type=hidden][name=once], input[type=hidden]")
            ?.attr("value")?.trim().orEmpty()
        if ((finalUrl?.contains("/2fa") == true || twoFactorTitle.contains("两步验证") ||
                doc.selectFirst("form[action*=/2fa]") != null) && twoFactorOnce.isNotEmpty()
        ) {
            return AuthResult.TwoFactorRequired(once = twoFactorOnce, title = twoFactorTitle)
        }

        // 2. Check for login failure / re-rendered signin form
        val loginParam = parseLoginParam(html)
        val problemText = doc.selectFirst("div.problem:not(#problem)")?.text()?.trim().orEmpty()
        if (problemText.isNotEmpty()) {
            return AuthResult.Error(
                message = problemText,
                loginParam = loginParam.takeIf { it.isValid },
            )
        }
        if (loginParam.isValid && (finalUrl == null || finalUrl.contains("/signin"))) {
            return AuthResult.Error(
                message = "登录失败，请检查用户名、密码或验证码",
                loginParam = loginParam,
            )
        }

        // 3. Extract logged-in session if available (e.g. from /mission/daily or home header)
        val daily = UserParser.parseDailyCheckIn(html)
        val username = daily.username.ifEmpty {
            val topMemberLink = doc.selectFirst("div#Top a[href^=/member/], td a[href^=/member/]")?.attr("href")
            ParserUtils.extractUsernameFromMemberLink(topMemberLink)
        }
        val avatar = daily.avatar.ifEmpty {
            ParserUtils.normalizeAvatar(doc.selectFirst("img.avatar")?.attr("src"))
        }

        val session = if (username.isNotEmpty()) {
            UserSession(username = username, avatar = avatar, isLoggedIn = true)
        } else {
            null
        }
        return AuthResult.Success(session = session)
    }

    fun parseTwoFactorResponse(html: String): AuthResult {
        val doc = Jsoup.parse(html)
        val twoFactorForm = doc.selectFirst("form[action*=/2fa]")
        if (twoFactorForm != null && twoFactorForm.text().contains("两步验证")) {
            val problem = doc.selectFirst("div.problem")?.text()?.trim()
                ?.ifEmpty { "两步验证码无效，请重试" } ?: "两步验证码无效，请重试"
            return AuthResult.Error(message = problem)
        }
        val news = FeedParser.parseNewsPage(html)
        if (news.isTwoStepRequired) {
            return AuthResult.Error(message = "两步验证未通过，请重试")
        }
        val daily = UserParser.parseDailyCheckIn(html)
        val session = daily.username.takeIf { it.isNotEmpty() }?.let {
            UserSession(username = it, avatar = daily.avatar, isLoggedIn = true)
        }
        return AuthResult.Success(session = session)
    }
}
