package org.uengine.hwlife.session;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import org.uengine.hwlife.iam.ExternalIAMService;
import org.uengine.hwlife.iam.IAMIntegrationService;
import org.uengine.hwlife.iam.dto.RsaKyprResponse;
import org.uengine.hwlife.iam.dto.UserCtfnLognRequest;
import org.uengine.hwlife.iam.dto.UserCtfnLognResponse;
import org.uengine.hwlife.iam.dto.UserSearchRequest;
import org.uengine.hwlife.iam.dto.UserSearchResponse;
import org.uengine.hwlife.session.config.SessionProperties;
import org.uengine.hwlife.session.dto.SessionLoginRequest;
import org.uengine.hwlife.session.dto.SessionResponse;
import org.uengine.hwlife.session.dto.SessionTokenRequest;
import org.uengine.hwlife.session.dto.SessionUserInfo;
import org.uengine.hwlife.session.entity.UserSessionEntity;
import org.uengine.hwlife.session.repository.UserSessionRepository;
import org.uengine.hwlife.session.support.ClientIpResolver;
import org.uengine.hwlife.session.support.JwtSessionTokenService;
import org.uengine.hwlife.session.support.SessionIdlePolicy;
import org.uengine.hwlife.session.support.SsoSessionEvidenceChecker;
import org.uengine.hwlife.session.support.SsoUserResolver;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@CrossOrigin(origins = "*")
@Service
public class SessionServiceImpl implements SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionServiceImpl.class);

    private static final String ESB_OK = "01";
    private static final String ESB_FAIL = "00";

    private final UserSessionRepository sessionRepository;
    private final SessionIdlePolicy idlePolicy;
    private final ClientIpResolver clientIpResolver;
    private final SsoUserResolver ssoUserResolver;
    private final SsoSessionEvidenceChecker ssoEvidenceChecker;
    private final JwtSessionTokenService jwtSessionTokenService;
    private final SessionProperties sessionProperties;
    /** SSO 인증 후 화면 리다이렉트 base ({@code uengine.process.service.url}). */
    private final String baseUrl;
    private final IAMIntegrationService iamIntegrationService;
    private final ObjectMapper objectMapper;
    private final ExternalIAMService externalIamService = ExternalIAMService.getDefault();

    public SessionServiceImpl(
            UserSessionRepository sessionRepository,
            SessionIdlePolicy idlePolicy,
            ClientIpResolver clientIpResolver,
            SsoUserResolver ssoUserResolver,
            SsoSessionEvidenceChecker ssoEvidenceChecker,
            JwtSessionTokenService jwtSessionTokenService,
            SessionProperties sessionProperties,
            @Value("${uengine.process.service.url:}") String baseUrl,
            IAMIntegrationService iamIntegrationService,
            ObjectMapper objectMapper) {
        this.sessionRepository = sessionRepository;
        this.idlePolicy = idlePolicy;
        this.clientIpResolver = clientIpResolver;
        this.ssoUserResolver = ssoUserResolver;
        this.ssoEvidenceChecker = ssoEvidenceChecker;
        this.jwtSessionTokenService = jwtSessionTokenService;
        this.sessionProperties = sessionProperties;
        this.baseUrl = baseUrl;
        this.iamIntegrationService = iamIntegrationService;
        this.objectMapper = objectMapper;
    }

    @Override
    public RsaKyprResponse getRsaKypr() {
        return externalIamService.getRsaKypr();
    }

    /**
     * SSO TARGET(브라우저): Header → JWT → 302 #accessToken.
     */
    /**
     * SSO 인증 후 FCC TARGET 진입점.
     * SM이 Header(SM_USER, SM_SERVERSESSIONID) 주입한 뒤 이 API로 들어온다.
     */
    @Override
    @Transactional
    public ResponseEntity<Void> handshakeSso(
            @RequestParam(value = "redirect_url", required = false) String redirectUrl,
            @RequestParam(value = "idleTimeoutMinutes", required = false) Integer idleTimeoutMinutes) {

        HttpServletRequest http = currentRequest();
        try {
            SessionResponse issued = completeSsoLogin(http, idleTimeoutMinutes);
            return redirectSsoSuccess(
                    http, redirectUrl, issued.getAccessToken(),
                    Boolean.TRUE.equals(issued.getDisplacedExisting()));
        } catch (ResponseStatusException e) {
            String reason = e.getReason() != null ? e.getReason() : "SSO_FAILED";
            return redirectSsoFailure(http, reason, redirectUrl);
        }
    }

    /**
     * lognPssbYn === "true" → 대체, 그 외 → SSO. 결과는 JWT accessToken.
     */
    @Override
    @Transactional
    public SessionResponse login(@RequestBody(required = false) SessionLoginRequest request) {
        if (isAlternateLogin(externalIamService.getRsaKypr())) {
            return loginAlternate(request);
        }
        Integer idle = request != null ? request.getIdleTimeoutMinutes() : null;
        HttpServletRequest http = currentRequest();
        return completeSsoLogin(http, idle);
    }

    /** lognPssbYn === "true"만 대체. null/"false"/그 외는 SSO. */
    private static boolean isAlternateLogin(RsaKyprResponse rsa) {
        String yn = rsa != null ? trimToNull(rsa.getLognPssbYn()) : null;
        return "true".equalsIgnoreCase(yn);
    }

    /**
     * Header(SM_USER, SM_SERVERSESSIONID) → IAM → 세션 → JWT.
     * {@code /session/login}(JSON) · {@code /session/sso}(redirect) 공통.
     */
    private SessionResponse completeSsoLogin(HttpServletRequest http, Integer idleTimeoutMinutes) {
        String ip = clientIpResolver.resolve(http);
        String smSessionId = ssoUserResolver.resolveSmServerSessionIdFromHeader(http);
        String userId = ssoUserResolver.resolveUserIdFromHeader(http);

        if (smSessionId == null) {
            saveFail(UserSessionEntity.LOGIN_TYPE_SSO, userId, null, ip,
                    "SSO_SESSION_ID_MISSING", "SM_SERVERSESSIONID is missing");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SSO_SESSION_ID_MISSING");
        }
        if (userId == null) {
            saveFail(UserSessionEntity.LOGIN_TYPE_SSO, null, null, ip,
                    "SSO_USER_MISSING", "SM_USER is missing");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SSO_USER_MISSING");
        }

        UserSearchResponse iamUser = searchIamUser(userId);
        SessionUserInfo user = toSessionUser(userId, iamUser);
        CreatedSession created = createActiveSession(
                UserSessionEntity.LOGIN_TYPE_SSO, user, ip, idleTimeoutMinutes, iamUser);
        LastLogin prev = findPreviousSuccess(user.getEmnb(), created.session.getSessId());
        SessionResponse ok = issueLoginResponse(created.session, user, iamUser, prev, created.displaced);
        log.info("[session] SSO login ok sessId={} displaced={} iam={}",
                created.session.getSessId(), created.displaced, iamUser != null);
        return ok;
    }

    private SessionResponse loginAlternate(SessionLoginRequest request) {
        HttpServletRequest http = currentRequest();
        String ip = clientIpResolver.resolve(http);
        String emnb = request != null ? trimToNull(request.getEmnb()) : null;
        String pw = request != null ? trimToNull(request.getLognPswd()) : null;

        if (emnb == null || pw == null) {
            saveFail(UserSessionEntity.LOGIN_TYPE_ALTERNATE, emnb, null, ip,
                    "ALT_REQUEST_INVALID", "emnb/lognPswd required");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ALT_REQUEST_INVALID");
        }

        UserCtfnLognRequest ctfnReq = new UserCtfnLognRequest();
        ctfnReq.setEmnb(emnb);
        ctfnReq.setLognPswd(pw);

        UserCtfnLognResponse ctfn;
        try {
            ctfn = externalIamService.requestUserCtfnLogn(ctfnReq);
        } catch (Exception e) {
            log.error("[session] ESB ctfn-logn error emnb={}", emnb, e);
            saveFail(UserSessionEntity.LOGIN_TYPE_ALTERNATE, emnb, null, ip,
                    "ALT_ESB_ERROR", truncate(e.getMessage(), 255));
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "ALT_ESB_ERROR");
        }

        String code = ctfn != null ? trimToNull(ctfn.getRspnCodeVal()) : null;
        String uniqid = ctfn != null ? trimToNull(ctfn.getRspnMsgeUniqid()) : null;
        String msge = ctfn != null ? trimToNull(ctfn.getRspnMsgeCntn()) : null;
        // 스텁(빈 응답)은 개발 편의상 성공으로 간주. 실연동 시 01만 성공.
        boolean ok = code == null || ESB_OK.equals(code);
        if (!ok || ESB_FAIL.equals(code)) {
            String reasonCode = uniqid != null ? uniqid : "ALT_ESB_AUTH_FAIL";
            String reasonMsg = msge != null ? msge : "로그인 처리 중 에러 발생";
            saveFail(UserSessionEntity.LOGIN_TYPE_ALTERNATE, emnb, null, ip,
                    reasonCode, truncate(reasonMsg, 255));

            SessionResponse fail = new SessionResponse();
            fail.setLoginType(UserSessionEntity.LOGIN_TYPE_ALTERNATE);
            fail.setSessionStatus(UserSessionEntity.STATUS_FAIL);
            fail.setRspnCodeVal(code != null ? code : ESB_FAIL);
            fail.setRspnMsgeUniqid(uniqid);
            fail.setRspnMsgeCntn(reasonMsg);
            fail.setReasonCode(reasonCode);
            fail.setReasonMsg(reasonMsg);
            return fail;
        }

        SessionUserInfo user = fromCtfn(emnb, ctfn);
        UserSearchResponse iamUser = searchIamUser(emnb);
        mergeIamIntoUser(user, iamUser);
        CreatedSession created = createActiveSession(
                UserSessionEntity.LOGIN_TYPE_ALTERNATE,
                user,
                ip,
                request.getIdleTimeoutMinutes(),
                iamUser);
        LastLogin prev = findPreviousSuccess(user.getEmnb(), created.session.getSessId());
        SessionResponse okResp = issueLoginResponse(created.session, user, iamUser, prev, created.displaced);
        okResp.setRspnCodeVal(code != null ? code : ESB_OK);
        return okResp;
    }

    @Override
    @Transactional
    public SessionResponse logout(@RequestBody SessionTokenRequest request) {
        UserSessionEntity session = requireSession(request, false);
        if (UserSessionEntity.STATUS_ACTIVE.equals(session.getStatus())) {
            session.setStatus(UserSessionEntity.STATUS_LOGGED_OUT);
            session.setLogoutAt(new Date());
            session.setReasonCode("LOGGED_OUT");
            sessionRepository.save(session);
        }
        SessionResponse response = new SessionResponse();
        response.setSessionToken(session.getSessionToken());
        response.setLoginType(session.getLoginType());
        response.setSessionStatus(session.getStatus());
        response.setReasonCode(session.getReasonCode());
        return response;
    }

    @Override
    @Transactional
    public SessionResponse check(@RequestBody SessionTokenRequest request) {
        return evaluateSession(request, false);
    }

    @Override
    @Transactional
    public SessionResponse extend(@RequestBody SessionTokenRequest request) {
        SessionResponse evaluated = evaluateSession(request, false);
        if (!UserSessionEntity.STATUS_ACTIVE.equals(evaluated.getSessionStatus())) {
            return evaluated;
        }
        UserSessionEntity session = requireSession(request, false);
        Date now = new Date();
        HttpServletRequest http = currentRequest();
        session.setLastSeenAt(now);
        session.setLastSeenIp(clientIpResolver.resolve(http));
        sessionRepository.save(session);
        return toActiveResponse(session, null, null, false);
    }

    @Override
    @Transactional
    public SessionResponse me(@RequestBody SessionTokenRequest request) {
        return evaluateSession(request, true);
    }

    private SessionResponse evaluateSession(SessionTokenRequest request, boolean includeLastLogin) {
        UserSessionEntity session = requireSession(request, true);
        Date now = new Date();
        HttpServletRequest http = currentRequest();

        if (!UserSessionEntity.STATUS_ACTIVE.equals(session.getStatus())) {
            SessionResponse response = baseStatusResponse(session);
            if (includeLastLogin) {
                fillLastLogin(response, session.getUserId(), session.getSessId());
            }
            return response;
        }

        String ssoReason = ssoEvidenceChecker.invalidReason(session, http);
        if (ssoReason != null) {
            expire(session, ssoReason, "SSO session ended");
            SessionResponse response = baseStatusResponse(session);
            response.setReasonCode(ssoReason);
            return response;
        }

        if (idlePolicy.isExpired(session, now)) {
            expire(session, "IDLE_EXPIRED", "Idle timeout");
            return baseStatusResponse(session);
        }

        // 동일 세션 IP 변경(위치 이동) — 세션 유지, IP만 갱신
        String ip = clientIpResolver.resolve(http);
        if (ip != null && !ip.equals(session.getLastSeenIp())) {
            session.setLastSeenIp(ip);
            sessionRepository.save(session);
        }

        SessionResponse response = toActiveResponse(session, null, null, false);
        if (includeLastLogin) {
            fillLastLogin(response, session.getUserId(), session.getSessId());
            response.setUser(readSnapshot(session));
        }
        return response;
    }

    /**
     * 활성 세션 생성. sessionToken은 opaque UUID.
     * IAM 조회 결과는 snapshot·JWT {@code iam} claim에 함께 저장.
     */
    private CreatedSession createActiveSession(
            String loginType,
            SessionUserInfo user,
            String ip,
            Integer idleTimeoutMinutes,
            UserSearchResponse iamUser) {

        String userId = user != null ? trimToNull(user.getEmnb()) : null;
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "USER_ID_REQUIRED");
        }
        String userName = user != null ? trimToNull(user.getEmpeNm()) : null;

        boolean displaced = displaceActive(userId);

        Date now = new Date();
        int idle = idlePolicy.clampIdleMinutes(idleTimeoutMinutes);
        String token = UUID.randomUUID().toString().replace("-", "");

        UserSessionEntity session = new UserSessionEntity();
        session.setResult(UserSessionEntity.RESULT_SUCCESS);
        session.setStatus(UserSessionEntity.STATUS_ACTIVE);
        session.setSessionToken(token);
        session.setUserId(userId);
        session.setUserName(userName);
        session.setLoginType(loginType);
        session.setLoginIp(ip);
        session.setLastSeenIp(ip);
        session.setLoginAt(now);
        session.setLastSeenAt(now);
        session.setIdleTimeoutMinutes(idle);
        session.setUserSnapshotJson(writeSnapshot(user, iamUser));
        sessionRepository.save(session);
        return new CreatedSession(session, displaced);
    }

    private SessionResponse issueLoginResponse(
            UserSessionEntity session,
            SessionUserInfo user,
            UserSearchResponse iamUser,
            LastLogin prev,
            boolean displaced) {
        String jwt = jwtSessionTokenService.issue(session, tokenClaims(user, iamUser));
        SessionResponse response = toActiveResponse(session, prev, displaced, true);
        response.setAccessToken(jwt);
        response.setSessionToken(null);
        response.setUser(user);
        return response;
    }

    /** 사번으로 IAM 사용자 조회. 실패 시 null (로그인 자체는 계속). */
    private UserSearchResponse searchIamUser(String emnb) {
        String id = trimToNull(emnb);
        if (id == null) {
            return null;
        }
        try {
            UserSearchRequest req = new UserSearchRequest();
            req.setHndrEmnb(id);
            return iamIntegrationService.searchUser(req);
        } catch (Exception e) {
            log.warn("[session] IAM searchUser failed emnb={}: {}", id, e.toString());
            return null;
        }
    }

    private SessionUserInfo toSessionUser(String emnb, UserSearchResponse iam) {
        SessionUserInfo user = new SessionUserInfo();
        user.setEmnb(emnb);
        mergeIamIntoUser(user, iam);
        return user;
    }

    private void mergeIamIntoUser(SessionUserInfo user, UserSearchResponse iam) {
        if (user == null || iam == null) {
            return;
        }
        if (trimToNull(iam.getHndrNm()) != null) {
            user.setEmpeNm(iam.getHndrNm());
        }
        if (trimToNull(iam.getHndrEmnb()) != null) {
            user.setEmnb(iam.getHndrEmnb());
        }
    }

    /** JWT claims: 기존 사용자 필드 + IAM {@code searchUser} 전체 응답({@code iam}). */
    private Map<String, Object> tokenClaims(SessionUserInfo user, UserSearchResponse iamUser) {
        Map<String, Object> claims = new HashMap<>();
        if (user != null) {
            @SuppressWarnings("unchecked")
            Map<String, Object> base = objectMapper.convertValue(user, Map.class);
            if (base != null) {
                base.forEach((k, v) -> {
                    if (k != null && v != null && !"iam".equals(k)) {
                        claims.put(k, v);
                    }
                });
            }
        }
        if (iamUser != null) {
            claims.put("iam", iamUser);
        }
        return claims;
    }

    /** @return 기존 ACTIVE 세션을 DISPLACE 했으면 true */
    private boolean displaceActive(String userId) {
        List<UserSessionEntity> actives =
                sessionRepository.findByUserIdAndStatus(userId, UserSessionEntity.STATUS_ACTIVE);
        if (actives == null || actives.isEmpty()) {
            return false;
        }
        Date now = new Date();
        for (UserSessionEntity active : actives) {
            active.setStatus(UserSessionEntity.STATUS_DISPLACED);
            active.setLogoutAt(now);
            active.setReasonCode("DISPLACED");
            active.setReasonMsg("Displaced by new login");
            active.setSessionToken(null);
            sessionRepository.save(active);
        }
        return true;
    }

    private void expire(UserSessionEntity session, String reasonCode, String reasonMsg) {
        session.setStatus(UserSessionEntity.STATUS_EXPIRED);
        session.setLogoutAt(new Date());
        session.setReasonCode(reasonCode);
        session.setReasonMsg(reasonMsg);
        sessionRepository.save(session);
    }

    private void saveFail(
            String loginType,
            String userId,
            String userName,
            String ip,
            String reasonCode,
            String reasonMsg) {
        UserSessionEntity fail = new UserSessionEntity();
        fail.setResult(UserSessionEntity.RESULT_FAIL);
        fail.setStatus(UserSessionEntity.STATUS_FAIL);
        fail.setLoginType(loginType);
        fail.setUserId(userId);
        fail.setUserName(userName);
        fail.setLoginIp(ip);
        fail.setLoginAt(new Date());
        fail.setReasonCode(reasonCode);
        fail.setReasonMsg(reasonMsg);
        sessionRepository.save(fail);
    }

    private UserSessionEntity requireSession(SessionTokenRequest request, boolean allowInactive) {
        String sid = resolveSessionToken(request);
        if (sid == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SESSION_TOKEN_REQUIRED");
        }
        UserSessionEntity session = sessionRepository.findBySessionToken(sid)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SESSION_NOT_FOUND"));
        if (!allowInactive && !UserSessionEntity.STATUS_ACTIVE.equals(session.getStatus())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, session.getStatus());
        }
        return session;
    }

    private String resolveSessionToken(SessionTokenRequest request) {
        if (request == null) {
            return null;
        }
        String direct = trimToNull(request.getSessionToken());
        if (direct != null) {
            return direct;
        }
        String accessToken = trimToNull(request.getAccessToken());
        if (accessToken == null) {
            return null;
        }
        try {
            return jwtSessionTokenService.extractSessionToken(accessToken);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN");
        }
    }

    private SessionResponse toActiveResponse(
            UserSessionEntity session,
            LastLogin prev,
            Boolean displaced,
            boolean loginResponse) {
        Date now = new Date();
        SessionResponse response = new SessionResponse();
        response.setSessionToken(session.getSessionToken());
        response.setLoginType(session.getLoginType());
        response.setSessionStatus(session.getStatus());
        response.setLoginAt(session.getLoginAt());
        response.setLoginIp(session.getLoginIp());
        response.setIdleTimeoutMinutes(session.getIdleTimeoutMinutes());
        response.setIdleRemainingSeconds(idlePolicy.remainingSeconds(session, now));
        response.setExtendPrompt(idlePolicy.shouldPromptExtend(session, now));
        response.setExpiresAt(idlePolicy.expiresAt(session));
        if (loginResponse) {
            response.setDisplacedExisting(Boolean.TRUE.equals(displaced));
            if (prev != null) {
                response.setLastLoginAt(prev.at);
                response.setLastLoginIp(prev.ip);
            }
        }
        return response;
    }

    private SessionResponse baseStatusResponse(UserSessionEntity session) {
        SessionResponse response = new SessionResponse();
        response.setSessionToken(session.getSessionToken());
        response.setLoginType(session.getLoginType());
        response.setSessionStatus(session.getStatus());
        response.setReasonCode(session.getReasonCode());
        response.setReasonMsg(session.getReasonMsg());
        response.setLoginAt(session.getLoginAt());
        response.setLoginIp(session.getLoginIp());
        return response;
    }

    private void fillLastLogin(SessionResponse response, String userId, Long excludeSessId) {
        LastLogin prev = findPreviousSuccess(userId, excludeSessId);
        if (prev != null) {
            response.setLastLoginAt(prev.at);
            response.setLastLoginIp(prev.ip);
        } else {
            response.setLastLoginAt(response.getLoginAt());
            response.setLastLoginIp(response.getLoginIp());
        }
    }

    private LastLogin findPreviousSuccess(String userId, Long excludeSessId) {
        if (userId == null) {
            return null;
        }
        List<UserSessionEntity> list = sessionRepository.findSuccessByUserIdOrderByLoginAtDesc(
                userId, PageRequest.of(0, 5));
        for (UserSessionEntity row : list) {
            if (excludeSessId != null && excludeSessId.equals(row.getSessId())) {
                continue;
            }
            return new LastLogin(row.getLoginAt(), row.getLoginIp());
        }
        return null;
    }

    private SessionUserInfo fromCtfn(String emnb, UserCtfnLognResponse ctfn) {
        SessionUserInfo user = new SessionUserInfo();
        user.setEmnb(emnb);
        if (ctfn == null) {
            return user;
        }
        user.setEmpeNm(ctfn.getEmpeNm());
        user.setBelnOrgnCode(ctfn.getBelnOrgnCode());
        user.setBelnOrgnNm(ctfn.getBelnOrgnNm());
        user.setBrocOrgnCode(ctfn.getBrocOrgnCode());
        user.setBrocNm(ctfn.getBrocNm());
        user.setOrgnAbrvNm(ctfn.getOrgnAbrvNm());
        user.setHgrnOrgnCode(ctfn.getHgrnOrgnCode());
        user.setHgrnOrgnNm(ctfn.getHgrnOrgnNm());
        user.setLcscOrgnCode(ctfn.getLcscOrgnCode());
        user.setLcscNm(ctfn.getLcscNm());
        user.setMailAddr(ctfn.getMailAddr());
        user.setUserDvsnCode(ctfn.getUserDvsnCode());
        user.setOgztFormDvsnCode(ctfn.getOgztFormDvsnCode());
        user.setRsofCode(ctfn.getRsofCode());
        return user;
    }

    private String writeSnapshot(SessionUserInfo user, UserSearchResponse iamUser) {
        try {
            Map<String, Object> snap = new HashMap<>();
            snap.put("user", user);
            if (iamUser != null) {
                snap.put("iam", iamUser);
            }
            return objectMapper.writeValueAsString(snap);
        } catch (Exception e) {
            return null;
        }
    }

    private SessionUserInfo readSnapshot(UserSessionEntity session) {
        if (session.getUserSnapshotJson() == null || session.getUserSnapshotJson().isBlank()) {
            SessionUserInfo user = new SessionUserInfo();
            user.setEmnb(session.getUserId());
            user.setEmpeNm(session.getUserName());
            return user;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> snap = objectMapper.readValue(session.getUserSnapshotJson(), Map.class);
            if (snap != null && snap.containsKey("user")) {
                return objectMapper.convertValue(snap.get("user"), SessionUserInfo.class);
            }
            return objectMapper.readValue(session.getUserSnapshotJson(), SessionUserInfo.class);
        } catch (Exception e) {
            SessionUserInfo user = new SessionUserInfo();
            user.setEmnb(session.getUserId());
            user.setEmpeNm(session.getUserName());
            return user;
        }
    }

    private static HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attrs != null ? attrs.getRequest() : null;
    }

    /** SSO 성공: 302 + #accessToken. Location 은 반드시 uengine.process.service.url 절대경로. */
    private ResponseEntity<Void> redirectSsoSuccess(
            HttpServletRequest request, String redirectUrlParam, String accessToken, boolean displaced) {
        String target = requireAbsoluteRedirect(redirectUrlParam, sessionProperties.getSso().getRedirectSuccessPath());
        target = appendQuery(target, "sso", "ok");
        if (displaced) {
            target = appendQuery(target, "displaced", "1");
        }
        if (accessToken != null && !accessToken.isBlank()) {
            target = appendHashParam(target, "accessToken", accessToken);
        }
        return redirectFound(target);
    }

    private ResponseEntity<Void> redirectSsoFailure(
            HttpServletRequest request, String reasonCode, String redirectUrlParam) {
        String target = requireAbsoluteRedirect(redirectUrlParam, sessionProperties.getSso().getRedirectFailPath());
        if (reasonCode != null && !reasonCode.isBlank()) {
            target = appendQuery(target, "reason", reasonCode);
        }
        return redirectFound(target);
    }

    private static ResponseEntity<Void> redirectFound(String location) {
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(URI.create(location));
        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }

    /**
     * 상대경로 Location 금지.
     * baseUrl 없으면 브라우저가 SSO Host(nssodev)에 그대로 남음.
     */
    private String requireAbsoluteRedirect(String requested, String defaultPath) {
        String base = resolveWebBaseUrl();
        if (base == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "UENGINE_PROCESS_SERVICE_URL_REQUIRED");
        }
        String safeDefault = base + normalizeRedirectPath(defaultPath);
        String candidate = trimToNull(requested);
        if (candidate == null) {
            return safeDefault;
        }
        if (candidate.startsWith("/") && !candidate.startsWith("//")) {
            return base + candidate;
        }
        if (candidate.equals(base) || candidate.startsWith(base + "/")) {
            return candidate;
        }
        log.warn("[session] redirect_url 거부(base 불일치) requested={} → {}", candidate, safeDefault);
        return safeDefault;
    }

    /** {@code uengine.process.service.url} 만. Host 추론 없음. */
    private String resolveWebBaseUrl() {
        String configured = trimToNull(baseUrl);
        if (configured != null) {
            return stripTrailingSlash(configured);
        }
        log.error("[session] uengine.process.service.url 미설정. "
                + "UENGINE_PROCESS_SERVICE_URL=https://<화면호스트> 필요 (nssodev 금지)");
        return null;
    }

    private static String normalizeRedirectPath(String path) {
        String p = trimToNull(path);
        if (p == null) {
            return "/auth/login";
        }
        return p.startsWith("/") ? p : "/" + p;
    }

    private static String appendQuery(String url, String key, String value) {
        String encKey = URLEncoder.encode(key, StandardCharsets.UTF_8);
        String encVal = URLEncoder.encode(value, StandardCharsets.UTF_8);
        int hash = url.indexOf('#');
        String before = hash >= 0 ? url.substring(0, hash) : url;
        String after = hash >= 0 ? url.substring(hash) : "";
        char sep = before.contains("?") ? '&' : '?';
        return before + sep + encKey + '=' + encVal + after;
    }

    private static String appendHashParam(String url, String key, String value) {
        String encKey = URLEncoder.encode(key, StandardCharsets.UTF_8);
        String encVal = URLEncoder.encode(value, StandardCharsets.UTF_8);
        int hash = url.indexOf('#');
        if (hash < 0) {
            return url + '#' + encKey + '=' + encVal;
        }
        String before = url.substring(0, hash + 1);
        String frag = url.substring(hash + 1);
        if (frag.isEmpty()) {
            return before + encKey + '=' + encVal;
        }
        return before + frag + '&' + encKey + '=' + encVal;
    }

    private static String stripTrailingSlash(String value) {
        if (value.endsWith("/") && value.length() > 1) {
            return value.substring(0, value.length() - 1);
        }
        return value;
    }

    /** SSO 로그인 디버그용: 핵심 헤더 + 전체 헤더를 남긴다. */
    private static void logSsoRequestHeaders(HttpServletRequest http) {
        if (http == null) {
            log.info("[session] SSO headers=(no request)");
            return;
        }
        StringBuilder all = new StringBuilder();
        Enumeration<String> names = http.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            if (all.length() > 0) {
                all.append(", ");
            }
            all.append(name).append('=').append(http.getHeader(name));
        }
        log.info("[session] SSO headers focus SM_USER={} SM_SERVERSESSIONID={} X-Forwarded-For={} X-Real-IP={} | all={}",
                http.getHeader("SM_USER"),
                http.getHeader("SM_SERVERSESSIONID"),
                http.getHeader("X-Forwarded-For"),
                http.getHeader("X-Real-IP"),
                all.length() > 0 ? all : "(none)");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static final class CreatedSession {
        private final UserSessionEntity session;
        private final boolean displaced;

        private CreatedSession(UserSessionEntity session, boolean displaced) {
            this.session = session;
            this.displaced = displaced;
        }
    }

    private static final class LastLogin {
        private final Date at;
        private final String ip;

        private LastLogin(Date at, String ip) {
            this.at = at;
            this.ip = ip;
        }
    }
}

