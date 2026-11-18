package org.uengine.hwlife.session.support;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.uengine.hwlife.session.config.SessionProperties;
import org.uengine.hwlife.session.entity.UserSessionEntity;

/**
 * SSO 세션 증거로 서비스 세션 유효성을 판정한다.
 *
 * <p>Gateway 없음·Header는 {@code /session/sso} 1회만 주입되는 전제.
 * 이후 {@code check}/{@code extend}/업무 API는 토큰만 사용하므로,
 * SM Header/쿠키 부재만으로 세션을 종료하지 않는다.</p>
 *
 * <ul>
 *   <li>{@code SMSESSION=LOGGEDOFF} 이면 종료</li>
 *   <li>{@code SM_USER}가 있고 세션 사번과 다르면 종료</li>
 *   <li>그 외(증거 없음 포함) → 유효 (DB/JWT 기준)</li>
 * </ul>
 */
@Component
public class SsoSessionEvidenceChecker {

    private final SessionProperties properties;
    private final SsoUserResolver userResolver;

    public SsoSessionEvidenceChecker(SessionProperties properties, SsoUserResolver userResolver) {
        this.properties = properties;
        this.userResolver = userResolver;
    }

    /**
     * @return null 이면 유효, 아니면 종료 reason_code
     */
    public String invalidReason(UserSessionEntity session, HttpServletRequest request) {
        if (session == null || !UserSessionEntity.LOGIN_TYPE_SSO.equals(session.getLoginType())) {
            return null;
        }

        String cookieName = properties.getSso().getSessionCookie();
        String logoutValue = properties.getSso().getLogoutCookieValue();
        String smSession = readCookie(request, cookieName);

        if (smSession != null && logoutValue != null
                && logoutValue.equalsIgnoreCase(smSession.trim())) {
            return "SSO_SESSION_ENDED";
        }

        String smUser = userResolver.resolveUserId(request);
        if (smUser != null
                && session.getUserId() != null
                && !session.getUserId().equals(smUser)) {
            return "SSO_SESSION_ENDED";
        }

        return null;
    }

    private static String readCookie(HttpServletRequest request, String name) {
        if (request == null || name == null || request.getCookies() == null) {
            return null;
        }
        for (Cookie cookie : request.getCookies()) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
