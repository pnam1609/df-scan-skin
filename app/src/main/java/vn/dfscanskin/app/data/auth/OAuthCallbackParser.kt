package vn.dfscanskin.app.data.auth

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object OAuthCallbackParser {
    fun parse(requestTarget: String, expectedRedirect: URI): OAuthCallback {
        val callback = try { URI.create(requestTarget) } catch (_: Exception) { throw AuthorizationFailure.InvalidCallback }
        if (callback.isAbsolute || callback.rawAuthority != null || callback.rawUserInfo != null || callback.rawFragment != null ||
            callback.rawPath != expectedRedirect.path || expectedRedirect.scheme != "http" || expectedRedirect.host != "127.0.0.1" ||
            expectedRedirect.userInfo != null || expectedRedirect.fragment != null) {
            throw AuthorizationFailure.InvalidCallback
        }
        val values = callback.rawQuery.orEmpty().split('&').filter(String::isNotEmpty).groupBy(
            { decode(it.substringBefore('=')) }, { decode(it.substringAfter('=', "")) },
        )
        if (values.any { it.value.size != 1 }) throw AuthorizationFailure.InvalidCallback
        fun one(name: String) = values[name]?.singleOrNull()
        return OAuthCallback(one("state"), one("code"), one("client_id"), one("error"))
    }

    private fun decode(value: String): String = URLDecoder.decode(value, StandardCharsets.UTF_8.name())
}
