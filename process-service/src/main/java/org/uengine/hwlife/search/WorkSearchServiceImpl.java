package org.uengine.hwlife.search;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.uengine.contexts.EventSynchronization;
import org.uengine.five.entity.ProcessInstanceEntity;
import org.uengine.five.entity.WorklistEntity;
import org.uengine.five.repository.ProcessInstanceRepository;
import org.uengine.five.repository.WorklistRepository;
import org.uengine.five.service.DefinitionServiceUtil;
import org.uengine.five.service.RootInstanceResolver;
import org.uengine.hwlife.esbclient.dto.EsbCommonHeader;
import org.uengine.hwlife.esbclient.support.EsbRequestBodyAdvice;
import org.uengine.hwlife.iam.ExternalIAMService;
import org.uengine.hwlife.search.dto.BulkAssignSearchRequest;
import org.uengine.hwlife.search.dto.BulkAssignSearchResponse;
import org.uengine.hwlife.search.dto.BulkAssignSearchResponseItem;
import org.uengine.hwlife.search.dto.MyProgressItem;
import org.uengine.hwlife.search.dto.MyProgressRequest;
import org.uengine.hwlife.search.dto.MyProgressResponse;
import org.uengine.hwlife.search.dto.MyTodoItem;
import org.uengine.hwlife.search.dto.MyTodoRequest;
import org.uengine.hwlife.search.dto.MyTodoResponse;
import org.uengine.hwlife.search.dto.OrgCompletedItem;
import org.uengine.hwlife.search.dto.OrgCompletedRequest;
import org.uengine.hwlife.search.dto.OrgCompletedResponse;
import org.uengine.hwlife.search.dto.OrgRunningItem;
import org.uengine.hwlife.search.dto.OrgRunningRequest;
import org.uengine.hwlife.search.dto.OrgRunningResponse;
import org.uengine.hwlife.search.dto.RunningWorkByCorrKeyRequest;
import org.uengine.hwlife.search.dto.RunningWorkByCorrKeyRequestItem;
import org.uengine.hwlife.search.dto.RunningWorkByCorrKeyResponse;
import org.uengine.hwlife.search.dto.RunningWorkByCorrKeyResponseItem;
import org.uengine.hwlife.search.dto.WorklistByInstIdRequest;
import org.uengine.hwlife.search.dto.WorklistByInstIdResponse;
import org.uengine.hwlife.search.dto.WorklistByInstIdResponseItem;
import org.uengine.kernel.Activity;
import org.uengine.kernel.ProcessDefinition;
import org.uengine.webservices.worklist.DefaultWorkList;

/**
 * BPM 통합 검색 REST API 구현.
 */
@RestController
@CrossOrigin(origins = "*")
@Service
public class WorkSearchServiceImpl implements WorkSearchService {

  private static final int DEFAULT_PAGE_SIZE = 20;
  private static final int MAX_PAGE_SIZE = 100;
  private static final int DEFAULT_DATE_RANGE_DAYS = 30;
  private static final String DEFAULT_RQST_DVSN_CODE = "N";

  private final MyTodoSearchRepository myTodoSearchRepository;
  private final MyProgressSearchRepository myProgressSearchRepository;
  private final OrgRunningSearchRepository orgRunningSearchRepository;
  private final OrgCompletedSearchRepository orgCompletedSearchRepository;
  private final BulkAssignSearchRepository bulkAssignSearchRepository;
  private final ProcessInstanceRepository processInstanceRepository;
  private final WorklistRepository worklistRepository;
  private final RootInstanceResolver rootInstanceResolver;
  private final DefinitionServiceUtil definitionService;

  public WorkSearchServiceImpl(
      MyTodoSearchRepository myTodoSearchRepository,
      MyProgressSearchRepository myProgressSearchRepository,
      OrgRunningSearchRepository orgRunningSearchRepository,
      OrgCompletedSearchRepository orgCompletedSearchRepository,
      BulkAssignSearchRepository bulkAssignSearchRepository,
      ProcessInstanceRepository processInstanceRepository,
      WorklistRepository worklistRepository,
      RootInstanceResolver rootInstanceResolver,
      DefinitionServiceUtil definitionService) {
    this.myTodoSearchRepository = myTodoSearchRepository;
    this.myProgressSearchRepository = myProgressSearchRepository;
    this.orgRunningSearchRepository = orgRunningSearchRepository;
    this.orgCompletedSearchRepository = orgCompletedSearchRepository;
    this.bulkAssignSearchRepository = bulkAssignSearchRepository;
    this.processInstanceRepository = processInstanceRepository;
    this.worklistRepository = worklistRepository;
    this.rootInstanceResolver = rootInstanceResolver;
    this.definitionService = definitionService;
  }

  @Override
  @Transactional(readOnly = true)
  public MyTodoResponse searchMyTodo(@RequestBody MyTodoRequest request) {
    EsbCommonHeader header = EsbRequestBodyAdvice.currentHeader();
    String emnb = trimToNull(header != null ? header.getEmnb() : null);
    String belnOrgnCode = trimToNull(header != null ? header.getBelnOrgnCode() : null);
    if (emnb == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "header.emnb is required");
    }

    MyTodoRequest normalizedRequest = normalizeMyTodoRequest(request);
    Long cursorId = parseNextKey(normalizedRequest.getNextKey());
    List<String> userScopes = resolveUserScopes(emnb);
    MyTodoSearchRepository.SearchResult result = myTodoSearchRepository.search(
        normalizedRequest,
        cursorId,
        normalizedRequest.getPageSize(),
        emnb,
        belnOrgnCode,
        userScopes);

    Map<Long, ProcessInstanceEntity> rootInstances = rootInstanceResolver.preload(result.items());
    MyTodoResponse response = new MyTodoResponse();
    response.setTotCont(result.totalCount());
    response.setNextKey(result.nextKey());
    response.setTodoList(result.items().stream()
        .map(worklist -> toMyTodoItem(worklist, rootInstances))
        .collect(Collectors.toList()));
    return response;
  }

  /**
   * 사번으로 IAM 사용자 권한({@code bpmAtrtList.fncgCoreAtrtId}) 목록을 조회한다.
   * 조회 실패 시 빈 목록 — scope 없는 업무만 노출된다.
   */
  private static List<String> resolveUserScopes(String emnb) {
    try {
      List<String> scopes = ExternalIAMService.getDefault().getUserScopes(emnb);
      return scopes != null ? scopes : List.of();
    } catch (Exception e) {
      return List.of();
    }
  }

  @Override
  @Transactional(readOnly = true)
  public MyProgressResponse searchMyProgress(@RequestBody MyProgressRequest request) {
    EsbCommonHeader header = EsbRequestBodyAdvice.currentHeader();
    String emnb = trimToNull(header != null ? header.getEmnb() : null);
    if (emnb == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "header.emnb is required");
    }

    MyProgressRequest normalizedRequest = normalizeMyProgressRequest(request);
    Long cursorId = parseNextKey(normalizedRequest.getNextKey());
    MyProgressSearchRepository.SearchResult result = myProgressSearchRepository.search(
        normalizedRequest,
        cursorId,
        normalizedRequest.getPageSize(),
        emnb);

    Map<Long, ProcessInstanceEntity> rootInstances = rootInstanceResolver.preload(result.items());
    MyProgressResponse response = new MyProgressResponse();
    response.setTotCont(result.totalCount());
    response.setNextKey(result.nextKey());
    response.setTodoPrgsList(result.items().stream()
        .map(worklist -> toMyProgressItem(worklist, rootInstances))
        .collect(Collectors.toList()));
    return response;
  }

  @Override
  @Transactional(readOnly = true)
  public OrgRunningResponse searchOrgRunning(@RequestBody OrgRunningRequest request) {
    OrgRunningRequest normalizedRequest = normalizeOrgRunningRequest(request);

    Long cursorId = parseNextKey(normalizedRequest.getNextKey());
    OrgRunningSearchRepository.SearchResult result =
        orgRunningSearchRepository.search(
            normalizedRequest, cursorId, normalizedRequest.getPageSize());

    Map<Long, ProcessInstanceEntity> rootInstances = rootInstanceResolver.preload(result.items());
    OrgRunningResponse response = new OrgRunningResponse();
    response.setTotCont(result.totalCount());
    response.setNextKey(result.nextKey());
    response.setOrgnPrgsList(result.items().stream()
        .map(worklist -> toOrgRunningItem(worklist, rootInstances))
        .collect(Collectors.toList()));
    return response;
  }

  @Override
  @Transactional(readOnly = true)
  public OrgCompletedResponse searchOrgCompleted(@RequestBody OrgCompletedRequest request) {
    EsbCommonHeader header = EsbRequestBodyAdvice.currentHeader();
    String belnOrgnCode = trimToNull(header != null ? header.getBelnOrgnCode() : null);

    OrgCompletedRequest normalizedRequest = normalizeOrgCompletedRequest(request);
    Long cursorId = parseNextKey(normalizedRequest.getNextKey(), "fncgBpmPcesIntcId");
    OrgCompletedSearchRepository.SearchResult result = orgCompletedSearchRepository.search(
        normalizedRequest,
        cursorId,
        normalizedRequest.getPageSize(),
        belnOrgnCode);

    Map<Long, ProcessInstanceEntity> rootInstances =
        rootInstanceResolver.preloadInstances(result.items());
    OrgCompletedResponse response = new OrgCompletedResponse();
    response.setTotCont(result.totalCount());
    response.setNextKey(result.nextKey());
    response.setOrgnCpltList(result.items().stream()
        .map(instance -> toOrgCompletedItem(instance, rootInstances))
        .collect(Collectors.toList()));
    return response;
  }

  @Override
  @Transactional(readOnly = true)
  public BulkAssignSearchResponse searchBulkAssign(@RequestBody BulkAssignSearchRequest request) {
    EsbCommonHeader header = EsbRequestBodyAdvice.currentHeader();
    String belnOrgnCode = trimToNull(header != null ? header.getBelnOrgnCode() : null);
    if (belnOrgnCode == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "header.belnOrgnCode is required");
    }

    BulkAssignSearchRepository.SearchResult result = bulkAssignSearchRepository.search(request, belnOrgnCode);
    Map<Long, ProcessInstanceEntity> rootInstances = rootInstanceResolver.preload(result.items());
    BulkAssignSearchResponse response = new BulkAssignSearchResponse();
    response.setTotCont(result.totalCount());
    response.setBswrList(result.items().stream()
        .map(worklist -> toBulkAssignItem(worklist, rootInstances))
        .collect(Collectors.toList()));
    return response;
  }

  /**
   * 인스턴스 ID({@code fncgBpmPcesIntcId}) 기준 워크리스트(히스토리) 조회.
   * {@link ProcessInstanceRepository#findAllWorklistsByRootInstId} 와 동일하게
   * rootInstId 기준으로 서브프로세스 태스크까지 포함한다.
   */
  @Override
  @Transactional(readOnly = true)
  public WorklistByInstIdResponse searchWorklistByInstId(@RequestBody WorklistByInstIdRequest request) {
    WorklistByInstIdResponse response = new WorklistByInstIdResponse();
    List<WorklistByInstIdResponseItem> resultItems = new ArrayList<>();
    response.setBswrList(resultItems);

    String instIdText = request == null ? null : trimToNull(request.getFncgBpmPcesIntcId());
    if (instIdText == null) {
      return response;
    }

    Long instId;
    try {
      instId = Long.parseLong(instIdText);
    } catch (NumberFormatException e) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "fncgBpmPcesIntcId must be a number", e);
    }

    Long rootInstId = rootInstanceResolver.resolveRootInstId(instId);
    List<WorklistEntity> worklists =
        processInstanceRepository.findAllWorklistsByRootInstId(rootInstId);
    if (worklists == null || worklists.isEmpty()) {
      return response;
    }

    for (WorklistEntity worklist : worklists) {
      if (!isWorklistFiltered(worklist.getStatus())) {
        continue;
      }
      resultItems.add(toWorklistByInstIdItem(worklist));
    }
    return response;
  }

  /**
   * corrKey(대출프로세스관리번호) 기준 진행 중 업무 조회.
   * <p>
   * 결과코드(prcsRsltCntn):
   * <ul>
   *   <li>LBM000000 - 정상 (워크아이템 조회 성공)</li>
   *   <li>LBM020001 - 요청 항목의 대출프로세스관리번호(loanPcesMgmtNo)가 없음</li>
   *   <li>LBM020002 - corrKey로 프로세스 인스턴스를 찾지 못함</li>
   *   <li>LBM020003 - 인스턴스는 있으나 현재 워크아이템이 없음</li>
   * </ul>
   */
  @Override
  @Transactional(readOnly = true)
  public RunningWorkByCorrKeyResponse searchRunningWorkByCorrKey(
      @RequestBody RunningWorkByCorrKeyRequest request) {
    RunningWorkByCorrKeyResponse response = new RunningWorkByCorrKeyResponse();
    List<RunningWorkByCorrKeyResponseItem> resultItems = new ArrayList<>();
    response.setBswrList(resultItems);

    if (request == null || request.getBswrList() == null || request.getBswrList().isEmpty()) {
      return response;
    }

    for (RunningWorkByCorrKeyRequestItem requestItem : request.getBswrList()) {
      String loanPcesMgmtNo = requestItem == null ? null : trimToNull(requestItem.getLoanPcesMgmtNo());
      if (loanPcesMgmtNo == null) {
        resultItems.add(toRunningWorkByCorrKeyItem(null, null, null, "LBM020001"));
        continue;
      }

      List<ProcessInstanceEntity> instances =
          processInstanceRepository.findByCorrKeyOrderByStartedDateDescInstIdDesc(loanPcesMgmtNo);
      if (instances == null || instances.isEmpty()) {
        resultItems.add(toRunningWorkByCorrKeyItem(loanPcesMgmtNo, null, null, "LBM020002"));
        continue;
      }

      for (ProcessInstanceEntity processInstance : instances) {
        Long rootInstId = RootInstanceResolver.rootInstIdOf(processInstance);
        List<WorklistEntity> workItems = worklistRepository.findCurrentWorkItemByInstId(rootInstId);
        if (workItems == null || workItems.isEmpty()) {
          resultItems.add(toRunningWorkByCorrKeyItem(loanPcesMgmtNo, processInstance, null, "LBM020003"));
          continue;
        }

        for (WorklistEntity workItem : workItems) {
          resultItems.add(toRunningWorkByCorrKeyItem(loanPcesMgmtNo, processInstance, workItem, "LBM000000"));
        }
      }
    }

    return response;
  }

  private MyTodoItem toMyTodoItem(
      WorklistEntity worklist, Map<Long, ProcessInstanceEntity> rootInstances) {
    // ProcessInstanceEntity instance = worklist.getProcessInstance();
    Long instId = worklist.getInstId();
    ProcessInstanceEntity rootInstance = rootInstanceResolver.resolve(instId, rootInstances);
    MyTodoItem item = new MyTodoItem();
    
    item.setBpmBswrClsfCode(rootInstance == null ? null : rootInstance.getBswrClsfCode());
    item.setCustId(rootInstance == null ? null : rootInstance.getCustId());
    item.setLoanCntcNo(rootInstance == null ? null : rootInstance.getLoanCntcNo());
    item.setLoanCustClsfCode(rootInstance == null ? null : rootInstance.getLoanCustClsfCode());
    item.setLoanSubjDvsnCode(rootInstance == null ? null : rootInstance.getLoanSubjDvsnCode());
    item.setFncgMneyUsagDetlCode(rootInstance == null ? null : rootInstance.getFncgMneyUsagDetlCode());
    item.setLoanHopeDate(rootInstance == null ? null : rootInstance.getLoanHopeDate());
    item.setLoanPcesMgmtNo(rootInstance == null ? null : rootInstance.getCorrKey());
    item.setFncgBpmTaskTrcgNm(worklist.getTrcTag());
    item.setUworStarDttm(worklist.getStartDate());
    item.setUworNm(worklist.getTitle());
    item.setReptHndrEmnb(rootInstance == null ? null : rootInstance.getInitEp());
    item.setReptHndrFncgOrgnCode(rootInstance == null ? null : rootInstance.getInitGroupCd());
    item.setPrcdHndrEmnb(rootInstance == null ? null : rootInstance.getPrevCurrEp());
    item.setPrcdHndrFncgOrgnCode(rootInstance == null ? null : rootInstance.getPrevCurrGroupCd());
    item.setFncgBpmUworSttsCntn(worklist.getStatus());
    item.setStarDttm(rootInstance == null ? null : rootInstance.getStartedDate());
    item.setBefoHndrEmnb(worklist.getPrevEndpoint());
    item.setBefoFncgOrgnCode(worklist.getPrevGroupCd());
    item.setHndrEmnb(worklist.getEndpoint());
    item.setHndrNm(worklist.getResName());
    item.setHndrOrgnCode(trimToNull(worklist.getGroupCd()));
    item.setScrnUrlAddr(toScrnUrlAddr(worklist.getTool()));
    item.setFncgBpmTaskLstId(worklist.getTaskId() == null ? null : String.valueOf(worklist.getTaskId()));
    item.setFncgBpmPcesIntcId(instId == null ? null : String.valueOf(instId));
    item.setBswrDvsnVal(rootInstance == null ? null : rootInstance.getDefId());
    item.setFncgBpmPcesId(worklist.getDefId());
    item.setDstOptnVal(String.valueOf(worklist.getDispatchOption()));
    item.setRuleAcmpVal(String.valueOf(worklist.getAssignType()));
    item.setMnorExstYn(toYn(worklist.getDelegated()));
    item.setApvlYn(toYn(worklist.getApvlYn()));
    item.setImgeScanYn(toYn(worklist.getImgeScanYn()));
    item.setBswrCntn(rootInstance == null ? null : rootInstance.getInfo());
    item.setFncgBpmPcesId(worklist.getDefId());
    
    return item;
  }

  /** MyProgress 매핑 — {@code bswrDvsnVal}=root {@code defId}, {@code fncgBpmPcesId}=worklist {@code defId}. */
  private MyProgressItem toMyProgressItem(
      WorklistEntity worklist, Map<Long, ProcessInstanceEntity> rootInstances) {
    // ProcessInstanceEntity instance = worklist.getProcessInstance();
    Long instId = worklist.getInstId();
    ProcessInstanceEntity rootInstance = rootInstanceResolver.resolve(instId, rootInstances);
    MyProgressItem item = new MyProgressItem();
    item.setLoanCntcNo(rootInstance == null ? null : rootInstance.getLoanCntcNo());
    item.setLoanCustClsfCode(rootInstance == null ? null : rootInstance.getLoanCustClsfCode());
    item.setLoanSubjDvsnCode(rootInstance == null ? null : rootInstance.getLoanSubjDvsnCode());
    item.setFncgMneyUsagDetlCode(rootInstance == null ? null : rootInstance.getFncgMneyUsagDetlCode());
    item.setLoanHopeDate(rootInstance == null ? null : rootInstance.getLoanHopeDate());
    item.setCustId(rootInstance == null ? null : rootInstance.getCustId());
    item.setLoanPcesMgmtNo(rootInstance == null ? null : rootInstance.getCorrKey());
    item.setUworNm(worklist.getTitle());
    item.setFncgBpmTaskTrcgNm(worklist.getTrcTag());
    item.setReptHndrEmnb(rootInstance == null ? null : rootInstance.getInitEp());
    item.setReptHndrFncgOrgnCode(rootInstance == null ? null : rootInstance.getInitGroupCd());
    item.setHndrEmnb(worklist.getEndpoint());
    item.setHndrOrgnCode(trimToNull(worklist.getGroupCd()));
    item.setStarDttm(rootInstance == null ? null : rootInstance.getStartedDate());
    item.setBpmBswrClsfCode(rootInstance == null ? null : rootInstance.getBswrClsfCode());
    item.setFncgBpmTaskLstId(worklist.getTaskId() == null ? null : String.valueOf(worklist.getTaskId()));
    item.setFncgBpmPcesIntcId(instId == null ? null : String.valueOf(instId));
    item.setBswrDvsnVal(rootInstance == null ? null : rootInstance.getDefId());
    item.setFncgBpmPcesId(worklist.getDefId());
    item.setBswrCntn(rootInstance == null ? null : rootInstance.getInfo());

    return item;
  }

  private OrgRunningItem toOrgRunningItem(
    WorklistEntity worklist, Map<Long, ProcessInstanceEntity> rootInstances) {
    // ProcessInstanceEntity instance = worklist.getProcessInstance();
    Long instId = worklist.getInstId();
    ProcessInstanceEntity rootInstance = rootInstanceResolver.resolve(instId, rootInstances);
    OrgRunningItem item = new OrgRunningItem();

    item.setStarDttm(rootInstance == null ? null : rootInstance.getStartedDate());
    item.setLoanCntcNo(rootInstance == null ? null : rootInstance.getLoanCntcNo());
    item.setLoanCustClsfCode(rootInstance == null ? null : rootInstance.getLoanCustClsfCode());
    item.setLoanSubjDvsnCode(rootInstance == null ? null : rootInstance.getLoanSubjDvsnCode());
    item.setCustId(rootInstance == null ? null : rootInstance.getCustId());
    item.setFncgMneyUsagDetlCode(rootInstance == null ? null : rootInstance.getFncgMneyUsagDetlCode());
    item.setLoanHopeDate(rootInstance == null ? null : rootInstance.getLoanHopeDate());
    item.setLoanPcesMgmtNo(rootInstance == null ? null : rootInstance.getCorrKey());
    item.setReptHndrEmnb(rootInstance == null ? null : rootInstance.getInitEp());
    item.setReptHndrFncgOrgnCode(rootInstance == null ? null : rootInstance.getInitGroupCd());
    item.setHndrEmnb(worklist.getEndpoint());
    item.setHndrOrgnCode(trimToNull(worklist.getGroupCd()));
    item.setUworNm(worklist.getTitle());
    item.setFncgBpmTaskTrcgNm(worklist.getTrcTag());
    item.setUworStarDttm(worklist.getStartDate());
    item.setFncgBpmTaskLstId(worklist.getTaskId() == null ? null : String.valueOf(worklist.getTaskId()));
    item.setFncgBpmPcesIntcId(instId == null ? null : String.valueOf(instId));
    item.setBswrDvsnVal(rootInstance == null ? null : rootInstance.getDefId());
    item.setFncgBpmPcesId(worklist.getDefId());
    item.setBswrCntn(rootInstance == null ? null : rootInstance.getInfo());

    return item;
  }

  /** OrgCompleted 매핑 — {@code bswrDvsnVal}=root {@code defId}. */
  private OrgCompletedItem toOrgCompletedItem(
      ProcessInstanceEntity instance, Map<Long, ProcessInstanceEntity> rootInstances) {
    Long instId = instance == null ? null : instance.getInstId();
    ProcessInstanceEntity rootInstance = rootInstanceResolver.resolve(instId, rootInstances);
    OrgCompletedItem item = new OrgCompletedItem();
    item.setStarDttm(rootInstance == null ? null : rootInstance.getStartedDate());
    item.setLoanCntcNo(rootInstance == null ? null : rootInstance.getLoanCntcNo());
    item.setLoanCustClsfCode(rootInstance == null ? null : rootInstance.getLoanCustClsfCode());
    item.setLoanSubjDvsnCode(rootInstance == null ? null : rootInstance.getLoanSubjDvsnCode());
    item.setCustId(rootInstance == null ? null : rootInstance.getCustId());
    item.setFncgMneyUsagDetlCode(rootInstance == null ? null : rootInstance.getFncgMneyUsagDetlCode());
    item.setLoanHopeDate(rootInstance == null ? null : rootInstance.getLoanHopeDate());
    item.setLoanPcesMgmtNo(rootInstance == null ? null : rootInstance.getCorrKey());
    item.setReptHndrEmnb(rootInstance == null ? null : rootInstance.getInitEp());
    item.setReptHndrFncgOrgnCode(rootInstance == null ? null : rootInstance.getInitGroupCd());
    item.setEndDttm(rootInstance == null ? null : rootInstance.getFinishedDate());
    item.setBpmBswrClsfCode(rootInstance == null ? null : rootInstance.getBswrClsfCode());
    item.setFncgBpmPcesIntcId(instId == null ? null : String.valueOf(instId));
    item.setBswrDvsnVal(rootInstance == null ? null : rootInstance.getDefId());
    item.setBswrCntn(rootInstance == null ? null : rootInstance.getInfo());

    return item;
  }

  private BulkAssignSearchResponseItem toBulkAssignItem(
    WorklistEntity worklist,
    Map<Long, ProcessInstanceEntity> rootInstances) {
    ProcessInstanceEntity instance = worklist.getProcessInstance();
    ProcessInstanceEntity rootInstance = rootInstanceResolver.resolve(worklist.getInstId(), rootInstances);
    BulkAssignSearchResponseItem item = new BulkAssignSearchResponseItem();
    item.setBpmBswrClsfCode(instance == null ? null : instance.getBswrClsfCode());
    item.setFncgBpmTaskLstId(worklist.getTaskId() == null ? null : String.valueOf(worklist.getTaskId()));
    item.setFncgBpmPcesIntcId(worklist.getInstId() == null ? null : String.valueOf(worklist.getInstId()));
    item.setUworNm(worklist.getTitle());
    item.setBswrDvsnVal(rootInstance == null ? null : rootInstance.getDefId());

    return item;
  }

  private boolean isWorklistFiltered(String status) {
    if (status == null) {
      return false;
    }
    String normalized = status.trim().toUpperCase();
    return DefaultWorkList.WORKITEM_STATUS_NEW.equals(normalized) || DefaultWorkList.WORKITEM_STATUS_COMPLETED.equals(normalized);
  }

  private WorklistByInstIdResponseItem toWorklistByInstIdItem(WorklistEntity worklist) {
    WorklistByInstIdResponseItem item = new WorklistByInstIdResponseItem();
    item.setFncgBpmTaskTrcgNm(worklist.getTrcTag());
    item.setUworNm(worklist.getTitle());
    item.setHndrEmnb(worklist.getEndpoint());
    item.setHndrNm(worklist.getResName());
    item.setHndrOrgnCode(trimToNull(worklist.getGroupCd()));
    item.setUworStarDttm(worklist.getStartDate());
    item.setUworEndDttm(worklist.getEndDate());
    item.setFncgBpmUworSttsCntn(worklist.getStatus());
    item.setFncgBpmTaskLstId(
        worklist.getTaskId() == null ? null : String.valueOf(worklist.getTaskId()));
    item.setFncgBpmPcesIntcId(
        worklist.getInstId() == null ? null : String.valueOf(worklist.getInstId()));

    return item;
  }


  private RunningWorkByCorrKeyResponseItem toRunningWorkByCorrKeyItem(
    String loanPcesMgmtNo,
    ProcessInstanceEntity processInstance,
    WorklistEntity workItem,
    String resultMessage) {
    RunningWorkByCorrKeyResponseItem item = new RunningWorkByCorrKeyResponseItem();
    item.setLoanPcesMgmtNo(loanPcesMgmtNo);
    item.setPrcsRsltCntn(resultMessage);

    if (processInstance != null) {
      item.setPrgsSttsNm(processInstance.getStatus());
    }
    if (workItem != null) {
      item.setFncgBpmTaskTrcgNm(workItem.getTrcTag());
      item.setFncgBpmUworSttsCntn(workItem.getStatus());
      item.setHndrEmnb(workItem.getEndpoint());
      item.setApvlYn(toYn(workItem.getApvlYn()));
      item.setImgeScanYn(toYn(workItem.getImgeScanYn()));
      item.setEvntNm(resolveEventType(workItem));
    }

    return item;
  }

  /** 진행중 단위업무 Activity 의 단일 EventSynchronization.eventType */
  private String resolveEventType(WorklistEntity workItem) {
    if (workItem == null || workItem.getTrcTag() == null || workItem.getDefId() == null) {
      return null;
    }
    try {
      ProcessDefinition definition = (ProcessDefinition) definitionService
          .getDefinition(workItem.getDefId(), workItem.getDefVerId());
      if (definition == null) {
        return null;
      }
      Activity activity = definition.getActivity(workItem.getTrcTag());
      if (activity == null) {
        return null;
      }
      EventSynchronization sync = activity.getEventSynchronization();
      return sync == null ? null : sync.getEventType();
    } catch (Exception e) {
      return null;
    }
  }

  private static String toYn(Boolean value) {
    return value == null ? "N" : value ? "Y" : "N";
  }

  private static Long parseNextKey(String nextKey) {
    return parseNextKey(nextKey, "fncgBpmTaskLstId");
  }

  private static Long parseNextKey(String nextKey, String fieldName) {
    String value = trimToNull(nextKey);
    if (value == null) {
      return null;
    }
    try {
      long id = Long.parseLong(value);
      if (id <= 0) {
        throw new NumberFormatException("nextKey must be positive");
      }
      return id;
    } catch (NumberFormatException exception) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "nextKey must be a positive " + fieldName,
          exception);
    }
  }

  private static int normalizePageSize(Integer pageSize) {
    if (pageSize == null) {
      return DEFAULT_PAGE_SIZE;
    }
    return Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
  }

  /**
   * 나의 할일 검색 요청 정규화.
   * <ul>
   *   <li>{@code pageSize}: 없으면 {@link #DEFAULT_PAGE_SIZE} (1~{@link #MAX_PAGE_SIZE})</li>
   *   <li>날짜({@code starDate}/{@code endDate}, {@code hopeStarDate}/{@code hopeEndDate}):
   *       없으면 기간 제한 없음, 있으면 해당 범위만 필터</li>
   * </ul>
   */
  private static MyTodoRequest normalizeMyTodoRequest(MyTodoRequest request) {
    MyTodoRequest normalized = request == null ? new MyTodoRequest() : request;
    normalized.setPageSize(normalizePageSize(normalized.getPageSize()));
    return normalized;
  }

  /**
   * 나의 진행 검색 요청 정규화.
   * <ul>
   *   <li>{@code pageSize}: 없으면 {@link #DEFAULT_PAGE_SIZE} (1~{@link #MAX_PAGE_SIZE})</li>
   *   <li>날짜({@code rqstStarDate}/{@code rqstEndDate}): 없으면 기간 제한 없음, 있으면 해당 범위만 필터</li>
   * </ul>
   */
  private static MyProgressRequest normalizeMyProgressRequest(MyProgressRequest request) {
    MyProgressRequest normalized = request == null ? new MyProgressRequest() : request;
    normalized.setPageSize(normalizePageSize(normalized.getPageSize()));
    return normalized;
  }

  /**
   * 조직 진행 검색 요청 정규화.
   * <ul>
   *   <li>{@code rqstDvsnCode}: 없으면 {@code N} (진행기관)</li>
   *   <li>{@code pageSize}: 없으면 {@link #DEFAULT_PAGE_SIZE} (1~{@link #MAX_PAGE_SIZE})</li>
   *   <li>날짜: 둘 다 없으면 (오늘-30일)~오늘 /
   *       시작만 없으면 종료-30일 / 종료만 없으면 시작+30일</li>
   * </ul>
   */
  private static OrgRunningRequest normalizeOrgRunningRequest(OrgRunningRequest request) {
    OrgRunningRequest normalized = request == null ? new OrgRunningRequest() : request;

    if (trimToNull(normalized.getRqstDvsnCode()) == null) {
      normalized.setRqstDvsnCode(DEFAULT_RQST_DVSN_CODE);
    }

    normalized.setPageSize(normalizePageSize(normalized.getPageSize()));

    Date start = normalized.getRqstStarDate();
    Date end = normalized.getRqstEndDate();
    if (start == null && end == null) {
      end = new Date();
      start = plusDays(end, -DEFAULT_DATE_RANGE_DAYS);
    } else if (start == null) {
      start = plusDays(end, -DEFAULT_DATE_RANGE_DAYS);
    } else if (end == null) {
      end = plusDays(start, DEFAULT_DATE_RANGE_DAYS);
    }
    normalized.setRqstStarDate(start);
    normalized.setRqstEndDate(end);
    return normalized;
  }

  private static OrgCompletedRequest normalizeOrgCompletedRequest(OrgCompletedRequest request) {
    OrgCompletedRequest normalized = request == null ? new OrgCompletedRequest() : request;
    normalized.setPageSize(normalizePageSize(normalized.getPageSize()));

    Date start = normalized.getRqstStarDate();
    Date end = normalized.getRqstEndDate();
    if (start == null && end == null) {
      end = new Date();
      start = plusDays(end, -DEFAULT_DATE_RANGE_DAYS);
    } else if (start == null) {
      start = plusDays(end, -DEFAULT_DATE_RANGE_DAYS);
    } else if (end == null) {
      end = plusDays(start, DEFAULT_DATE_RANGE_DAYS);
    }
    normalized.setRqstStarDate(start);
    normalized.setRqstEndDate(end);
    return normalized;
  }


  private static Date plusDays(Date value, int days) {
    Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Seoul"));
    calendar.setTime(value);
    calendar.add(Calendar.DAY_OF_MONTH, days);
    return calendar.getTime();
  }

  /**
   * worklist.tool 앞의 {@code urlHandler:} / {@code urlHandler} 접두어를 제거해 화면 URL만 남긴다.
   * 예: {@code urlHandler:https://a} → {@code https://a}, {@code urlHandler} → null
   */
  private static String toScrnUrlAddr(String tool) {
    String value = trimToNull(tool);
    if (value == null) {
      return null;
    }
    if (value.startsWith("urlHandler:")) {
      return trimToNull(value.substring("urlHandler:".length()));
    }
    if (value.startsWith("urlHandler")) {
      return trimToNull(value.substring("urlHandler".length()));
    }
    return value;
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
