package org.uengine.hwlife.session.support;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.uengine.hwlife.session.config.SessionProperties;

/**
 * SSO 신원 추출.
 * <p>
 * 인증 성공 후 TARGET({@code /session/sso}) 요청에 Proxy/SM이
 * {@code SM_USER}, {@code SM_SERVERSESSIONID} Header를 1회 주입한다.
 * 핸드셰이크는 Header만 신뢰한다.
 */
@Component
public class SsoUserResolver {

    private final SessionProperties properties;

    public SsoUserResolver(SessionProperties properties) {
        this.properties = properties;
    }

    /** SSO TARGET용: {@code SM_USER} Header. */
    public String resolveUserIdFromHeader(HttpServletRequest request) {
        return header(request, properties.getSso().getUserHeader());
    }

    /** SSO TARGET용: {@code SM_SERVERSESSIONID} Header. */
    public String resolveSmServerSessionIdFromHeader(HttpServletRequest request) {
        return header(request, properties.getSso().getSessionIdHeader());
    }

    /**
     * 증거 검사 등: Header → parameter → cookie.
     * (핸드셰이크 이후 API에는 Header 재주입이 없을 수 있음)
     */
    public String resolveUserId(HttpServletRequest request) {
        return resolveValue(request, properties.getSso().getUserHeader());
    }

    public String resolveSmServerSessionId(HttpServletRequest request) {
        return resolveValue(request, properties.getSso().getSessionIdHeader());
    }

    private static String header(HttpServletRequest request, String name) {
        if (request == null || name == null) {
            return null;
        }
        return trimToNull(request.getHeader(name));
    }

    private static String resolveValue(HttpServletRequest request, String name) {
        String fromHeader = header(request, name);
        if (fromHeader != null) {
            return fromHeader;
        }
        if (request == null || name == null) {
            return null;
        }
        String fromParam = trimToNull(request.getParameter(name));
        if (fromParam != null) {
            return fromParam;
        }
        return trimToNull(readCookie(request, name));
    }

    private static String readCookie(HttpServletRequest request, String name) {
        if (request.getCookies() == null || name == null) {
            return null;
        }
        for (Cookie cookie : request.getCookies()) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
