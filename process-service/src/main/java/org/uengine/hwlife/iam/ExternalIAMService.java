package org.uengine.hwlife.iam;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.uengine.contexts.UserContext;
import org.uengine.five.ProcessServiceApplication;
import org.uengine.five.service.IAMService;
import org.uengine.hwlife.esbclient.client.EsbClient;
import org.uengine.hwlife.iam.dto.*;

/**
 * 외부 IAM(ESB·사내 디렉터리 등) 연동 구현체.
 *
 * <p>그룹과 권한은 서로 종속되지 않으며, UI에서 각각 독립적으로 선택합니다.
 * 담당자 조회 시 전달된 파라미터 조합에 따라 결과가 결정됩니다.</p>
 *
 * <p>Spring Bean이 아닌 싱글톤 팩토리 메서드({@link #getDefault()})로 인스턴스를 관리하며,
 * ESB 호출에 필요한 {@link EsbClient}만 ApplicationContext에서 조회합니다.</p>
 *
 * <p>애플리케이션 기동 시
 * {@code IAMServiceFactory.register("external", ExternalIAMService.getDefault())} 로 등록합니다.</p>
 */
public class ExternalIAMService implements IAMService {

    private static ExternalIAMService defaultService;

    private ExternalIAMService() {
    }

    public static synchronized ExternalIAMService getDefault() {
        if (defaultService == null) {
            defaultService = new ExternalIAMService();
        }
        return defaultService;
    }

    /**
     * 외부 IAM 호출에 사용하는 EsbClient는 Spring 빈이므로 런타임에 ApplicationContext에서 조회한다.
     * (생성자/getDefault 안이 아닌 업무 메서드에서만 호출)
     */
    private EsbClient esbClient() {
        return ProcessServiceApplication.getApplicationContext().getBean(EsbClient.class);
    }

    @Override
    public String getProviderId() {
        return "external";
    }

    @Override
    public Map<String, Object> getUserById(String userId) throws Exception {
        if (!hasText(userId)) {
            return null;
        }
        UserSearchResponse user = getUser(userId.trim());
        if (user == null || !hasText(user.getHndrEmnb())) {
            return null;
        }
        String username = hasText(user.getHndrNm()) ? user.getHndrNm().trim() : user.getHndrEmnb().trim();
        Map<String, Object> map = new HashMap<>();
        map.put("username", username);
        // 소속 기관은 실무상 1건. ArrayList 응답이므로 첫 기관코드를 groupName으로 노출.
        String groupName = firstOrgCode(user);
        map.put("groupName", groupName);
        return map;
    }

    @Override
    public List<String> getUsersByGroup(String groupName) throws Exception {
        return new ArrayList<>();
    }

    @Override
    public List<String> getUsersByRole(String roleName) throws Exception {
        return new ArrayList<>();
    }

    /**
     * 사번의 보유 권한 코드({@code bpmAtrtList.fncgCoreAtrtId}) 목록.
     * trim·빈값·{@code "null"} 제거. 조회 실패 시 빈 목록.
     */
    @Override
    public List<String> getUserScopes(String userId) throws Exception {
        UserSearchResponse user;
        try {
            user = getUser(userId);
        } catch (Exception e) {
            return List.of();
        }
        if (user == null || user.getBpmAtrtList() == null || user.getBpmAtrtList().isEmpty()) {
            return List.of();
        }
        List<String> authorities = new ArrayList<>();
        for (FncgRoleInfo role : user.getBpmAtrtList()) {
            if (role == null) {
                continue;
            }
            String atrtId = trimToNull(role.getFncgCoreAtrtId());
            if (atrtId != null && !"null".equalsIgnoreCase(atrtId)) {
                authorities.add(atrtId);
            }
        }
        return authorities;
    }

    /**
     * 사번의 소속 기관 코드({@code bpmOrgnList.fncgWndwOrgnCode}) 목록.
     * trim·빈값·{@code "null"} 제거. 조회 실패 시 빈 목록.
     */
    @Override
    public List<String> getUserGroups(String userId) throws Exception {
        UserSearchResponse user;
        try {
            user = getUser(userId);
        } catch (Exception e) {
            return List.of();
        }
        if (user == null || user.getBpmOrgnList() == null || user.getBpmOrgnList().isEmpty()) {
            return List.of();
        }
        List<String> groups = new ArrayList<>();
        for (FncgOrgInfo org : user.getBpmOrgnList()) {
            if (org == null) {
                continue;
            }
            String orgCode = trimToNull(org.getFncgWndwOrgnCode());
            if (orgCode != null && !"null".equalsIgnoreCase(orgCode)) {
                groups.add(orgCode);
            }
        }
        return groups;
    }

    @Override
    public boolean isValidGroup(String groupName) {
        if (!hasText(groupName)) {
            return false;
        }
        OrgSearchResponse response = getGroups();
        return response != null && response.getBpmOrgnList().stream()
                .anyMatch(org -> groupName.equals(org.getFncgWndwOrgnCode()));
    }

    @Override
    public boolean isValidRole(String roleName) {
        if (!hasText(roleName)) {
            return false;
        }
        RoleSearchResponse response = getRoles();
        return response != null && response.getBpmAtrtList().stream()
                .anyMatch(role -> roleName.equals(role.getFncgCoreAtrtId()));
    }

    @Override
    public boolean isValidGroupRole(String groupName, String roleName) {
        return isValidGroup(groupName) && isValidRole(roleName);
    }

    /**
     * 그룹 정보 목록 (코드·이름). {@link FncgOrgInfo}는 공통 응답 형태로 재사용합니다.
     *
     * <p>TODO: ESB 기관 목록 조회로 교체. 현재는 연동 전 임시 하드코딩.</p>
     */
    public OrgSearchResponse getGroups() {
        // OrgSearchResponse response = esbClient().send("", "", null, OrgSearchResponse.class);
        // return response;

        OrgSearchResponse response = new OrgSearchResponse();
        List<FncgOrgInfo> list = new ArrayList<>();
        FncgOrgInfo org = new FncgOrgInfo();
        org.setFncgWndwOrgnCode("00320");
        org.setFncgWndwOrgnAbrvNm("융자관리팀");
        org.setFncgWndwOrgnNm("융자관리팀");
        list.add(org);

        FncgOrgInfo org2 = new FncgOrgInfo();
        org2.setFncgWndwOrgnCode("00025");
        org2.setFncgWndwOrgnAbrvNm("IT운영팀");
        org2.setFncgWndwOrgnNm("IT운영팀");
        list.add(org2);

        response.setBpmOrgnList(list);
        return response;
    }

    /**
     * 권한 정보 목록 (코드·이름). 그룹과 무관하게 전체 권한을 조회합니다.
     * {@link FncgRoleInfo}는 공통 응답 형태로 재사용합니다.
     *
     * <p>TODO: ESB 권한 목록 조회로 교체. 현재는 연동 전 임시 하드코딩.</p>
     */
    public RoleSearchResponse getRoles() {
        // RoleSearchResponse response = esbClient().send("", "", null, RoleSearchResponse.class);
        // return response;

        RoleSearchResponse response = new RoleSearchResponse();
        List<FncgRoleInfo> list = new ArrayList<>();
        list.add(role("FN120", "사업부장"));
        list.add(role("FN210", "담당부장"));
        list.add(role("FN230", "대출심사역"));
        response.setBpmAtrtList(list);
        return response;
    }

    private static FncgRoleInfo role(String id, String name) {
        FncgRoleInfo info = new FncgRoleInfo();
        info.setFncgCoreAtrtId(id);
        info.setFncgCoreAtrtNm(name);
        return info;
    }

    /**
     * 사번으로 담당자(사용자) 단건 조회.
     *
     * <p>TODO: ESB 사용자 조회로 교체. 현재는 연동 전 임시 하드코딩.</p>
     */
    public UserSearchResponse getUser(String employeeNo) {
        // TODO: esbClient().send(itfcId, rcveSrvcId, payload, UserSearchResponse.class)
        if (!hasText(employeeNo)) {
            return null;
        }
        UserSearchResponse response = new UserSearchResponse();
        response.setHndrEmnb(employeeNo);
        response.setHndrNm("사용자");

        // 사용자 소속 기관 (실무상 1건; 응답 타입은 List)
        List<FncgOrgInfo> orgs = new ArrayList<>();
        FncgOrgInfo org = new FncgOrgInfo();
        org.setFncgWndwOrgnCode("00320");
        org.setFncgWndwOrgnAbrvNm("융자관리팀");
        org.setFncgWndwOrgnNm("융자관리팀");
        orgs.add(org);
        response.setBpmOrgnList(orgs);

        // 사용자 권한 정보

        List<FncgRoleInfo> roles = new ArrayList<>();
        roles.add(role("FN230", "대출심사역"));
        response.setBpmAtrtList(roles);
        return response;
    }

    public RsaKyprResponse getRsaKypr() {

        return new RsaKyprResponse();
    }

    public UserCtfnLognResponse requestUserCtfnLogn(UserCtfnLognRequest request) {
        return new UserCtfnLognResponse();
    }

    /**
     * 사번으로 담당자(사용자) 단건 조회.
     */
    public Optional<UserContext> findUserByEmployeeNo(String employeeNo) {
        return Optional.empty();
    }

    private static List<String> toUserIds(List<UserContext> assignees) {
        List<String> userIds = new ArrayList<>();
        for (UserContext assignee : assignees) {
            if (assignee != null && hasText(assignee.getUserId())) {
                userIds.add(assignee.getUserId());
            }
        }
        return userIds;
    }

    private Map<String, Object> toUserMap(UserContext user) {
        return Map.of("userId", user.getUserId());
    }

    private static String firstOrgCode(UserSearchResponse user) {
        if (user == null || user.getBpmOrgnList() == null) {
            return null;
        }
        for (FncgOrgInfo org : user.getBpmOrgnList()) {
            if (org == null) {
                continue;
            }
            String orgCode = trimToNull(org.getFncgWndwOrgnCode());
            if (orgCode != null && !"null".equalsIgnoreCase(orgCode)) {
                return orgCode;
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

    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
