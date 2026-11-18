package org.uengine.hwlife.session;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.uengine.hwlife.iam.dto.RsaKyprResponse;
import org.uengine.hwlife.session.dto.SessionLoginRequest;
import org.uengine.hwlife.session.dto.SessionResponse;
import org.uengine.hwlife.session.dto.SessionTokenRequest;

/**
 * 세션 로그인(SSO·대체) / 유효성 / 연장 / 로그아웃 API.
 *
 * <pre>
 *   GET  /session/rsa-kypr  대체용 RSA (+ lognPssbYn 참고)
 *   GET  /session/sso       SSO TARGET (브라우저): Header → JWT → 302 #accessToken
 *   POST /session/login     서버가 lognPssbYn 조회 후 분기
 *                           "true" → 대체, null/false/그 외 → 일반(SSO)
 * </pre>
 */
@RequestMapping("/session")
public interface SessionService {

    /** 대체로그인용 RSA. {@code lognPssbYn} 은 UI 참고용(실제 분기는 {@code /login}). */
    @RequestMapping(value = "/rsa-kypr", method = RequestMethod.GET)
    RsaKyprResponse getRsaKypr() throws Exception;

    /**
     * SSO FCC TARGET. Header → JWT → 302 {@code #accessToken}.
     * (브라우저 네비게이션. API 분기는 {@code POST /session/login})
     */
    @RequestMapping(value = "/sso", method = {RequestMethod.GET, RequestMethod.POST})
    ResponseEntity<Void> handshakeSso(
            @RequestParam(value = "redirect_url", required = false) String redirectUrl,
            @RequestParam(value = "idleTimeoutMinutes", required = false) Integer idleTimeoutMinutes)
            throws Exception;

    /**
     * 서버에서 {@code lognPssbYn} 확인 후 처리.
     * {@code "true"} → 대체로그인, {@code null}/{@code "false"}/그 외 → 일반(SSO) Header 로그인.
     */
    @RequestMapping(value = "/login", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8")
    SessionResponse login(@RequestBody(required = false) SessionLoginRequest request) throws Exception;

    @RequestMapping(value = "/logout", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8")
    SessionResponse logout(@RequestBody SessionTokenRequest request) throws Exception;

    @RequestMapping(value = "/check", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8")
    SessionResponse check(@RequestBody SessionTokenRequest request) throws Exception;

    @RequestMapping(value = "/extend", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8")
    SessionResponse extend(@RequestBody SessionTokenRequest request) throws Exception;

    @RequestMapping(value = "/me", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8")
    SessionResponse me(@RequestBody SessionTokenRequest request) throws Exception;
}
