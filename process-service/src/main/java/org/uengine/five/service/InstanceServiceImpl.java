package org.uengine.five.service;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.Serializable;
import java.io.StringWriter;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.data.rest.webmvc.ResourceNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;
import org.uengine.contexts.FileContext;
import org.uengine.contexts.HtmlFormContext;
import org.uengine.five.lifecycle.BpmLifecycleService;
import org.uengine.five.ProcessServiceApplication;
import org.uengine.five.dto.InstanceResource;
import org.uengine.five.dto.Message;
import org.uengine.five.dto.ProcessExecutionCommand;
import org.uengine.five.dto.StartAndCompleteCommand;
import org.uengine.five.dto.TaskReturnAvailability;
import org.uengine.five.dto.TaskReturnCandidate;
import org.uengine.five.dto.TaskReturnCommand;
import org.uengine.five.dto.TaskReturnResult;
import org.uengine.five.dto.TaskSkipAvailability;
import org.uengine.five.dto.TaskSkipCommand;
import org.uengine.five.dto.TaskSkipResult;
import org.uengine.five.dto.WorkItemResource;
import org.uengine.five.dto.RoleMappingCommand;
import org.uengine.five.audit.AuditEvent;
import org.uengine.five.entity.EventMappingEntity;
import org.uengine.five.entity.ProcessInstanceEntity;
import org.uengine.five.entity.ServiceEndpointEntity;
import org.uengine.five.entity.WorklistEntity;
import org.uengine.five.framework.ProcessTransactionContext;
import org.uengine.five.framework.ProcessTransactional;
import org.uengine.five.overriding.IAMRoleResolutionContext;
import org.uengine.five.overriding.JPAProcessInstance;
import org.uengine.five.repository.EventMappingRepository;
import org.uengine.five.repository.ProcessInstanceRepository;
import org.uengine.five.repository.ServiceEndpointRepository;
import org.uengine.five.repository.WorklistRepository;
import org.uengine.five.businessrule.BusinessRuleStore;
import org.uengine.five.businessrule.BusinessRuleEvaluator;
import org.uengine.five.scenario.RunResult;
import org.uengine.five.scenario.Scenario;
import org.uengine.five.scenario.ScenarioController;
import org.uengine.five.serializers.BpmnXMLParser;
import org.uengine.five.spring.SecurityAwareServletFilter;
import org.uengine.hwlife.overriding.ProcessInstanceAttributeMapper;
import org.uengine.kernel.AbstractProcessInstance;
import org.uengine.kernel.Activity;
import org.uengine.kernel.ActivityInstanceContext;
import org.uengine.kernel.KeyedParameter;
import org.uengine.kernel.ResultPayload;
import org.uengine.kernel.DefaultProcessInstance;
import org.uengine.kernel.DeployFilter;
import org.uengine.kernel.ExecutionScopeContext;
import org.uengine.kernel.FormActivity;
import org.uengine.kernel.GlobalContext;
import org.uengine.kernel.HumanActivity;
import org.uengine.kernel.ParameterContext;
import org.uengine.kernel.ProcessDefinition;
import org.uengine.kernel.ProcessInstance;
import org.uengine.kernel.ProcessVariable;
import org.uengine.kernel.ReceiveActivity;
import org.uengine.kernel.Role;
import org.uengine.kernel.RoleMapping;
import org.uengine.kernel.TaskSkipAnalyzer;
import org.uengine.kernel.UEngineException;
import org.uengine.kernel.ValidationContext;
import org.uengine.contexts.UserContext;
import org.uengine.kernel.Condition;
import org.uengine.kernel.Evaluate;
import org.uengine.kernel.bpmn.CatchingRestMessageEvent;
import org.uengine.kernel.bpmn.Event;
import org.uengine.kernel.bpmn.Gateway;
import org.uengine.kernel.bpmn.SendTask;
import org.uengine.kernel.bpmn.SequenceFlow;
import org.uengine.kernel.bpmn.SignalEventInstance;
import org.uengine.kernel.bpmn.SignalIntermediateCatchEvent;
import org.uengine.kernel.bpmn.SubProcess;
import org.uengine.modeling.resource.ContainerResource;
import org.uengine.modeling.resource.DefaultResource;
import org.uengine.modeling.resource.IContainer;
import org.uengine.modeling.resource.IResource;
import org.uengine.modeling.resource.ResourceManager;
import org.uengine.processmanager.DefinitionServiceLocal;
import org.uengine.five.deploy.VersionedBpmnFiles;
import org.uengine.util.UEngineUtil;
import org.uengine.webservices.worklist.DefaultWorkList;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.fasterxml.jackson.databind.node.ValueNode;

/**
 * Created by uengine on 2017. 8. 9..
 *
 * Implementation Principles:
 * - REST Maturity Level : 2
 * - Not using old uEngine ProcessManagerBean, this replaces the
 * ProcessManagerBean
 * - ResourceManager and CachedResourceManager will be used for definition
 * caching (Not to use the old DefinitionFactory)
 * - json must be Typed JSON to enable object polymorphism - need to change the
 * jackson engine. TODO: accept? typed json is sometimes hard to read
 */
@RestController
@CrossOrigin(origins = "*")
@Service
public class InstanceServiceImpl implements InstanceService {

    private static final Logger log = LoggerFactory.getLogger(InstanceServiceImpl.class);
    private static final String SIMULATION_EVENT_SCOPE = "__simulationEvent";

    @Autowired
    DefinitionServiceUtil definitionService;

    @Autowired
    ResourceManager resourceManager;

    @Autowired
    DefinitionServiceLocal definitionServiceLocal;

    @Autowired
    ApplicationContext applicationContext;

    @Autowired
    WorklistRepository worklistRepository;

    @Autowired
    WorkItemAssignmentStateService assignmentStateService;

    @Autowired(required = false)
    BpmLifecycleService bpmLifecycleService;

    @Autowired
    EventMappingRepository eventMappingRepository;

    @Autowired
    ProcessInstanceAttributeMapper processInstanceAttributeMapper;

    @Autowired
    private ApplicationContext context;

    @Autowired
    BusinessRuleStore businessRuleStore;

    @Autowired
    BusinessRuleEvaluator businessRuleEvaluator;

    @Autowired
    ScenarioController scenarioController;

    // @Autowired(required = false)
    // InstanceAuditRecorder instanceAuditRecorder;

    static ObjectMapper objectMapper = BpmnXMLParser.createTypedJsonObjectMapper();
    static ObjectMapper arrayObjectMapper = BpmnXMLParser.createTypedJsonArrayObjectMapper();
    static ObjectMapper plainObjectMapper = new ObjectMapper();

    /**
     * Map을 JSON으로 안전하게 직렬화 가능한 Map으로 변환.
     * HTTP 응답에서 parameterValues의 key가 누락되지 않고 프론트와 동일하게 나오도록 보장.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> toJsonFriendlyMap(Map<String, Object> map) {
        if (map == null)
            return new LinkedHashMap<>();
        try {
            String json = plainObjectMapper.writeValueAsString(map);
            return plainObjectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
                    result.put(key, value);
                } else if (value instanceof Map) {
                    result.put(key, toJsonFriendlyMap((Map<String, Object>) value));
                } else if (value instanceof List) {
                    result.put(key, toJsonFriendlyList((List<?>) value));
                } else {
                    try {
                        result.put(key,
                                plainObjectMapper.readValue(plainObjectMapper.writeValueAsString(value), Object.class));
                    } catch (Exception ex) {
                        result.put(key, value != null ? value.toString() : null);
                    }
                }
            }
            return result;
        }
    }

    private static List<Object> toJsonFriendlyList(List<?> list) {
        if (list == null)
            return new ArrayList<>();
        List<Object> result = new ArrayList<>();
        for (Object item : list) {
            if (item == null || item instanceof String || item instanceof Number || item instanceof Boolean) {
                result.add(item);
            } else if (item instanceof Map) {
                result.add(toJsonFriendlyMap((Map<String, Object>) item));
            } else if (item instanceof List) {
                result.add(toJsonFriendlyList((List<?>) item));
            } else {
                try {
                    result.add(plainObjectMapper.readValue(plainObjectMapper.writeValueAsString(item), Object.class));
                } catch (Exception e) {
                    result.add(item != null ? item.toString() : null);
                }
            }
        }
        return result;
    }

    // ----------------- execution services -------------------- //
    @RequestMapping(value = "/instance", consumes = "application/json;charset=UTF-8", method = { RequestMethod.POST,
            RequestMethod.PUT }, produces = "application/json;charset=UTF-8")
    @Transactional(rollbackFor = { Exception.class })
    @ProcessTransactional
    public InstanceResource start(@RequestBody ProcessExecutionCommand command) throws Exception {

        String simulationActor = UserContext.getThreadLocalInstance().getUserId();
        // FIXME: remove me
        String userId = SecurityAwareServletFilter.getUserId();
        GlobalContext.setUserId(userId);

        boolean simulation = command.getSimulation();
        String filePath = command.getProcessDefinitionId();
        String corrKeyValue = command.getCorrelationKeyValue();
        String group = command.getGroup();
        String definitionXml = simulation ? command.getDefinitionXml() : null;

        Object definition;
        try {
            if (definitionXml != null && !definitionXml.isEmpty()) {
                ProcessDefinition parsed = new BpmnXMLParser().parse(definitionXml);
                if (filePath != null && !filePath.isEmpty()) {
                    parsed.setId(filePath);
                    if (parsed.getName() == null) {
                        parsed.setName(filePath);
                    }
                }
                definition = parsed;
            } else {
                String defPath = java.net.URLDecoder.decode(filePath, "UTF-8");
                if (simulation) {
                    definition = definitionService.getDefinition(defPath, null); // if simulation time, use the version
                } else {
                    String version = findHighestNumberedFileName(defPath);
                    definition = definitionService.getDefinition(defPath, version);
                }
            }
            // under construction
        } catch (ResponseStatusException e) {
            throw e;
        } catch (ClassNotFoundException cnfe) {
            // ClassNotFoundException을 처리하고, 500 Internal Server Error 반환
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Class not found", cnfe);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getCause().toString(), e);
        }

        if (definition instanceof ProcessDefinition) {
            ProcessDefinition processDefinition = (ProcessDefinition) definition;
            org.uengine.five.dto.ProcessVariableValue[] processVariableValues = command.getProcessVariableValues();
            Serializable[] startupValues = prepareStartupValues(processDefinition, processVariableValues,
                    simulation || command.isParseStartupInputs());

            ExecutionRecords.begin(simulation);
            try {
                // org.uengine.kernel.ProcessInstance instance =
                // AbstractProcessInstance.create(processDefinition, command.getInstanceName(),
                // null);

                org.uengine.kernel.ProcessInstance instance = AbstractProcessInstance.create(processDefinition,
                        processDefinition.getName(), null);
                // invokeActivityFilters(null, instance);

                org.uengine.five.dto.RoleMapping[] roleMappings = command.getRoleMappings();
                if (roleMappings != null) {
                    for (org.uengine.five.dto.RoleMapping roleMapping : roleMappings) {
                        instance.putRoleMapping(roleMapping.getName(), roleMapping.toKernelRoleMapping());
                    }
                }
                if (group != null) {
                    RoleMapping groupRoleMapping = RoleMapping.create();
                    groupRoleMapping.setName("group");
                    groupRoleMapping.setGroupName(group);
                    instance.putRoleMapping("group", groupRoleMapping);
                }

                if (corrKeyValue != null) {
                    ((JPAProcessInstance) instance).getProcessInstanceEntity().setCorrKey(corrKeyValue);
                }

                if (processVariableValues != null) {
                    for (int i = 0; i < processVariableValues.length; i++) {
                        String name = processVariableValues[i].getName();
                        if (name == null)
                            continue;
                        instance.set("", name, startupValues[i]);
                    }
                }

                // 시작이벤트가 외부 이벤트로 트리거된 경우 mappingContext 를 페이로드 대상으로 실행한다.
                // execute() 이전에 처리해야 첫 활동(예: UserTask_1)의 lane 해석이 결과를 받아간다.
                java.util.Map<String, Object> startEventPayload = command.getStartEventPayload();
                log.info("[BPM] start(): startEventPayload null={} size={}", startEventPayload == null,
                        startEventPayload == null ? 0 : startEventPayload.size());
                if (startEventPayload != null && !startEventPayload.isEmpty()) {
                    processInstanceAttributeMapper.apply(
                            ((JPAProcessInstance) instance).getProcessInstanceEntity(),
                            startEventPayload);
                    if (instance instanceof org.uengine.kernel.DefaultProcessInstance) {
                        ((org.uengine.kernel.DefaultProcessInstance) instance).setEventInitiated(true);
                    }
                    applyStartEventMapping(instance, processDefinition, startEventPayload);
                }

                ((JPAProcessInstance) instance).getProcessInstanceEntity().setDefVerId(processDefinition.getVersion());
                if (simulation) {
                    instance.setProperty(SIMULATION_EVENT_SCOPE, DefaultProcessInstance.SIMULATIONPROCESS,
                            simulationActor);
                }
                // instance.setDefinitionVersionId(processDefinition.getVersion());
                executeWithInitiationPermission(instance, simulation);
                if (definitionXml != null && !definitionXml.isEmpty()) {
                    TestDefinitionRegistry.put(instance.getInstanceId(), processDefinition);
                    executionRecords(Long.valueOf(instance.getInstanceId())).saveDefinitionXml(definitionXml);
                }
                try {
                    return new InstanceResource(instance);
                } catch (Exception linkEx) {
                    InstanceResource minimal = new InstanceResource();
                    minimal.setInstanceId(instance.getInstanceId());
                    minimal.setName(instance.getName());
                    minimal.setStatus(instance.getStatus());
                    return minimal;
                }
            } catch (Exception e) {
                e.printStackTrace();
                if (isInitiationPermissionFailure(e)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "The current user does not have permission to start this process.", e);
                }
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Error executing process instance: " + e.getMessage(), e);
            }
        }
        return null;
    }

    private static Serializable[] prepareStartupValues(ProcessDefinition definition,
            org.uengine.five.dto.ProcessVariableValue[] variables, boolean parseStartupInputs) {
        if (variables == null) return new Serializable[0];
        Serializable[] values = new Serializable[variables.length];
        for (int i = 0; i < variables.length; i++) {
            org.uengine.five.dto.ProcessVariableValue variable = variables[i];
            String name = variable.getName();
            if (name == null) continue;
            Serializable[] supplied = variable.getValues();
            Serializable value = supplied != null && supplied.length > 0 ? supplied[0] : null;
            ProcessVariable declared = parseStartupInputs && value instanceof String ? definition.getProcessVariable(name) : null;
            values[i] = declared != null && name.equalsIgnoreCase(declared.getName())
                    ? convertSimulationStartupValue(declared, value) : value;
        }
        return values;
    }

    static Serializable convertSimulationStartupValue(ProcessVariable variable, Serializable value) {
        if (variable == null || !(value instanceof String input)) return value;
        Class<?> type = variable.getType();
        try {
            if (type == Date.class) {
                return Date.from(LocalDate.parse(input).atStartOfDay().toInstant(ZoneOffset.UTC));
            }
            if (type == FileContext.class) {
                for (String part : input.split("/", -1)) {
                    if (part.isBlank() || part.endsWith(".") || !part.equals(part.strip())
                            || part.contains(":") || part.contains("\\") || part.chars().anyMatch(Character::isISOControl)) {
                        throw new IllegalArgumentException("기존 파일의 상대 경로를 입력하세요.");
                    }
                }
                FileContext attachment = new FileContext();
                attachment.setPath(input);
                return attachment;
            }
            if (type == FormActivity.class || type == HtmlFormContext.class) {
                JsonNode json = plainObjectMapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(input);
                if (json == null || !json.isObject() || json.findValue("_type") != null) {
                    throw new IllegalArgumentException("폼 필드값을 JSON 객체로 입력하세요.");
                }
                Map<String, Serializable> fields = new LinkedHashMap<>();
                HtmlFormContext form = new HtmlFormContext();
                if (variable.getDefaultValue() instanceof HtmlFormContext defaultForm) {
                    form.setFormDefId(defaultForm.getFormDefId());
                    form.setFilePath(defaultForm.getFilePath());
                    fields.putAll(defaultForm.getValueMap());
                }
                fields.putAll(plainObjectMapper.convertValue(json, new TypeReference<Map<String, Serializable>>() {}));
                form.setValueMap(fields);
                return form;
            }
            return value;
        } catch (Exception error) {
            String message = type == Date.class ? "날짜를 YYYY-MM-DD 형식으로 입력하세요."
                    : type == FileContext.class ? "기존 파일의 상대 경로를 입력하세요."
                    : "폼 필드값을 JSON 객체로 입력하세요.";
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, variable.getName() + ": " + message, error);
        }
    }

    static boolean isInitiationPermissionFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.contains("not permitted to initiate this process")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 시작이벤트의 eventSynchronization.mappingContext 를 페이로드 대상으로 실행해서
     * 결과를 instance 의 bean property 로 설정한다. (예: [lanes].관리자 ← JsonBuild({group, role}))
     * ReceiveActivity.mappingOut 과 동일한 동작을 시작 시점에 수행하는 것.
     * instance.execute() 이전에 호출돼야 첫 활동의 lane 해석이 결과를 받아간다.
     */
    private org.uengine.kernel.Activity findStartEvent(org.uengine.kernel.Activity root) {
        if (root instanceof org.uengine.kernel.bpmn.StartEvent
                && !(root instanceof org.uengine.kernel.bpmn.EndEvent)) return root;
        if (root instanceof org.uengine.kernel.ComplexActivity) {
            java.util.List<org.uengine.kernel.Activity> children =
                    ((org.uengine.kernel.ComplexActivity) root).getChildActivities();
            if (children != null) {
                for (org.uengine.kernel.Activity child : children) {
                    org.uengine.kernel.Activity found = findStartEvent(child);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    private void applyStartEventMapping(org.uengine.kernel.ProcessInstance instance,
            ProcessDefinition def, java.util.Map<String, Object> payload) {
        try {
            org.uengine.kernel.Activity startActivity = findStartEvent(def);
            if (startActivity == null) {
                log.warn("[BPM] applyStartEventMapping: no StartEvent found in definition");
                return;
            }
            log.info("[BPM] applyStartEventMapping: startActivity={} tracingTag={}",
                    startActivity.getClass().getName(), startActivity.getTracingTag());

            org.uengine.contexts.EventSynchronization sync = startActivity.getEventSynchronization();
            log.info("[BPM] applyStartEventMapping: sync null={}, mappingContext null={}, elements null={}",
                    sync == null,
                    sync == null || sync.getMappingContext() == null,
                    sync == null || sync.getMappingContext() == null
                            || sync.getMappingContext().getMappingElements() == null);
            if (sync == null || sync.getMappingContext() == null
                    || sync.getMappingContext().getMappingElements() == null) return;

            org.uengine.kernel.ParameterContext[] elements = sync.getMappingContext().getMappingElements();
            for (org.uengine.kernel.ParameterContext param : elements) {
                if (param == null || param.getArgument() == null) continue;
                String target = param.getArgument().getText();
                if (target == null || target.isEmpty()) continue;

                Object value = null;
                if (param.getTransformerMapping() != null) {
                    java.util.Map<String, Object> options = new java.util.HashMap<>();
                    options.put(org.uengine.processdesigner.mapper.Transformer.OPTION_KEY_OUTPUT_ARGUMENT,
                            param.getTransformerMapping().getLinkedArgumentName());
                    options.put(org.uengine.processdesigner.mapper.Transformer.OPTION_KEY_FORM_FIELD_NAME, target);
                    value = param.getTransformerMapping().getTransformer().letTransform(instance, options, payload);
                } else if (param.getVariable() != null) {
                    String src = param.getVariable().getName();
                    if (src != null && src.startsWith("[Arguments].")) {
                        value = payload.get(src.substring("[Arguments].".length()));
                    }
                }

                if (value != null) {
                    instance.setBeanProperty(target, (java.io.Serializable) value);
                }
            }
            log.info("[BPM] Applied start event mappingContext (#{} elements)", elements.length);
        } catch (Exception e) {
            log.warn("[BPM] Failed to apply start event mapping: {}", e.getMessage());
        }
    }

    public void requireExecutionArchive(ProcessInstanceEntity entity) throws Exception {
        if (entity == null || !Activity.STATUS_RUNNING.equalsIgnoreCase(entity.getStatus())
                || ProcessTransactionContext.isFileSimulationId(entity.getInstId())) return;
        String version = entity.getDefVerId();
        if (!VersionedBpmnFiles.isDotSeparatedNumericVersion(version)) return;
        String id = entity.getDefId();
        String file = id.endsWith(".bpmn") ? id : id + ".bpmn";
        if (resourceManager.exists(new DefaultResource("/archive/" + file + "/" + version + ".bpmn"))) return;

        log.warn("[BPM] Execution archive not found: instId={}, defId={}, defVerId={}", entity.getInstId(), id, version);
        throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Process definition [" + id + "] version [" + version + "] not found for instance ["
                        + entity.getInstId() + "]. Import or restore the original version file.");
    }

    private String findHighestNumberedFileName(String defPath) throws Exception {
        String version = definitionServiceLocal.findLatestArchiveVersion(defPath);
        if (version == null) {
            log.warn("[BPM] No numeric archive version found: defId={}", defPath);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "No numeric version found for process definition [" + defPath
                            + "]. Save the process at least once to create a version, then retry.");
        }
        return version;
    }

    @RequestMapping(value = "/instance/{instanceId}/stop", method = RequestMethod.POST)
    @ProcessTransactional
    public InstanceResource stop(@PathVariable("instanceId") String instanceId) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        if (instance.isRunning(""))
            instance.stop();

        return new InstanceResource(instance);
    }

    // 단위 테스트 격리 실행 후 임시 인스턴스 cleanup용 — entity 로드/수정 없이 직접 삭제.
    // 의도적으로 stop()/getProcessInstanceLocal()을 호출하지 않음:
    //   같은 트랜잭션에서 entity를 dirty 상태로 로드한 뒤 삭제하면 후처리 merge 단계에서
    //   ObjectDeletedException 발생. simulation 모드 인스턴스는 putWorkItemComplete가 이미
    //   롤백되어 추가 stop이 불필요.
    @RequestMapping(value = "/instance/{instanceId}", method = RequestMethod.DELETE, produces = "application/json;charset=UTF-8")
    @Transactional
    @ProcessTransactional
    public void deleteInstance(@PathVariable("instanceId") String instanceId) throws Exception {
        Long instId;
        try {
            instId = Long.parseLong(instanceId);
        } catch (NumberFormatException e) {
            return;
        }
        executionRecords(instId).delete();
        TestDefinitionRegistry.remove(instanceId);
    }

    @RequestMapping(value = "/instance/{instanceId}/delete", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @Transactional
    @ProcessTransactional
    public void deleteInstancePost(@PathVariable("instanceId") String instanceId) throws Exception {
        deleteInstance(instanceId);
    }

    @RequestMapping(value = "/instance/{instanceId}/suspend", method = RequestMethod.POST)
    @ProcessTransactional
    public InstanceResource suspend(@PathVariable("instanceId") String instanceId) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        if (instance.isRunning("")) {
            List<ActivityInstanceContext> runningContexts = instance.getCurrentRunningActivitiesDeeply();

            for (ActivityInstanceContext runningContext : runningContexts) {

                runningContext.getActivity().suspend(runningContext.getInstance());

            }
        }

        return new InstanceResource(instance);
    }

    @RequestMapping(value = "/instance/{instanceId}/resume", method = RequestMethod.POST)
    @ProcessTransactional
    public InstanceResource resume(@PathVariable("instanceId") String instanceId) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        if (instance.isRunning("")) {
            List<ActivityInstanceContext> suspendedContexts = instance.getActivitiesDeeply(Activity.STATUS_SUSPENDED);

            for (ActivityInstanceContext runningContext : suspendedContexts) {

                runningContext.getActivity().resume(runningContext.getInstance());

            }
        }

        return new InstanceResource(instance);
    }

    @RequestMapping(value = "/instance/{instanceId}", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public InstanceResource getInstance(@PathVariable("instanceId") String instanceId) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        if (instance == null)
            throw new ResourceNotFoundException(); // make 404 error
        InstanceResource ir = new InstanceResource(instance);
        ir.setDefVer(instance.getProcessDefinition().getVersion());
        return ir;
    }

    @RequestMapping(value = "/instance/{instanceId}/eventList")
    @ProcessTransactional(readOnly = true)
    public Vector getEventList(@PathVariable("instanceId") String instanceId) throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        Vector<Map<String, String>> eventList = new Vector<>();
        if (isSimulationEventOwner(instance)) {
            for (Object activity : instance.getProcessDefinition().getChildActivities()) {
                if (activity instanceof Event event && isWaitingSimulationEvent(instance, event)) {
                    eventList.add(Map.of("tracingTag", event.getTracingTag(), "name",
                            event.getName() == null ? event.getTracingTag() : event.getName(),
                            "type", event.getClass().getSimpleName().replace("Event", ""), "simulationEvent", "true"));
                }
            }
        }

        Vector messageListener = (Vector) instance.getMessageListeners("event");
        for (Object listener : messageListener) {
            String eventListener = (String) listener;
            if (eventList.stream().anyMatch(event -> eventListener.equals(event.get("tracingTag")))) continue;
            Activity act = instance.getProcessDefinition().getActivity(eventListener);
            if (!instance.getStatus(eventListener).equals("Running"))
                continue;
            String name = act.getName();
            Map<String, String> eventMap = new HashMap<>();
            eventMap.put("tracingTag", eventListener);
            eventMap.put("name", name);
            if (act instanceof Event) {
                Event event = (Event) act;
                eventMap.put("type", event.getClass().getSimpleName().replace("Event", ""));
            }
            eventList.add(eventMap);
        }

        return eventList;
    }

    private boolean isSimulationEventOwner(ProcessInstance instance) throws Exception {
        String actor = UserContext.getThreadLocalInstance().getUserId();
        return actor != null && actor.equals(instance.getProperty(SIMULATION_EVENT_SCOPE,
                DefaultProcessInstance.SIMULATIONPROCESS));
    }

    private boolean isWaitingSimulationEvent(ProcessInstance instance, Event event) throws Exception {
        if (event.getParentActivity() != instance.getProcessDefinition() || !instance.isRunning("")) return false;
        String attached = event.getAttachedToRef();
        if (attached != null) {
            return instance.isRunning(attached) && !instance.isCompleted(event.getTracingTag());
        }
        return event.isIntermediate() && instance.isRunning(event.getTracingTag());
    }

    /**
     * 프로세스를 특정 액티비티(태스크)까지 진행시켜, 해당 태스크가 Running 상태가 되도록 한다.
     * 목표 태스크가 Running이 되면 InstanceResource를 반환한다. 도달하지 못하면(프로세스 완료/타임아웃) 예외를 던진다.
     * ScenarioRunner.runUntilTarget과 동일한 방식으로 현재 액티비티를 완료/실행하며 목표에 도달할 때까지 진행한다.
     *
     * @param instanceId  프로세스 인스턴스 ID
     * @param tracingTag  목표 액티비티의 tracingTag (예: Activity_xxx)
     * @param body        (선택) payloadMapping(액티비티별 완료 시 넣을 값), maxAttempts(일반 30, 파일 시뮬레이션 128 기본)
     * @return 목표 태스크가 Running 상태일 때만 InstanceResource 반환
     */
    @RequestMapping(value = "/instance/{instanceId}/advance-to-activity/{tracingTag}", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8", produces = "application/json;charset=UTF-8")
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    public InstanceResource advanceToActivity(@PathVariable("instanceId") String instanceId,
            @PathVariable("tracingTag") String tracingTag,
            @RequestBody(required = false) Map<String, Object> body) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null)
            throw new ResourceNotFoundException();
        if (instance.getStatus("").equals(Activity.STATUS_COMPLETED))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Process already completed; cannot advance to activity " + tracingTag);

        @SuppressWarnings("unchecked")
        Map<String, Object> payloadMapping = (body != null && body.get("payloadMapping") instanceof Map)
                ? (Map<String, Object>) body.get("payloadMapping")
                : new HashMap<>();
        if (instance instanceof org.uengine.five.overriding.FileSimulationProcessInstance) {
            if (instance.getProcessDefinition().getActivity(tracingTag) == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "목표 업무를 찾을 수 없습니다: " + tracingTag);
            }
            var mover = new SimulationTargetAdvance(instance, tracingTag, new SimulationTargetAdvance.Operations() {
                @Override
                public ProcessInstance open(String id) throws Exception {
                    return getProcessInstanceLocal(id);
                }

                @Override
                public Map<String, Object> payload(String activityId) {
                    return getPayloadForActivity(payloadMapping, activityId);
                }
            });
            mover.advance(SimulationTargetAdvance.attempts(body == null ? null : body.get("maxAttempts")));
            return new InstanceResource(instance);
        }

        int maxAttempts = (body != null && body.get("maxAttempts") != null)
                ? ((Number) body.get("maxAttempts")).intValue()
                : 30;

        ProcessDefinition def = instance.getProcessDefinition();
        if (def.getActivity(tracingTag) == null)
            throw new IllegalArgumentException("Activity not found: " + tracingTag);

        int attempts = 0;
        while (attempts < maxAttempts) {
            if (instance.getStatus("").equals(Activity.STATUS_COMPLETED))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Process completed before reaching target activity " + tracingTag + "; target is not Running.");

            List<Activity> activities = instance.getCurrentRunningActivities();
            if (activities != null && !activities.isEmpty()) {
                Activity current = activities.get(0);
                String currentId = current.getTracingTag();
                if (currentId != null && currentId.equals(tracingTag)) {
                    if (Activity.STATUS_RUNNING.equals(instance.getStatus(tracingTag)))
                        return new InstanceResource(instance);
                }

                if (current instanceof ReceiveActivity) {
                    if (current instanceof HumanActivity) {
                        Map<String, Object> payload = getPayloadForActivity(payloadMapping, currentId);
                        try {
                            ((HumanActivity) current).fireReceived(instance, payload);
                        } catch (Exception ex) {
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                    "HumanActivity complete failed: " + currentId + " - " + ex.getMessage(), ex);
                        }
                    } else {
                        try {
                            instance.execute(currentId);
                        } catch (Exception ex) {
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                    "Execute failed: " + currentId + " - " + ex.getMessage(), ex);
                        }
                    }
                } else if (current instanceof Gateway) {
                    // 분기(Gateway)는 조건 평가 없이 목표 액티비티로 가는 플로우의 조건 변수만 설정 후 execute
                    setGatewayConditionForTarget(instance, current, tracingTag, def);
                    try {
                        instance.execute(currentId);
                    } catch (Exception ex) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Gateway execute failed: " + currentId + " - " + ex.getMessage(), ex);
                    }
                } else {
                    try {
                        instance.execute(currentId);
                    } catch (Exception ex) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Execute failed: " + currentId + " - " + ex.getMessage(), ex);
                    }
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Interrupted");
                }
            } else {
                // 현재 실행 중인 액티비티 없음 + 프로세스 Running → Gateway 완료 후 조건 미충족으로 다음이 안 떠 있는 경우.
                // 목표로 가는 모든 Gateway의 조건 변수 설정 후 목표 액티비티를 직접 execute.
                setAnyGatewayConditionForTarget(instance, def, tracingTag);
                try {
                    instance.execute(tracingTag);
                } catch (Exception ex) {
                    // execute 실패 시(이미 완료 등) 다음 루프에서 재시도
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Interrupted");
                }
            }
            attempts++;
        }

        throw new ResponseStatusException(HttpStatus.REQUEST_TIMEOUT,
                "Timeout: could not advance to activity " + tracingTag + "; target is not in Running state.");
    }

    /**
     * 정의 내 모든 Gateway 중 목표 액티비티로 가는 경로에 있는 것에 대해 조건 변수 설정.
     * getCurrentRunningActivities()가 비어 있을 때(Gateway 완료 후 다음 미시작) 사용.
     */
    @SuppressWarnings("unchecked")
    private void setAnyGatewayConditionForTarget(ProcessInstance instance, ProcessDefinition def, String targetTracingTag)
            throws Exception {
        java.util.Hashtable<String, Activity> whole = def.getWholeChildActivities();
        if (whole == null) return;
        for (Activity act : whole.values()) {
            if (act instanceof Gateway)
                setGatewayConditionForTarget(instance, act, targetTracingTag, def);
        }
    }

    /**
     * Gateway에서 목표 액티비티(tracingTag)로 가는 아웃고잉 플로우를 찾아,
     * 해당 플로우의 조건(Evaluate)이 있으면 조건 변수를 설정해 둔다. 조건을 무시하지 않고 목표 쪽으로 가도록 변수만 맞춘다.
     */
    private void setGatewayConditionForTarget(ProcessInstance instance, Activity gateway, String targetTracingTag,
            ProcessDefinition def) throws Exception {
        if (gateway.getOutgoingSequenceFlows() == null)
            return;
        for (SequenceFlow flow : gateway.getOutgoingSequenceFlows()) {
            if (flow.getTargetRef() == null)
                continue;
            if (!flowLeadsToTarget(def, flow.getTargetRef(), targetTracingTag, new HashSet<>()))
                continue;
            Condition cond = flow.getCondition();
            if (cond instanceof Evaluate) {
                Evaluate e = (Evaluate) cond;
                if (e.getKey() != null && !e.getKey().isEmpty())
                    instance.set("", e.getKey(), (Serializable) e.getValue());
            }
            return;
        }
    }

    private boolean flowLeadsToTarget(ProcessDefinition def, String activityId, String targetTracingTag, Set<String> visited) {
        if (activityId == null || activityId.equals(targetTracingTag))
            return true;
        if (visited.contains(activityId))
            return false;
        visited.add(activityId);
        Activity act = def.getActivity(activityId);
        if (act == null || act.getOutgoingSequenceFlows() == null)
            return false;
        for (SequenceFlow flow : act.getOutgoingSequenceFlows()) {
            if (flow.getTargetRef() != null && flowLeadsToTarget(def, flow.getTargetRef(), targetTracingTag, visited))
                return true;
        }
        return false;
    }

    private Map<String, Object> getPayloadForActivity(Map<String, Object> payloadMapping, String activityId) {
        if (payloadMapping == null || payloadMapping.isEmpty())
            return new HashMap<>();
        Object val = payloadMapping.get(activityId);
        if (val instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) val;
            return new HashMap<>(m);
        }
        return new HashMap<>(payloadMapping);
    }

    /**
     * 프로세스를 특정 액티비티(태스크)에서부터 실행한다.
     * ScenarioRunner의 startFromActivityId + execute(startFromId)와 동일. 변수 설정 후 해당 액티비티를 실행한다.
     *
     * @param instanceId 프로세스 인스턴스 ID
     * @param tracingTag 시작할 액티비티의 tracingTag
     * @param body       (선택) variables: 프로세스 변수 맵 (Given과 동일)
     */
    @RequestMapping(value = "/instance/{instanceId}/state/start-from-activity/{tracingTag}", method = RequestMethod.POST, consumes = "application/json;charset=UTF-8", produces = "application/json;charset=UTF-8")
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    public InstanceResource startFromActivity(@PathVariable("instanceId") String instanceId,
            @PathVariable("tracingTag") String tracingTag,
            @RequestBody(required = false) Map<String, Object> body) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null)
            throw new ResourceNotFoundException();
        ProcessDefinition def = instance.getProcessDefinition();
        Activity activity = def.getActivity(tracingTag);
        if (activity == null)
            throw new IllegalArgumentException("Activity not found: " + tracingTag);

        if (body != null && body.get("variables") instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> variables = (Map<String, Object>) body.get("variables");
            for (Map.Entry<String, Object> e : variables.entrySet())
                instance.set("", e.getKey(), (Serializable) e.getValue());
        }

        instance.execute(tracingTag);
        return new InstanceResource(instance);
    }

    @RequestMapping(value = "/instance/{instanceId}/activity/{tracingTag}/backToHere", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    public InstanceResource backToHere(@PathVariable("instanceId") String instanceId,
            @PathVariable("tracingTag") String tracingTag) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        String execScope = null;
        if (tracingTag.contains(":")) {
            execScope = tracingTag.split(":")[1];
            tracingTag = tracingTag.split(":")[0];
        }
        if (execScope != null) {
            instance.setExecutionScope(execScope);
        }

        instance.getProcessDefinition().getActivity(tracingTag).backToHere(instance);
        // System.out.println("**********************");
        // System.out.println("getInstanceId : " + instance.getInstanceId());
        // System.out.println("getExecutionScopeContext : " +
        // instance.getExecutionScopeContext());
        // System.out.println("**********************");
        // ProcessDefinition definition = instance.getProcessDefinition();
        // List<Activity> list = new ArrayList<Activity>();

        // Activity returningActivity = definition.getActivity(tracingTag);

        // // returningActivity.compensateToThis(instance);

        // definition.gatherPropagatedActivitiesOf(instance, returningActivity, list);

        // Activity proActiviy;
        // for (int i = list.size() - 1; i >= 0; i--) {
        // proActiviy = list.get(i);
        // // compensate
        // proActiviy.compensate(instance);
        // }

        // returningActivity.resume(instance);
        // /*
        // * ProcessDefinition extends FlowActivity 상속하고 있기 때문에,
        // * List list = new ArrayList();
        // * definition.gatherPropagatedActivitiesOf(instance,
        // * definition.getWholeChildActivity(tracingTag), list);
        // *
        // * list 를 역순으로 하여 발견된 각 activity 들에 대해 compensate() 호출
        // */

        return new InstanceResource(instance);
    }

    @GetMapping("/instance/{instanceId}/attributes")
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getInstanceAttributes(@PathVariable("instanceId") Long instanceId) {
        return instanceAttributeRows(processInstanceRepository.findById(instanceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Instance not found")));
    }

    @PostMapping("/instance/{instanceId}/attributes")
    @Transactional
    public List<Map<String, Object>> updateInstanceAttributes(@PathVariable("instanceId") Long instanceId,
            @RequestBody Map<String, JsonNode> changes) {
        if (changes == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Changes are required");
        Map<String, java.lang.reflect.Field> fields = instanceAttributeFields();
        Map<String, Object> converted = new LinkedHashMap<>();
        // Convert the entire patch before touching the managed entity.
        for (Map.Entry<String, JsonNode> entry : changes.entrySet()) {
            java.lang.reflect.Field field = fields.get(entry.getKey());
            if (field == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown instance attribute: " + entry.getKey());
            converted.put(entry.getKey(), parseInstanceAttribute(field, entry.getValue()));
        }
        ProcessInstanceEntity entity = processInstanceRepository.findById(instanceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Instance not found"));
        org.springframework.beans.BeanWrapper bean = new org.springframework.beans.BeanWrapperImpl(entity);
        converted.forEach(bean::setPropertyValue);
        processInstanceRepository.save(entity);
        return instanceAttributeRows(entity);
    }

    private Map<String, java.lang.reflect.Field> instanceAttributeFields() {
        Map<String, java.lang.reflect.Field> fields = new LinkedHashMap<>();
        for (java.lang.reflect.Field field : ProcessInstanceEntity.class.getDeclaredFields()) {
            Class<?> type = field.getType();
            java.beans.PropertyDescriptor property = org.springframework.beans.BeanUtils.getPropertyDescriptor(ProcessInstanceEntity.class, field.getName());
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
                    || field.getName().equals("variablesPath")
                    || field.isAnnotationPresent(jakarta.persistence.Id.class)
                    || field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonIgnore.class)
                    || field.isAnnotationPresent(jakarta.persistence.Transient.class)
                    || !(type == String.class || type == Long.class || type == long.class || type == boolean.class
                            || type == Boolean.class || Date.class.isAssignableFrom(type))
                    || property == null || property.getReadMethod() == null || property.getWriteMethod() == null) continue;
            fields.put(field.getName(), field);
        }
        return fields;
    }

    private int instanceAttributeLength(java.lang.reflect.Field field) {
        jakarta.persistence.Column column = field.getAnnotation(jakarta.persistence.Column.class);
        return column == null ? 255 : column.length();
    }

    private Object parseInstanceAttribute(java.lang.reflect.Field field, JsonNode value) {
        Class<?> type = field.getType();
        try {
            if (value == null || value.isNull()) {
                if (type.isPrimitive()) throw new IllegalArgumentException("null is not allowed");
                return null;
            }
            if (type == String.class && value.isTextual()
                    && value.textValue().codePointCount(0, value.textValue().length()) <= instanceAttributeLength(field)) return value.textValue();
            if ((type == boolean.class || type == Boolean.class) && value.isBoolean()) return value.booleanValue();
            if (type == Long.class || type == long.class) {
                if (value.isIntegralNumber() && value.canConvertToLong()) return value.longValue();
                if (value.isTextual() && value.textValue().matches("-?\\d+")) return Long.parseLong(value.textValue());
            }
            if (Date.class.isAssignableFrom(type)) {
                if (value.isIntegralNumber() && value.canConvertToLong()) return instanceAttributeDate(java.time.Instant.ofEpochMilli(value.longValue()));
                if (value.isTextual()) {
                    String text = value.textValue();
                    java.time.Instant instant = text.matches("\\d{4}-\\d{2}-\\d{2}")
                            ? java.time.LocalDate.parse(text).atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
                            : java.time.Instant.parse(text);
                    return instanceAttributeDate(instant);
                }
            }
        } catch (IllegalArgumentException | java.time.DateTimeException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid value for " + field.getName(), error);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid value for " + field.getName() + " (" + type.getSimpleName() + ")");
    }

    private Date instanceAttributeDate(java.time.Instant instant) {
        int year = instant.atOffset(java.time.ZoneOffset.UTC).getYear();
        if (year < 1 || year > 9999) throw new IllegalArgumentException("Date year must be between 1 and 9999");
        return Date.from(instant);
    }

    private List<Map<String, Object>> instanceAttributeRows(ProcessInstanceEntity entity) {
        org.springframework.beans.BeanWrapper bean = new org.springframework.beans.BeanWrapperImpl(entity);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (java.lang.reflect.Field field : instanceAttributeFields().values()) {
            Class<?> type = field.getType();
            Object value = bean.getPropertyValue(field.getName());
            if (value instanceof Long) value = value.toString();
            if (value instanceof Date) value = java.time.Instant.ofEpochMilli(((Date) value).getTime()).toString();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", field.getName());
            row.put("value", value);
            row.put("type", type.getSimpleName());
            row.put("nullable", !type.isPrimitive());
            if (type == String.class) row.put("maxLength", instanceAttributeLength(field));
            rows.add(row);
        }
        rows.sort(java.util.Comparator.comparing(row -> (String) row.get("key")));
        return rows;
    }

    @RequestMapping(value = "/instance/{instanceId}/variables", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public Map getProcessVariables(@PathVariable("instanceId") String instanceId) throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        // 여기서도 롤매핑이 들어가면 시리얼라이즈 에러가 나옴.
        Map variables = ((DefaultProcessInstance) instance).getVariables();

        // 저장 시점에 DB 상태가 인스턴스 파일에 동기화되므로, 여기서는 별도 동기화 불필요
        return variables;
    }

    @RequestMapping(value = "/instance/{instanceId}/status/{executionScope}", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public Map getActivitiesStatus(@PathVariable("instanceId") String instanceId,
            @PathVariable(value = "executionScope", required = false) String executionScope)
            throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        if (instance instanceof JPAProcessInstance jpa) {
            requireExecutionArchive(jpa.getProcessInstanceEntity());
        }
        Map variables = ((DefaultProcessInstance) instance).getVariables();
        Map<String, Object> filteredVariables = new HashMap<>();

        String execScope = (executionScope == null) ? "0" : executionScope;

        // tracingTag은 BPMN element id 그대로(UserTask_*, StartEvent_*, ServiceTask_* 등)이므로
        // prefix 화이트리스트 없이 ":_status:prop" 접미사로만 식별한다.
        String scopedSuffix = ":" + execScope + ":_status:prop";
        String unscopedSuffix = ":_status:prop";
        for (Object key : variables.keySet()) {
            if (!(key instanceof String)) continue;
            String keyStr = (String) key;

            String newKey = null;
            if (keyStr.endsWith(scopedSuffix)) {
                newKey = keyStr.substring(0, keyStr.length() - scopedSuffix.length());
            } else if (keyStr.endsWith(unscopedSuffix)) {
                newKey = keyStr.substring(0, keyStr.length() - unscopedSuffix.length());
                if (filteredVariables.containsKey(newKey)) continue; // scoped 우선
            } else {
                continue;
            }
            if (newKey.isEmpty()) continue; // ":_status:prop" 같은 빈 키 제외

            filteredVariables.put(newKey, variables.get(key));

            Activity activity = instance.getProcessDefinition().getActivity(newKey);
            if (activity != null) {
                System.out.println("Activity Name: " + activity.getName() + ", New Key: " + newKey
                        + ", Status: " + variables.get(key));
            }
        }
        variables = filteredVariables;

        return variables;

    }

    @RequestMapping(value = "/instance/{instanceId}/running", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public ResponseEntity<List<WorklistEntity>> getRunningTaskId(@PathVariable("instanceId") String instanceId)
            throws Exception {

        List<WorklistEntity> worklistEntity = findRunningWorkItems(Long.parseLong(instanceId));

        return ResponseEntity.ok(worklistEntity);
    }

    @RequestMapping(value = "/instance/{instanceId}/completed", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public ResponseEntity<List<WorklistEntity>> getCompletedTaskId(@PathVariable("instanceId") String instanceId)
            throws Exception {

        List<WorklistEntity> worklistEntity = executionRecords(Long.valueOf(instanceId)).forInstance();

        return ResponseEntity.ok(worklistEntity);
    }

    /**
     * 1) 인스턴스ID(루트 인스턴스ID)로 모든 태스크를 조회 (히스토리 표기 용도)
     * - 서브프로세스 태스크 포함(rootInstId 기준)
     */
    @RequestMapping(value = "/instance/{instanceId}/worklists", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public ResponseEntity<List<WorklistEntity>> getAllTasksByInstanceId(@PathVariable("instanceId") String instanceId) {
        List<WorklistEntity> tasks = executionRecords(Long.valueOf(instanceId)).forRoot();

        return ResponseEntity.ok(tasks);
    }

    @RequestMapping(value = "/instance/{instId}/variable/{varName}", method = RequestMethod.GET)
    @ProcessTransactional(readOnly = true)
    public Serializable getVariable(@PathVariable("instId") String instId, @PathVariable("varName") String varName)
            throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instId);
        return instance.get("", varName);
    }

    @RequestMapping(value = "/instance/{instId}/task/{taskId}/variable/{varName}", method = RequestMethod.GET)
    @ProcessTransactional(readOnly = true)
    public Serializable getVariableWithTaskId(@PathVariable("instId") String instId,
            @PathVariable("taskId") String taskId,
            @PathVariable("varName") String varName)
            throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instId);
        Serializable result = null;
        WorkItemResource workItem = getWorkItem(taskId);
        ExecutionScopeContext oldExecutionScopeContext = instance.getExecutionScopeContext();

        if (workItem.getWorklist().getExecScope() != null) {
            if (instance.getExecutionScopeContext() == null) {
                ExecutionScopeContext executionScopeContext = new ExecutionScopeContext();
                executionScopeContext.setExecutionScope(workItem.getWorklist().getExecScope());
                instance.setExecutionScopeContext(executionScopeContext);
            }
        }
        result = instance.get("", varName);
        instance.setExecutionScopeContext(oldExecutionScopeContext);
        return result;
    }

    @RequestMapping(value = "/instance/{instanceId}/variable/{varName}", method = RequestMethod.POST, produces = "application/json; charset=UTF-8")
    @ProcessTransactional
    public void setVariable(@PathVariable("instanceId") String instanceId, @PathVariable("varName") String varName,
            @RequestBody String json) throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        Serializable oldValue = null;
        try { oldValue = instance.get("", varName); } catch (Exception ignore) { }
        Serializable value = arrayObjectMapper.readValue(json, Serializable.class);
        instance.set("", varName, value);
        if (instance instanceof JPAProcessInstance jpa) {
            processInstanceAttributeMapper.applyOne(jpa.getProcessInstanceEntity(), varName, value);
        }
        // if (instanceAuditRecorder != null) instanceAuditRecorder.recordVariableChange(instance, varName, oldValue, value, null);
    }

    @RequestMapping(value = "/instance/{instanceId}/task/{taskId}/variable/{varName}", method = RequestMethod.POST, produces = "application/json; charset=UTF-8")
    @ProcessTransactional
    public void setVariableWithTaskId(@PathVariable("instanceId") String instanceId,
            @PathVariable("taskId") String taskId, @PathVariable("varName") String varName,
            @RequestBody String json) throws Exception {
        setVariableWithTaskId(instanceId, taskId, varName, json, null);
    }

    public void setVariableWithTaskId(String instanceId,
            String taskId, String varName,
            @RequestBody String json, WorkItemResource workItemResource) throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        WorkItemResource workItem = workItemResource != null ? workItemResource : getWorkItem(taskId);
        ExecutionScopeContext oldExecutionScopeContext = instance.getExecutionScopeContext();

        if (workItem.getWorklist() != null && workItem.getWorklist().getExecScope() != null) {
            if (instance.getExecutionScopeContext() == null) {
                ExecutionScopeContext executionScopeContext = new ExecutionScopeContext();
                executionScopeContext.setExecutionScope(workItem.getWorklist().getExecScope());
                instance.setExecutionScopeContext(executionScopeContext);
            }
        }
        Serializable oldValue = null;
        try { oldValue = instance.get("", varName); } catch (Exception ignore) { }
        Serializable value = arrayObjectMapper.readValue(json, Serializable.class);
        instance.set("", varName, value);
        instance.setExecutionScopeContext(oldExecutionScopeContext);
        // if (instanceAuditRecorder != null) instanceAuditRecorder.recordVariableChange(instance, varName, oldValue, value, taskId);
    }

    @RequestMapping(value = "/instance/{instanceId}/audit", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public List<AuditEvent> getInstanceAuditLog(
            @PathVariable("instanceId") String instanceId,
            @RequestParam(value = "limit", required = false, defaultValue = "500") int limit) {
        // if (instanceAuditRecorder == null) return List.of();
        Long rootInstId = null;
        try {
            rootInstId = Long.parseLong(instanceId);
        } catch (NumberFormatException e) {
            return List.of();
        }
        // return instanceAuditRecorder.listByRootInstanceId(rootInstId, limit > 0 ? limit : 500);
        return List.of();
    }

    @RequestMapping(value = "/instance/{instId}/role-mapping/{roleName}", method = RequestMethod.GET)
    public RoleMapping getRoleMapping(@PathVariable("instId") String instId, @PathVariable("roleName") String roleName)
            throws Exception {

        ProcessInstance instance = applicationContext.getBean(
                ProcessInstance.class,
                new Object[] {
                        null,
                        instId,
                        null
                });

        return instance.getRoleMapping(roleName);
    }

    // Spring Data rest 에서는 자동객체를 JSON으로 바인딩 해주지만, 원래 스프링에서는 리스폰스에 대해 스프링 프레임웤이 해석할
    // 수 있는 미디어타입을 xml 에 일일히 설정했었음.
    // produces 의 의미는. 리스폰스 헤더에 콘텐트타입을 설정해줌. 그래야 브라우저가 json 객체로 받아들인다.
    @RequestMapping(value = "/instance/{instanceId}/role-mapping/{roleName}", method = RequestMethod.POST, params = "!action", produces = "application/json; charset=UTF-8")
    @org.springframework.transaction.annotation.Transactional
    @ProcessTransactional
    public Object setRoleMapping(@PathVariable("instanceId") String instanceId,
            @PathVariable("roleName") String roleName, @RequestBody RoleMappingCommand roleMapping) throws Exception {

        ProcessInstance instance = applicationContext.getBean(
                ProcessInstance.class,
                new Object[] {
                        null,
                        instanceId,
                        null
                });
        RoleMapping existing = instance.getRoleMapping(roleName);
        RoleMapping rm = RoleMapping.create();
        rm.setName(roleName);
        if (roleMapping != null) {
            // endpoint, resourceName 은 null 도 의미 있는 값 ("선점 해제") 이라 그대로 적용
            rm.setEndpoint(roleMapping.getEndpoint());
            rm.setResourceName(roleMapping.getResourceName());
            // scope, groupName, assignType 은 미지정 시 기존 값 보존 (역할 해석 컨텍스트 유실 방지)
            rm.setScope(roleMapping.getScope() != null
                    ? roleMapping.getScope()
                    : (existing != null ? existing.getScope() : null));
            rm.setGroupName(roleMapping.getGroupName() != null
                    ? roleMapping.getGroupName()
                    : (existing != null ? existing.getGroupName() : null));
            rm.setAssignType(roleMapping.getAssignType() != null
                    ? roleMapping.getAssignType()
                    : (existing != null ? existing.getAssignType() : 0));
        }

        instance.putRoleMapping(roleName, rm);
        synchronizeAssignment(Long.valueOf(instanceId));

        return rm;
    }

    @RequestMapping(value = "/instance/{instanceId}/role-mapping/{roleName}", method = RequestMethod.POST, params = "action=update", produces = "application/json; charset=UTF-8")
    @org.springframework.transaction.annotation.Transactional
    @ProcessTransactional
    public Object updateRoleMappingPost(@PathVariable("instanceId") String instanceId,
            @PathVariable("roleName") String roleName, @RequestBody RoleMappingCommand roleMapping) throws Exception {
        return putRoleMapping(instanceId, roleName, roleMapping);
    }

    @RequestMapping(value = "/instance/{instanceId}/role-mapping/{roleName}", method = RequestMethod.PUT, produces = "application/json; charset=UTF-8")
    @org.springframework.transaction.annotation.Transactional
    @ProcessTransactional
    public Object putRoleMapping(@PathVariable("instanceId") String instanceId,
            @PathVariable("roleName") String roleName, @RequestBody RoleMappingCommand roleMapping) throws Exception {

        ProcessInstance instance = applicationContext.getBean(
                ProcessInstance.class,
                new Object[] {
                        null,
                        instanceId,
                        null
                });

        RoleMapping currentMapping = instance.getRoleMapping(roleName);
        if (currentMapping == null) {
            currentMapping = RoleMapping.create();
            currentMapping.setName(roleName);
        }
        if (roleMapping != null) {
            if (roleMapping.getEndpoint() != null) currentMapping.setEndpoint(roleMapping.getEndpoint());
            if (roleMapping.getResourceName() != null) currentMapping.setResourceName(roleMapping.getResourceName());
            if (roleMapping.getScope() != null) currentMapping.setScope(roleMapping.getScope());
            if (roleMapping.getGroupName() != null) currentMapping.setGroupName(roleMapping.getGroupName());
            if (roleMapping.getAssignType() != null) currentMapping.setAssignType(roleMapping.getAssignType());
        }

        // 영속화: putRoleMapping 이 setSourceValue 를 호출해 인스턴스 변수 dirty 마킹 → 트랜잭션 커밋 시 saveVariables.
        instance.putRoleMapping(roleName, currentMapping);

        // BPM_PROCINST.curr_ep 동기화 (POST/PUT 공용 헬퍼)
        synchronizeAssignment(Long.valueOf(instanceId));

        return currentMapping;
    }

    /**
     * use this rather ProcessManagerRemote.getProcessInstance() method instead
     * 
     * @param instanceId
     * @return
     */

    @GetMapping("/instance/{instanceId}")
    public ProcessInstance getProcessInstanceLocal(@PathVariable("instanceId") String instanceId) {
        try {
            ExecutionRecords.requireAccess(Long.valueOf(instanceId));
        } catch (NumberFormatException ignored) {
            // Preserve the existing instance loader's validation for nonnumeric IDs.
        }

        ProcessInstance instance = ProcessTransactionContext.getThreadLocalInstance()
                .getProcessInstanceInTransaction(instanceId);
        if (instance != null) {
            return instance;
        }
        instance = applicationContext.getBean(
                ProcessInstance.class,
                new Object[] { null, instanceId, null });
        return instance;

    }

    private ExecutionRecords.Records executionRecords(Long id) {
        return ExecutionRecords.forId(id, processInstanceRepository, worklistRepository);
    }

    private void synchronizeAssignment(Long instanceId) {
        ExecutionRecords.runDatabaseEffect(instanceId, () -> assignmentStateService.synchronize(instanceId));
    }

    private List<WorklistEntity> findRunningWorkItems(Long rootId) {
        return executionRecords(rootId).running();
    }

    private java.util.Optional<WorklistEntity> findExecutionWorkItem(Long taskId, boolean lock) {
        return executionRecords(taskId).workItem(lock);
    }

    final static String SERVICES_ROOT = "services";

    @Autowired
    ServiceEndpointRepository serviceEndpointRepository;

    @Autowired
    ProcessInstanceRepository processInstanceRepository;

    @ProcessTransactional
    @RequestMapping(value = "/instance/{instanceId}/signal/{signal}", method = {
            RequestMethod.POST }, produces = "application/json;charset=UTF-8")
    public Object signal(@PathVariable("instanceId") String instanceId, @PathVariable("signal") String signal)
            throws Exception {

        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        Map<String, SignalEventInstance> signalEventInstanceMap = SignalIntermediateCatchEvent
                .getSignalEvents(instance);

        SignalEventInstance signalEventInstance = signalEventInstanceMap.get(signal);

        Activity activity = instance.getProcessDefinition().getActivity(signalEventInstance.getActivityRef());

        if (activity instanceof SignalIntermediateCatchEvent) {
            ((SignalIntermediateCatchEvent) activity).onMessage(instance, null);
        }

        return null;
    }

    // @ProcessTransactional
    // @RequestMapping(value = SERVICES_ROOT + "/**", method = { RequestMethod.GET,
    // RequestMethod.POST }, produces = "application/json;charset=UTF-8")
    // public Object serviceMessage(HttpServletRequest request) throws Exception {

    // String path = (String)
    // request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);

    // if (path == null || path.length() == 0)
    // throw new ResourceNotFoundException();

    // ServiceEndpointEntity serviceEndpointEntity = serviceEndpointRepository
    // .findById(path.substring(SERVICES_ROOT.length() + 2)).get();

    // if (serviceEndpointEntity == null)
    // throw new ResourceNotFoundException();

    // // find the correlated instance:
    // List<ProcessInstanceEntity> correlatedProcessInstanceEntities = null;
    // Object correlationData = null;
    // // ObjectInstance objectInstance = new ObjectInstance();

    // if ("POST".equals(request.getMethod())) {

    // ByteArrayOutputStream bao = new ByteArrayOutputStream();
    // UEngineUtil.copyStream(request.getInputStream(), bao);

    // JsonNode jsonNode = objectMapper.readTree(bao.toByteArray());

    // // convert jsonNode to object instance.
    // Iterator<String> fieldNames = jsonNode.fieldNames();
    // while (fieldNames.hasNext()) {
    // String fieldName = fieldNames.next();

    // Object childNode = jsonNode.get(fieldName);
    // Object converted = null;

    // if (childNode instanceof TextNode) {
    // converted = ((TextNode) childNode).textValue();
    // } else if (childNode instanceof ValueNode) {
    // converted = ((ValueNode) childNode).textValue();
    // } else
    // converted = childNode;

    // // objectInstance.setBeanProperty(fieldName, converted);
    // }

    // correlationData =
    // jsonNode.get(serviceEndpointEntity.getEvents().get(0).getCorrelationKey()).asText();

    // if (correlationData != null)
    // correlatedProcessInstanceEntities = processInstanceRepository
    // .findByCorrKeyAndStatus(correlationData.toString(), Activity.STATUS_RUNNING);
    // }

    // ProcessInstanceEntity processInstanceEntity;
    // if (correlatedProcessInstanceEntities == null ||
    // correlatedProcessInstanceEntities.size() == 0)
    // processInstanceEntity = null;
    // else {
    // processInstanceEntity = correlatedProcessInstanceEntities.get(0);
    // if (correlatedProcessInstanceEntities.size() > 1)
    // System.err.println("More than one correlated process instance found!");
    // }

    // JPAProcessInstance instance = null;

    // // case that correlation instance exists and is running:
    // if (processInstanceEntity != null) {
    // instance = (JPAProcessInstance)
    // getProcessInstanceLocal(String.valueOf(processInstanceEntity.getInstId()));

    // } else { // if no instances running, create new instance:
    // Object definition =
    // definitionService.getDefinition(serviceEndpointEntity.getEvents().get(0).getDefId(),
    // true);

    // ProcessDefinition processDefinition = (ProcessDefinition) definition;

    // instance = (JPAProcessInstance) applicationContext.getBean(
    // ProcessInstance.class,
    // // new Object[]{
    // processDefinition,
    // null,
    // null
    // // }
    // );

    // instance.execute();
    // }

    // // trigger the start or intermediate message catch events:
    // List<ActivityInstanceContext> runningActivities =
    // instance.getCurrentRunningActivitiesDeeply();

    // boolean neverTreated = true;

    // if (runningActivities != null) {
    // for (ActivityInstanceContext activityInstanceContext : runningActivities) {
    // Activity activity = activityInstanceContext.getActivity();

    // if (activity instanceof CatchingRestMessageEvent) {
    // CatchingMessageEvent catchingMessageEvent = (CatchingMessageEvent) activity;

    // boolean treated =
    // catchingMessageEvent.onMessage(activityInstanceContext.getInstance(), null);
    // if (treated)
    // neverTreated = false;
    // }
    // }
    // }

    // if (neverTreated) {
    // instance.stop();

    // return "문제가 발생하여 처음으로 돌아갑니다.";
    // }

    // // set correlation key so that this instance could be re-visited by the
    // // recurring requester.
    // if (instance.isNewInstance() && correlationData != null)
    // instance.getProcessInstanceEntity().setCorrKey(correlationData.toString());

    // // List<String> history = instance.getActivityCompletionHistory();
    // // if(history!=null){
    // // for(String tracingTag : history){
    // //
    // // Activity activityDone =
    // // instance.getProcessDefinition().getActivity(tracingTag);
    // //
    // // if(activityDone instanceof SendTask){
    // // SendTask sendTask = (SendTask) activityDone;
    // //
    // // if(sendTask.getDataInput() != null && sendTask.getDataInput().getName() !=
    // // null)
    // // return sendTask.getDataInput().get(instance, "");
    // // else {
    // // return sendTask.getInputPayloadTemplate();
    // // }
    // // }
    // //
    // // }
    // //
    // // }
    // List<String> messageQueue = SendTask.getMessageQueue(instance);

    // if (messageQueue != null && messageQueue.size() > 0) {

    // // StringBuffer fullMessage = new StringBuffer();
    // //
    // // for(String message : messageQueue){
    // // fullMessage.append(message);
    // // }

    // return messageQueue.get(messageQueue.size() - 1).toString().replace("\n",
    // "").replace("\r", "");

    // }

    // return null;
    // }

    @ProcessTransactional
    @RequestMapping(value = SERVICES_ROOT + "/**", method = { RequestMethod.GET,
            RequestMethod.POST }, produces = "application/json;charset=UTF-8")
    public Object serviceMessage(HttpServletRequest request,
            @RequestParam(value = "correlationValue", required = false) String correlationValue,
            @RequestParam(value = "correlationKey", required = false) String correlationKey) throws Exception {

        String path = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);

        if (path == null || path.length() == 0)
            throw new ResourceNotFoundException();

        ServiceEndpointEntity serviceEndpointEntity = serviceEndpointRepository
                .findById(path.substring(SERVICES_ROOT.length() + 2)).get();

        if (serviceEndpointEntity == null)
            throw new ResourceNotFoundException();

        // find the correlated instance:
        List<ProcessInstanceEntity> correlatedProcessInstanceEntities = null;
        // Object correlationData = null;
        // ObjectInstance objectInstance = new ObjectInstance();

        if ("POST".equals(request.getMethod())) {

            ByteArrayOutputStream bao = new ByteArrayOutputStream();
            UEngineUtil.copyStream(request.getInputStream(), bao);

            JsonNode jsonNode = objectMapper.readTree(bao.toByteArray());

            // convert jsonNode to object instance.
            Iterator<String> fieldNames = jsonNode.fieldNames();
            while (fieldNames.hasNext()) {
                String fieldName = fieldNames.next();

                Object childNode = jsonNode.get(fieldName);
                Object converted = null;

                if (childNode instanceof TextNode) {
                    converted = ((TextNode) childNode).textValue();
                } else if (childNode instanceof ValueNode) {
                    converted = ((ValueNode) childNode).textValue();
                } else
                    converted = childNode;

                // objectInstance.setBeanProperty(fieldName, converted);
            }

            // correlationData = correlationKey;

            if (correlationValue != null)
                correlatedProcessInstanceEntities = processInstanceRepository
                        .findByCorrKeyAndStatus(correlationValue, Activity.STATUS_RUNNING);
        }

        ProcessInstanceEntity processInstanceEntity;
        if (correlatedProcessInstanceEntities == null ||
                correlatedProcessInstanceEntities.size() == 0)
            processInstanceEntity = null;
        else {
            processInstanceEntity = correlatedProcessInstanceEntities.get(0);
            if (correlatedProcessInstanceEntities.size() > 1)
                System.err.println("More than one correlated process instance found!");
        }

        JPAProcessInstance instance = null;

        // case that correlation instance exists and is running:
        if (processInstanceEntity != null) {
            instance = (JPAProcessInstance) getProcessInstanceLocal(String.valueOf(processInstanceEntity.getInstId()));

        } else { // if no instances running, create new instance:
            String defId = serviceEndpointEntity.getEvents().get(0).getDefId();
            Object definition = definitionService.getDefinition(defId, findHighestNumberedFileName(defId));

            ProcessDefinition processDefinition = (ProcessDefinition) definition;

            instance = (JPAProcessInstance) applicationContext.getBean(
                    ProcessInstance.class,
                    // new Object[]{
                    processDefinition,
                    null,
                    null
            // }
            );

            instance.execute();
        }

        // trigger the start or intermediate message catch events:
        List<ActivityInstanceContext> runningActivities = instance.getCurrentRunningActivitiesDeeply();// TODO 확인 필

        boolean neverTreated = true;

        if (runningActivities != null) {
            for (ActivityInstanceContext activityInstanceContext : runningActivities) {
                Activity activity = activityInstanceContext.getActivity();

                if (activity instanceof CatchingRestMessageEvent) {
                    CatchingRestMessageEvent catchingMessageEvent = (CatchingRestMessageEvent) activity;
                    if (correlationKey.equals(catchingMessageEvent.getCorrelationKey())) {
                        boolean treated = catchingMessageEvent.onMessage(activityInstanceContext.getInstance(), null);

                        if (treated)
                            neverTreated = false;
                    }
                }
            }
        }

        if (neverTreated) {
            instance.stop();

            return "문제가 발생하여 처음으로 돌아갑니다.";
        }

        // set correlation key so that this instance could be re-visited by the
        // recurring requester.
        if (instance.isNewInstance() && correlationValue != null)
            instance.getProcessInstanceEntity().setCorrKey(correlationValue);

        // List<String> history = instance.getActivityCompletionHistory();
        // if(history!=null){
        // for(String tracingTag : history){
        //
        // Activity activityDone =
        // instance.getProcessDefinition().getActivity(tracingTag);
        //
        // if(activityDone instanceof SendTask){
        // SendTask sendTask = (SendTask) activityDone;
        //
        // if(sendTask.getDataInput() != null && sendTask.getDataInput().getName() !=
        // null)
        // return sendTask.getDataInput().get(instance, "");
        // else {
        // return sendTask.getInputPayloadTemplate();
        // }
        // }
        //
        // }
        //
        // }
        List<String> messageQueue = SendTask.getMessageQueue(instance);

        if (messageQueue != null && messageQueue.size() > 0) {

            // StringBuffer fullMessage = new StringBuffer();
            //
            // for(String message : messageQueue){
            // fullMessage.append(message);
            // }

            return messageQueue.get(messageQueue.size() - 1).toString().replace("\n",
                    "").replace("\r", "");

        }

        return null;
    }

    @RequestMapping(value = "/work-item/{taskId}", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public WorkItemResource getWorkItem(@PathVariable("taskId") String taskId) throws Exception {
        if (taskId == null || taskId.equals("null"))
            return null;
        WorklistEntity worklistEntity = findExecutionWorkItem(Long.valueOf(taskId), false)
                .orElseThrow(ResourceNotFoundException::new);
        if (worklistEntity == null) {
            throw new Exception("No such work item where taskId = " + taskId);
        }

        // WorkItemAccess.requireVisible(worklistEntity, currentActorEndpoint());
        if (!ProcessTransactionContext.isFileSimulationId(worklistEntity.getInstId())
                && ("NEW".equals(worklistEntity.getStatus()) || "RUNNING".equals(worklistEntity.getStatus()))) {
            requireExecutionArchive(processInstanceRepository.findById(worklistEntity.getInstId()).orElse(null));
        }
        String defId = worklistEntity.getDefId();
        ProcessDefinition definition = (ProcessDefinition) definitionService.getDefinition(defId,
                worklistEntity.getDefVerId());
        HumanActivity activity = (HumanActivity) definition.getActivity(worklistEntity.getTrcTag());

        WorkItemResource workItem = new WorkItemResource();
        workItem.setActivity(activity); // defaultHandler
        workItem.setWorklist(worklistEntity);

        String instanceId = worklistEntity.getInstId().toString();
        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        // get the parameter values and set them to the "workItem.parameterValues" so
        // that WorkItemHandler.vue can insert the default values
        Map<String, Object> parameterValues = new HashMap<>();
        if (activity.getParameters() != null) {
            for (ParameterContext parameterContext : activity.getParameters()) {
                if (parameterContext.getVariable() != null && parameterContext.getDirection().indexOf("in") == 0) {
                    parameterValues.put(parameterContext.getArgument().getText(),
                            parameterContext.getVariable().get(instance, "", ""));
                }
            }
        }

        if (workItem.getWorklist().getExecScope() != null) {
            if (instance.getExecutionScopeContext() == null) {
                ExecutionScopeContext executionScopeContext = new ExecutionScopeContext();
                executionScopeContext.setExecutionScope(workItem.getWorklist().getExecScope());
                instance.setExecutionScopeContext(executionScopeContext);
            }
        }

        boolean prefillArguments = false;
        String tool = worklistEntity.getTool() != null ? worklistEntity.getTool() : activity.getTool();
        if (tool != null && tool.contains("urlHandler")
                && ("NEW".equalsIgnoreCase(worklistEntity.getStatus()) || "RUNNING".equalsIgnoreCase(worklistEntity.getStatus()))) {
            Number rootId = worklistEntity.getRootInstId();
            ProcessInstance root = rootId == null || rootId.toString().equals(instanceId)
                    ? instance : getProcessInstanceLocal(rootId.toString());
            prefillArguments = root != null && isSimulationEventOwner(root);
        }

        if (activity instanceof ReceiveActivity && ((ReceiveActivity) activity).getEventSynchronization() != null) {
            Map<String, Object> mappingInValues = activity.getMappingInValues(instance);
            for (Map.Entry<String, Object> entry : mappingInValues.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (prefillArguments && parameterValues.get(key) != null
                        && (value == null || value instanceof List<?> list && list.isEmpty() && !hasSimulationInputMapping(activity, key))) {
                    continue;
                }
                parameterValues.put(key, value);
            }
        }
        if (prefillArguments) {
            prefillSimulationArguments(activity, instance, parameterValues);
        }

        workItem.setParameterValues(toJsonFriendlyMap(parameterValues));

        if (activity.getStatus(instance).equals(Activity.STATUS_COMPLETED)
                && instance instanceof JPAProcessInstance) {
            Map<String, Object> payloadValues = getPayloadValues((JPAProcessInstance) instance, activity);
            if (payloadValues != null) {
                workItem.setParameterValues(toJsonFriendlyMap(payloadValues));
            }
        }

        return workItem;
    }

    static void prefillSimulationArguments(HumanActivity activity, ProcessInstance instance,
            Map<String, Object> parameterValues) throws Exception {
        var sync = activity.getEventSynchronization();
        if (sync == null || sync.getAttributes() == null || sync.getMappingContext() == null) return;
        ParameterContext[] mappings = sync.getMappingContext().getMappingElements();
        if (mappings == null) return;

        ProcessDefinition definition = instance.getProcessDefinition();
        for (var attribute : sync.getAttributes()) {
            if (attribute == null || attribute.getName() == null || attribute.getName().isBlank()) continue;
            String name = attribute.getName();
            Object existing = parameterValues.get(name);
            if (existing != null && (!(existing instanceof List<?> list) || !list.isEmpty()
                    || hasSimulationInputMapping(activity, name))) continue;

            String source = "[Arguments]." + name;
            ParameterContext match = null;
            for (ParameterContext mapping : mappings) {
                if (mapping == null || mapping.getVariable() == null || !source.equals(mapping.getVariable().getName())) continue;
                if (match != null || mapping.getTransformerMapping() != null || mapping.getArgument() == null) {
                    match = null;
                    break;
                }
                match = mapping;
            }
            if (match == null) continue;

            String target = match.getArgument().getText();
            if (target == null || target.isBlank() || target.startsWith("[")) continue;
            String[] path = target.split("\\.", 2);
            String root = path[0];
            ProcessVariable variable = definition.getProcessVariable(root);
            if (variable == null || !root.equals(variable.getName())) continue;
            Object value = instance.getBeanProperty(root);
            if (path.length > 1) {
                if (!(value instanceof HtmlFormContext form)) continue;
                value = form.getValueMap().get(path[1]);
                if (value == null && !form.getValueMap().containsKey(path[1])) {
                    value = form.getValueMap();
                    for (String field : path[1].split("\\.", -1)) {
                        value = value instanceof Map<?, ?> fields ? fields.get(field) : null;
                    }
                }
            }
            if (value instanceof org.uengine.kernel.ProcessVariableValue multiple) {
                value = new ArrayList<>(multiple.getValues() instanceof List<?> values ? values : List.of());
            }
            if (value != null) parameterValues.put(name, value);
        }
    }

    private static boolean hasSimulationInputMapping(HumanActivity activity, String name) {
        var sync = activity.getEventSynchronization();
        if (sync.getMappingContext() == null || sync.getMappingContext().getMappingElements() == null) return false;
        for (ParameterContext mapping : sync.getMappingContext().getMappingElements()) {
            if (mapping == null || mapping.getArgument() == null) continue;
            String target = mapping.getArgument().getText();
            String source = mapping.getVariable() == null ? null : mapping.getVariable().getName();
            if (target != null && (source == null || !source.startsWith("[Arguments]."))
                    && name.equals(target.substring(target.indexOf('.') + 1))) return true;
        }
        return false;
    }

    private Map<String, Object> getPayloadValues(JPAProcessInstance instance, Activity activity) throws Exception {
        Date date = instance.getProcessInstanceEntity().getStartedDate();
        String currentYear = String.valueOf(date.getYear() + 1900);
        String currentMonth = String.format("%02d", date.getMonth() + 1);
        String currentDay = String.format("%02d", date.getDate());
        IResource resource = new DefaultResource(
                "payloads/" + currentYear + "/" + currentMonth + "/" + currentDay + "/" + instance.getInstanceId());

        boolean resourceExists = resourceManager.exists(resource);
        if (resourceExists) {
            Map<String, String> payloadMap = (Map) resourceManager.getObject(resource);
            String payloadKey = activity.getTracingTag() + "_payload@" + instance.getInstanceId() + ":";
            if (payloadMap.containsKey(payloadKey)) {
                String payload = payloadMap.get(payloadKey);
                ObjectMapper objectMapper = new ObjectMapper();
                return objectMapper.readValue(payload, new TypeReference<Map<String, Object>>() {
                });
            }
        }
        return null;
    }

    @RequestMapping(value = "/work-item/{taskId}/save", method = RequestMethod.POST)
    @org.springframework.transaction.annotation.Transactional
    @ProcessTransactional // important!
    public void putWorkItem(@PathVariable("taskId") String taskId, @RequestBody WorkItemResource workItem)
            throws Exception {

        WorklistEntity worklistEntity = findExecutionWorkItem(Long.valueOf(taskId), false)
                .orElseThrow(ResourceNotFoundException::new);
        // WorkItemAccess.requireVisible(worklistEntity, currentActorEndpoint());

        String instanceId = worklistEntity.getInstId().toString();
        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        HumanActivity humanActivity = ((HumanActivity) instance.getProcessDefinition()
                .getActivity(worklistEntity.getTrcTag()));

        if (!instance.isRunning(humanActivity.getTracingTag()) && !humanActivity.isNotificationWorkitem()) {
            throw new UEngineException("Illegal completion for workitem [" + humanActivity + ":"
                    + humanActivity.getStatus(instance) + "]: Already closed or illegal status.");
        }

        // map the argument list to variables change list
        Map variableChanges = new HashMap<String, Object>();

        if (workItem.getParameterValues() != null
                && humanActivity.getParameters() != null) {
            for (ParameterContext parameterContext : humanActivity.getParameters()) {
                if (parameterContext.getDirection().indexOf("out") >= 0
                        && workItem.getParameterValues().containsKey(parameterContext.getArgument().getText())) {

                    Serializable data = (Serializable) workItem.getParameterValues()
                            .get(parameterContext.getArgument().getText());
                    // if("REST".equals(parameterContext.getVariable().getPersistOption())){
                    // RestResourceProcessVariableValue restResourceProcessVariableValue = new
                    // RestResourceProcessVariableValue();
                    // data = restResourceProcessVariableValue.lightweight(data,
                    // parameterContext.getVariable(), instance);
                    // }

                    if (data instanceof Map && ((Map) data).containsKey("_type")) {
                        String typeName = null;
                        try {
                            typeName = (String) ((Map) data).get("_type");
                            Class classType = Thread.currentThread().getContextClassLoader().loadClass(typeName);
                            data = (Serializable) ProcessServiceApplication.objectMapper.convertValue(data, classType);
                        } catch (Exception e) {
                            throw new Exception("Error while convert map to type: " + typeName, e);
                        }
                    }

                    variableChanges.put(parameterContext.getVariable().getName(), data);
                }
            }
        }
    }

    public void writeToFile(String filePath, WorkItemResource workItem) throws Exception {
        IResource resource = new DefaultResource("test/" + filePath);
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(resourceManager.getOutputStream(resource), StandardCharsets.UTF_8))) {
            if (!resourceManager.exists(resource)) {
                String workItemJson = objectMapper.writeValueAsString(workItem);
                writer.write(workItemJson);
            } else {

                Set<Object> existObj = readFromFile(filePath);
                existObj.removeIf(obj -> obj instanceof Map && ((Map) obj).containsKey("_type"));
                // Ensure no duplicate data
                existObj.add(workItem.getParameterValues());
                Set<Object> uniqueValues = new LinkedHashSet<>(existObj);

                // Clear the existing set and add back the unique values
                existObj.clear();
                existObj.addAll(uniqueValues);
                ObjectMapper objectMapper = new ObjectMapper();
                objectMapper.writerWithDefaultPrettyPrinter().withoutAttribute("_type").writeValue(
                        resourceManager.getOutputStream(resource), existObj);

                // "errorList" : [ "java.util.ArrayList", [ "aa", "bb" ] ]

                // objectMapper.writeValue(file, existObj);
            }
        }
    }

    public void writeToFileRecord(String filePath, String trcTag, String name, WorkItemResource workItem)
            throws Exception {

        IResource resource = new DefaultResource("test/" + filePath);

        // Read existing data from the file
        List<Object> existingData = readExistingData(filePath);
        HashMap<String, Object> newData = new HashMap<>();
        newData.put("name", name);
        newData.put("tracingTag", trcTag);
        newData.put("workItem", workItem.getParameterValues());

        existingData.add(newData);

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.writeValue(resourceManager.getOutputStream(resource), existingData);
    }

    //
    private List<Object> readExistingData(String filePath) throws Exception {
        IResource resource = new DefaultResource("test/" + filePath);
        if (!resourceManager.exists(resource)) {
            return new ArrayList<>();
        }
        StringBuilder contentBuilder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resourceManager.getInputStream(resource), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                contentBuilder.append(line).append(System.lineSeparator());
            }
        }

        String fileContent = contentBuilder.toString();
        ObjectMapper objectMapper = new ObjectMapper();
        if (fileContent.trim().isEmpty()) {
            return new ArrayList<>();
        } else {
            return objectMapper.readValue(fileContent, new TypeReference<List<Object>>() {
            });
        }
    }

    public Set<Object> readFromFile(String filePath) throws Exception {
        IResource resource = new DefaultResource("test/" + filePath);
        if (!resourceManager.exists(resource)) {
            throw new FileNotFoundException("File not found: " + filePath);
        }
        StringBuilder contentBuilder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resourceManager.getInputStream(resource), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                contentBuilder.append(line).append(System.lineSeparator());
            }
        }
        String fileContent = contentBuilder.toString();
        ObjectMapper objectMapper = new ObjectMapper();
        if (fileContent.length() == 0) {
            Set<Object> result = new HashSet<>();
            return result;
        } else {
            return objectMapper.readValue(fileContent, new TypeReference<Set<Object>>() {
            });
        }

    }

    @RequestMapping(value = "/test/**", method = RequestMethod.POST, params = "action=delete", produces = "application/json;charset=UTF-8")
    public void deleteTestPost(HttpServletRequest request, @RequestBody Map<String, Object> testData) throws Exception {
        deleteTest(request, testData);
    }

    @RequestMapping(value = "/test/**", method = RequestMethod.DELETE, produces = "application/json;charset=UTF-8")
    public void deleteTest(HttpServletRequest request, @RequestBody Map<String, Object> testData) throws Exception {
        System.out.println(testData);
        String folderPath = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);

        folderPath = folderPath.substring("/test/".length());

        // Check if the folderPath ends with "/record"
        if (folderPath.endsWith("/record")) {
            deleteRecordTest(folderPath, testData);
            return;
        }

        String filePath = folderPath + "/" + testData.get("tracingTag") + ".json";
        Set<Object> tmp = readFromFile(filePath);

        int indexToRemove = (int) testData.get("idx");
        if (indexToRemove >= 0 && indexToRemove < tmp.size()) {
            Iterator<Object> iterator = tmp.iterator();
            int currentIndex = 0;
            while (iterator.hasNext()) {
                iterator.next();
                if (currentIndex == indexToRemove) {
                    iterator.remove();
                    break;
                }
                currentIndex++;
            }
        }

        IResource resource = new DefaultResource("test/" + filePath);
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(resourceManager.getOutputStream(resource), StandardCharsets.UTF_8))) {
            if (resourceManager.exists(resource)) {
                String workItemJson = objectMapper.writeValueAsString(tmp);
                writer.write(workItemJson);
            }
        }

        System.out.println(tmp);
    }

    public void deleteRecordTest(
            @PathVariable("recordPath") String recordPath,
            @RequestBody Map<String, Object> requestData) throws Exception {
        Object index = requestData.get("idx");
        System.out.println("Record Path: " + recordPath);
        System.out.println("Index: " + index);

        IResource resource = new DefaultResource("test/" + recordPath + "/" + index + ".json");
        if (resourceManager.exists(resource)) {
            resourceManager.delete(resource);
        }
    }

    @RequestMapping(value = "/test/**", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    public Map<String, Object> testList(HttpServletRequest request) throws Exception {
        String folderPath = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        folderPath = folderPath.substring("/test/".length());

        Map<String, Object> result = new HashMap<>();

        IContainer container = new ContainerResource();
        container.setPath("test/" + folderPath);
        if (!resourceManager.exists(container)) {
            throw new FileNotFoundException("Folder not found: " + folderPath);
        }
        List<IResource> files = resourceManager.listFiles(container);
        if (files != null) {
            for (IResource file : files) {
                if (!file.isContainer()) {
                    IResource resource = new DefaultResource(file.getPath());
                    InputStream inputStream = resourceManager.getInputStream(resource);
                    StringBuilder contentBuilder = new StringBuilder();
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            contentBuilder.append(line).append(System.lineSeparator());
                        }
                    }

                    String fileNameWithoutExtension = resource.getName().substring(0, file.getName().lastIndexOf('.'));
                    result.put(fileNameWithoutExtension, contentBuilder.toString());
                }
            }
        }
        return result;
    }

    /**
     * 워크아이템 완료 핵심 로직 (내부 메서드).
     * REST API와 시나리오 테스트에서 공통으로 사용.
     * 
     * @param taskId     워크아이템 taskId
     * @param workItem   WorkItemResource (parameterValues, execScope 포함)
     * @param isSimulate "true"면 시뮬레이션 모드 (파일 기록)
     * @throws Exception
     */
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    void completeWorkItemInternal(String taskId, WorkItemResource workItem, String isSimulate) throws Exception {
        System.out.println("[InstanceServiceImpl] completeWorkItemInternal: starting for taskId=" + taskId);
        WorklistEntity worklistEntity = findExecutionWorkItem(Long.valueOf(taskId), true)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No such work item where taskId = " + taskId));
        String actorEndpoint = currentActorEndpoint();
        if (!"true".equals(isSimulate)) {
            validateCompletionOwner(worklistEntity, actorEndpoint);
        }
        GlobalContext.setUserId(actorEndpoint);

        String instanceId = worklistEntity.getInstId().toString();
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        System.out.println("[InstanceServiceImpl] completeWorkItemInternal: loaded instance " + instanceId + ", trcTag="
                + worklistEntity.getTrcTag());

        instance.setExecutionScope(workItem.getExecScope());
        HumanActivity humanActivity = ((HumanActivity) instance.getProcessDefinition()
                .getActivity(worklistEntity.getTrcTag()));

        if (!instance.isRunning(humanActivity.getTracingTag()) && !humanActivity.isNotificationWorkitem()) {
            throw new UEngineException("Illegal completion for workitem [" + humanActivity + ":"
                    + humanActivity.getStatus(instance) + "]: Already closed or illegal status.");
        }
        if (!ProcessTransactionContext.isFileSimulationId(worklistEntity.getInstId())) {
            String definitionId = instance.getProcessDefinition().getId();
            writeToFile(definitionId + "/" + humanActivity.getTracingTag() + ".json", workItem);
            if ("true".equals(isSimulate)) {
                writeToFileRecord(definitionId + "/record/" + instance.getInstanceId() + ".json",
                        humanActivity.getTracingTag(), humanActivity.getName(), workItem);
            }
        }

        // map the argument list to variables change list
        Map<String, Object> parameterValues = workItem.getParameterValues();

        try {
            ObjectMapper objectMapper = new ObjectMapper();
            String payload = objectMapper.writeValueAsString(parameterValues);
            ProcessTransactionContext tc = ProcessTransactionContext.getThreadLocalInstance();
            tc.setSharedContext(humanActivity.getTracingTag() + "_payload@" + instance.getInstanceId() + ":", payload);

            System.out.println("[InstanceServiceImpl] completeWorkItemInternal: calling fireReceived for activity="
                    + humanActivity.getName() + ", trcTag=" + humanActivity.getTracingTag());
            humanActivity.fireReceived(instance, parameterValues);
            System.out.println("[InstanceServiceImpl] completeWorkItemInternal: fireReceived completed successfully");
        } catch (Exception e) {
            humanActivity.fireFault(instance, e);

            // Preserve HTTP-friendly error for frontend (e.g. 422 on DMN input mismatch)
            if (e instanceof org.springframework.web.server.ResponseStatusException) {
                throw (org.springframework.web.server.ResponseStatusException) e;
            }
            if (e.getCause() instanceof org.springframework.web.server.ResponseStatusException) {
                throw (org.springframework.web.server.ResponseStatusException) e.getCause();
            }

            throw new UEngineException(e.getMessage(), null, new UEngineException(e.getMessage(), e), instance,
                    humanActivity);
        }
    }

    /**
     * 워크아이템 완료.
     * isSimulate가 "true"이면 완료 후 실행 결과(instanceId, processStatus, currentActivityNames, currentActivityIds, changedProcessVariables)를 반환한다.
     * changedProcessVariables는 정의에 선언된 프로세스 변수 중 완료로 인해 값이 변경된 것만 포함한다.
     */
    @RequestMapping(value = "/work-item/{taskId}/complete", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @ProcessTransactional // important!
    @Transactional(rollbackFor = { Exception.class })
    public Object putWorkItemComplete(@PathVariable("taskId") String taskId, @RequestBody WorkItemResource workItem,
            @RequestHeader(value = "isSimulate", required = false) String isSimulate)

            throws Exception {
        if (!"true".equals(isSimulate)) {
            completeWorkItemInternal(taskId, workItem, isSimulate != null ? isSimulate : "false");
            return null;
        }
        WorklistEntity we = findExecutionWorkItem(Long.valueOf(taskId), false).orElse(null);
        if (we == null)
            return null;
        String instanceId = we.getInstId().toString();
        ProcessInstance instanceBefore = getProcessInstanceLocal(instanceId);
        if (instanceBefore == null)
            return null;
        ProcessDefinition def = instanceBefore.getProcessDefinition();
        Map<String, Object> beforeVars = getProcessVariableSnapshot(instanceBefore, def);

        completeWorkItemInternal(taskId, workItem, "true");

        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null)
            return null;
        String processStatus = instance.getStatus("");
        List<Activity> running = instance.getCurrentRunningActivities();
        String currentActivityNames = "COMPLETED";
        String currentActivityIds = "";
        if (running != null && !running.isEmpty()) {
            StringBuilder names = new StringBuilder();
            StringBuilder ids = new StringBuilder();
            for (int i = 0; i < running.size(); i++) {
                Activity a = running.get(i);
                if (i > 0) {
                    names.append(", ");
                    ids.append(",");
                }
                if (a.getName() != null)
                    names.append(a.getName());
                if (a.getTracingTag() != null)
                    ids.append(a.getTracingTag());
            }
            currentActivityNames = names.toString();
            currentActivityIds = ids.toString();
        }
        Map<String, Object> changedProcessVariables = getChangedProcessVariables(def, beforeVars, instance);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("instanceId", instanceId);
        result.put("processStatus", processStatus);
        result.put("currentActivityNames", currentActivityNames);
        result.put("currentActivityIds", currentActivityIds);
        result.put("changedProcessVariables", changedProcessVariables);
        return result;
    }

    /** 정의에 선언된 프로세스 변수만 현재 값으로 스냅샷. */
    private Map<String, Object> getProcessVariableSnapshot(ProcessInstance instance, ProcessDefinition def) {
        Map<String, Object> snap = new LinkedHashMap<>();
        ProcessVariable[] pvs = def.getProcessVariables();
        if (pvs == null) return snap;
        for (ProcessVariable pv : pvs) {
            String name = pv.getName();
            if (name == null) continue;
            try {
                Object val = instance.get("", name);
                snap.put(name, val);
            } catch (Exception ignored) { }
        }
        return snap;
    }

    /** 정의에 선언된 프로세스 변수 중 완료 전후로 값이 변경된 것만 반환. 각 항목은 before/after 모두 포함. */
    private Map<String, Object> getChangedProcessVariables(ProcessDefinition def, Map<String, Object> beforeVars,
            ProcessInstance instance) {
        Map<String, Object> changed = new LinkedHashMap<>();
        ProcessVariable[] pvs = def.getProcessVariables();
        if (pvs == null) return changed;
        for (ProcessVariable pv : pvs) {
            String name = pv.getName();
            if (name == null) continue;
            try {
                Object afterVal = instance.get("", name);
                Object beforeVal = beforeVars.get(name);
                if (!objectsEqual(beforeVal, afterVal)) {
                    Map<String, Object> beforeAfter = new LinkedHashMap<>();
                    beforeAfter.put("before", beforeVal);
                    beforeAfter.put("after", afterVal);
                    changed.put(name, beforeAfter);
                }
            } catch (Exception ignored) { }
        }
        return changed;
    }

    private static boolean objectsEqual(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.equals(b);
    }

    /**
     * 액티비티 이름으로 현재 워크아이템을 찾아 완료한다.
     * 시나리오 테스트에서 사용.
     * 
     * @param instanceId      프로세스 인스턴스 ID
     * @param activityName    완료할 액티비티 이름 (BPMN 표시명)
     * @param parameterValues 워크아이템 완료 시 전달할 파라미터 (null이면 빈 Map 사용)
     * @throws IllegalArgumentException 지정한 이름의 현재 워크아이템이 없을 때
     * @throws Exception
     */
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    public void completeWorkItemByActivityName(String instanceId, String activityName,
            Map<String, Object> parameterValues) throws Exception {
        if (instanceId == null || instanceId.trim().isEmpty()) {
            throw new IllegalArgumentException("instanceId cannot be null or empty");
        }
        if (activityName == null || activityName.trim().isEmpty()) {
            throw new IllegalArgumentException("activityName cannot be null or empty");
        }

        long rootInstId;
        try {
            rootInstId = Long.parseLong(instanceId);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid instanceId format: " + instanceId, e);
        }

        List<WorklistEntity> worklistEntities = findRunningWorkItems(rootInstId);
        if (worklistEntities == null || worklistEntities.isEmpty()) {
            throw new IllegalArgumentException("No current work items found for instanceId: " + instanceId);
        }
        System.out.println("[InstanceServiceImpl] completeWorkItemByActivityName: found " + worklistEntities.size()
                + " work items for instanceId=" + instanceId + ", looking for activityName=" + activityName);

        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        ProcessDefinition definition = instance.getProcessDefinition();

        WorklistEntity targetEntity = null;
        for (WorklistEntity we : worklistEntities) {
            if (we.getTrcTag() == null) {
                System.out.println(
                        "[InstanceServiceImpl] completeWorkItemByActivityName: skipping work item with null trcTag, taskId="
                                + we.getTaskId());
                continue;
            }
            Activity activity = definition.getActivity(we.getTrcTag());
            if (activity != null) {
                String actName = activity.getName();
                System.out.println("[InstanceServiceImpl] completeWorkItemByActivityName: checking work item taskId="
                        + we.getTaskId() + ", trcTag=" + we.getTrcTag() + ", activityName=" + actName + " (expected="
                        + activityName + ")");
                if (activityName.equals(actName)) {
                    targetEntity = we;
                    System.out.println(
                            "[InstanceServiceImpl] completeWorkItemByActivityName: matched! taskId=" + we.getTaskId());
                    break;
                }
            } else {
                System.out.println("[InstanceServiceImpl] completeWorkItemByActivityName: activity is null for trcTag="
                        + we.getTrcTag());
            }
        }

        if (targetEntity == null) {
            StringBuilder sb = new StringBuilder();
            sb.append("No work item found for activity name '").append(activityName).append("' in instance ")
                    .append(instanceId);
            sb.append(". Current work items: [");
            for (WorklistEntity we : worklistEntities) {
                if (we.getTrcTag() != null) {
                    Activity act = definition.getActivity(we.getTrcTag());
                    if (act != null) {
                        sb.append(act.getName()).append(",");
                    }
                }
            }
            sb.append("]");
            throw new IllegalArgumentException(sb.toString());
        }

        String taskId = targetEntity.getTaskId().toString();
        WorkItemResource workItem = new WorkItemResource();
        workItem.setParameterValues(parameterValues != null ? parameterValues : new HashMap<String, Object>());
        workItem.setExecScope(null); // 기본값

        System.out.println(
                "[InstanceServiceImpl] completeWorkItemByActivityName: calling completeWorkItemInternal for taskId="
                        + taskId);
        completeWorkItemInternal(taskId, workItem, "true");
        System.out.println(
                "[InstanceServiceImpl] completeWorkItemByActivityName: successfully completed taskId=" + taskId);
    }    @RequestMapping(value = "/test/{recordPath}/record", method = RequestMethod.GET)
    @ProcessTransactional
    public List<String> testRecordList(@PathVariable("recordPath") String recordPath) throws Exception {
        List<String> fileContents = new ArrayList<>();

        try {
            IResource resource = new DefaultResource("test/" + recordPath);
            if (resourceManager.exists(resource)) {
                InputStream inputStream = resourceManager.getInputStream(resource);
                String content = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
                fileContents.add(content);
            }
        } catch (IOException e) {
            throw new UEngineException("Error reading record file from path: " + recordPath, e);
        }

        return fileContents;
    }

    @RequestMapping(value = "/instance/{instanceId}/fire-message", method = RequestMethod.POST)
    @ProcessTransactional
    public void fireMessage(@PathVariable("instanceId") String instanceId, @RequestBody Message message)
            throws Exception {
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance != null) {
            if ("event".equals(message.getEvent()) && message.getPayload() instanceof Map<?, ?> target
                    && "true".equals(target.get("simulationEvent"))) {
                if (isSimulationEventOwner(instance) && target.get("tracingTag") instanceof String tag
                        && instance.getProcessDefinition().getActivity(tag) instanceof Event event
                        && isWaitingSimulationEvent(instance, event)) {
                    event.completeForSimulation(instance);
                }
                return;
            }
            instance.getProcessDefinition().fireMessage(message.getEvent(), instance, message.getPayload());
        } else {
            throw new ResourceNotFoundException("Instance not found for ID: " + instanceId);
        }
    }

    @PostMapping("/instance/shutdown")
    public void shutdownContext() {
        int exitCode = 0; // 정상 종료 코드
        // 애플리케이션 종료
        SpringApplication.exit(context, () -> exitCode);
    }

    public void postMessage(String instanceId, Message message) throws Exception {
        // Boundary Event 또는 Signal Event 발생 시 호출
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance != null) {
            instance.getProcessDefinition().fireMessage(message.getEvent(), instance, message.getPayload());
        } else {
            throw new ResourceNotFoundException("Instance not found for ID: " + instanceId);
        }
    }
    // "RESTFUl API PRINCIPLES"
    // "defintion-chages" > POST > "definition-changes/${defPath}"

    @ProcessTransactional
    @RequestMapping(value = "/definition-changes", method = RequestMethod.POST)
    public void postCreatedRawDefinition(@RequestBody String defPath) throws Exception {
        try {
            if (defPath == null) {
                return;
            }

            String p = normalizeDefinitionRelativePath(defPath);
            if (shouldSkipDefinitionSyncPath(p))
                return;

            ProcessDefinition definition = loadDefinitionForSync(p);

            if (definition != null && definition instanceof ProcessDefinition) {
                invokeDeployFiltersForSync(definition, p);
            }
        } catch (Exception e) {
            // invokeDeployFilters(DeployFilter.beforeDeploy)에서 발생한 예외(UEngineException 포함)를
            // 응답 메시지에 최대한 "그대로"(원인 + stacktrace) 담아서 디버깅 가능하게 한다.
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Post CreatedRawDefinition : " + buildThrowableDetail(e),
                    e);
        }
    }

    @ProcessTransactional
    @RequestMapping(value = "/definition-changes/sync-all", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    public Map<String, Object> syncAllDefinitionChanges(
            @RequestParam(value = "clearAllEventMappings", required = false, defaultValue = "false") boolean clearAllEventMappings)
            throws Exception {

        List<String> definitionPaths = collectAllBpmnDefinitionPaths();
        List<String> failedPaths = new ArrayList<>();
        int successCount = 0;

        if (clearAllEventMappings) {
            eventMappingRepository.deleteAll();
        }

        for (String definitionPath : definitionPaths) {
            try {
                ProcessDefinition definition = loadDefinitionForSync(definitionPath);
                if (definition == null) {
                    throw new IllegalStateException("DefinitionService returned null");
                }
                invokeDeployFiltersForSync(definition, definitionPath);
                successCount++;
            } catch (Exception e) {
                failedPaths.add(definitionPath);
                log.warn("Failed to sync definition metadata for {}", definitionPath, e);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("clearAllEventMappings", clearAllEventMappings);
        result.put("totalDefinitionCount", definitionPaths.size());
        result.put("successCount", successCount);
        result.put("failedCount", failedPaths.size());
        result.put("failedPaths", failedPaths);
        return result;
    }

    protected List<String> collectAllBpmnDefinitionPaths() throws Exception {
        List<String> paths = new ArrayList<>();
        collectAllBpmnDefinitionPaths("", paths);
        Collections.sort(paths);
        return paths;
    }

    private void collectAllBpmnDefinitionPaths(String basePath, List<String> paths) throws Exception {
        List<IResource> resources = listDefinitionResources(basePath);
        if (resources == null) {
            return;
        }

        for (IResource resource : resources) {
            if (resource == null || resource.getPath() == null) {
                continue;
            }

            String relativePath = normalizeDefinitionRelativePath(resource.getPath());
            if (relativePath == null || relativePath.isBlank() || shouldSkipDefinitionSyncPath(relativePath)) {
                continue;
            }

            if (resource.isContainer()) {
                collectAllBpmnDefinitionPaths(relativePath, paths);
                continue;
            }

            if (relativePath.endsWith(".bpmn")) {
                paths.add(relativePath);
            }
        }
    }

    protected List<IResource> listDefinitionResources(String basePath) throws Exception {
        String normalizedBasePath = basePath == null ? "" : basePath.trim();
        IContainer container = new ContainerResource();
        container.setPath(normalizedBasePath.isEmpty() ? "definitions" : "definitions/" + normalizedBasePath);
        return resourceManager.listFiles(container);
    }

    protected ProcessDefinition loadDefinitionForSync(String definitionPath) throws Exception {
        ProcessDefinition definition = (ProcessDefinition) definitionService.getDefinition(definitionPath);
        if (definition != null) {
            definition.setId(definitionPath);
        }
        return definition;
    }

    protected void invokeDeployFiltersForSync(ProcessDefinition definitionDeployed, String path) throws UEngineException {
        invokeDeployFilters(definitionDeployed, path);
    }

    private String normalizeDefinitionRelativePath(String path) {
        if (path == null) {
            return null;
        }
        String normalized = path.trim().replace("\\", "/");
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        if (normalized.startsWith("definitions/")) {
            normalized = normalized.substring("definitions/".length());
        } else if ("definitions".equals(normalized)) {
            normalized = "";
        }
        return normalized;
    }

    private boolean shouldSkipDefinitionSyncPath(String path) {
        if (path == null || path.isBlank()) {
            return true;
        }
        String normalized = path.trim().replace("\\", "/");
        return normalized.startsWith("archive/")
                || normalized.startsWith("businessRules/")
                || normalized.startsWith("buisnessRules/")
                || normalized.endsWith(".rule")
                || normalized.endsWith(".json")
                || "map.json".equals(normalized)
                || normalized.endsWith("form");
    }

    private void invokeDeployFilters(ProcessDefinition definitionDeployed, String path) throws UEngineException {

        Map<String, DeployFilter> filters = GlobalContext.getComponents(DeployFilter.class);
        if (filters != null && filters.size() > 0) {
            for (DeployFilter theFilter : filters.values()) {
                try {
                    theFilter.beforeDeploy(definitionDeployed, null, path, true);
                } catch (Exception e) {
                    throw new UEngineException("Error when to invoke DeployFilter: " + theFilter.getClass().getName(),
                            e);
                }
            }
        }
    }

    private String buildThrowableDetail(Throwable t) {
        if (t == null)
            return "(null)";

        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }

        String msg = t.getMessage();
        if (msg == null || msg.isBlank())
            msg = t.toString();

        String rootMsg = root.getMessage();
        if (rootMsg == null || rootMsg.isBlank())
            rootMsg = root.toString();

        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));

        String stack = sw.toString();
        // 너무 길면(Feign/프론트에서 보기 어려움) 잘라서 내려준다.
        // 전체 스택은 서버 로그에서 확인 가능하고, 필요하면 server.error.include-stacktrace=on_param + ?trace=true로도 확인 가능.
        int limit = 8000;
        if (stack.length() > limit) {
            stack = stack.substring(0, limit) + "\n...(truncated " + (stack.length() - limit) + " chars)";
        }

        return msg + "\nRootCause: " + rootMsg + "\nStacktrace:\n" + stack;
    }

    // @ProcessTransactional(readOnly = true)
    // @RequestMapping(value = "/dry-run/**", method = RequestMethod.POST, produces
    // = "application/json;charset=UTF-8")
    // public Object dryRun(HttpServletRequest request, ProcessExecutionCommand
    // command) throws Exception {
    // String path = (String)
    // request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
    // String definitionPath = path.substring("/dry-run".length() + 1);

    // return dryRun(definitionPath, request, command);
    // }

    //

    @ProcessTransactional
    @RequestMapping(value = "/dry-run", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    public Object dryRun(@RequestBody ProcessExecutionCommand command) throws Exception {
        boolean dryRunBypass = "true".equalsIgnoreCase(System.getenv("HLI_EXTERNAL_OSS_BYPASS"))
                || Boolean.getBoolean("hli.externalOssBypass");
        if (dryRunBypass) {
            IAMRoleResolutionContext.setDryRunBypass(true);
        }

        try {
            return doDryRun(command);
        } finally {
            IAMRoleResolutionContext.clearDryRunBypass();
        }
    }

    private void executeWithInitiationPermission(org.uengine.kernel.ProcessInstance instance,
            boolean simulation) throws Exception {
        org.uengine.processmanager.ProcessTransactionContext context = instance.getProcessTransactionContext();
        Object previous = context.getSharedContext("simulationInitiation");
        context.setSharedContext("simulationInitiation", simulation);
        try {
            instance.execute();
        } finally {
            context.setSharedContext("simulationInitiation", previous);
        }
    }

    private Object doDryRun(ProcessExecutionCommand command) throws Exception {
        ProcessExecutionCommand processCommand = new ProcessExecutionCommand();
        processCommand.setProcessDefinitionId(command.getProcessDefinitionId());

        if (command.getRoleMappings() != null) {
            processCommand.setRoleMappings(command.getRoleMappings());
        }

        Object definition;
        try {
            String version = findHighestNumberedFileName(processCommand.getProcessDefinitionId());
            definition = definitionService.getDefinition(processCommand.getProcessDefinitionId(), version);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (ClassNotFoundException cnfe) {
            // ClassNotFoundException을 처리하고, 500 Internal Server Error 반환
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Class not found", cnfe);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage(), e);
        }

        if (definition instanceof ProcessDefinition) {
            ProcessDefinition processDefinition = (ProcessDefinition) definition;
            // return processDefinition.getFirstHumanActivity();

            try {
                org.uengine.kernel.ProcessInstance instance = AbstractProcessInstance.create(processDefinition,
                        processCommand.getInstanceName(), null);

                org.uengine.five.dto.RoleMapping[] roleMappings = processCommand.getRoleMappings();
                if (roleMappings != null) {
                    for (org.uengine.five.dto.RoleMapping roleMapping : roleMappings) {
                        instance.putRoleMapping(roleMapping.getName(), roleMapping.toKernelRoleMapping());
                    }
                }

                if (processCommand.getCorrelationKeyValue() != null) {
                    ((JPAProcessInstance) instance).getProcessInstanceEntity()
                            .setCorrKey(processCommand.getCorrelationKeyValue());
                }

                executeWithInitiationPermission(instance, true);
                // new InstanceResource(instance); // TODO: returns HATEOAS _self link instead.

                WorkItemResource workItem = new WorkItemResource();
                if (instance.getCurrentRunningActivity() != null) {
                    Activity activity = instance.getCurrentRunningActivity().getActivity();

                    if (activity instanceof org.uengine.kernel.FormActivity) {
                        String tool = ((org.uengine.kernel.FormActivity) activity).getTool(instance);
                        ((org.uengine.kernel.FormActivity) activity).setTool(tool);
                    } else if (activity instanceof org.uengine.kernel.URLActivity) {
                        String urlTool = ((org.uengine.kernel.URLActivity) activity).getTool(instance);
                        ((org.uengine.kernel.URLActivity) activity).setTool(urlTool);
                    } else {
                        String tool = ((org.uengine.kernel.HumanActivity) activity).getTool(instance);
                        ((org.uengine.kernel.HumanActivity) activity).setTool(tool);
                    }

                    Map<String, Object> parameterValues = new HashMap<String, Object>();

                    if (activity instanceof ReceiveActivity) {
                        Map<String, Object> mappingInValues = ((ReceiveActivity) activity).getMappingInValues(instance);
                        if (mappingInValues.size() > 0) {
                            for (Map.Entry<String, Object> entry : mappingInValues.entrySet()) {
                                parameterValues.put(entry.getKey(), entry.getValue());
                            }
                        }
                    }

                    // HTTP 응답에서 parameterValues 키가 누락되지 않도록 JSON 직렬화 가능한 Map으로 변환 후 설정
                    workItem.setParameterValues(toJsonFriendlyMap(parameterValues));
                    workItem.setActivity(activity);
                }
                // dry-run 은 미리보기 용도이므로 DB 에 실인스턴스를 남기지 않는다.
                // workItem 은 이미 메모리 객체로 조립되어 있어 롤백 후에도 응답 직렬화에 영향이 없다.
                org.springframework.transaction.interceptor.TransactionAspectSupport
                        .currentTransactionStatus().setRollbackOnly();
                return workItem;
            } catch (Exception e) {
                e.printStackTrace();
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Error get dry-run process instance: " + e.getMessage(), e);
            }

        }

        return null;
    }

    @RequestMapping(value = "/start-and-complete", consumes = "application/json;charset=UTF-8", method = {
            RequestMethod.POST,
            RequestMethod.PUT }, produces = "application/json;charset=UTF-8")
    @Transactional(rollbackFor = { Exception.class })
    @ProcessTransactional
    public InstanceResource startAndComplete(@RequestBody StartAndCompleteCommand command,
            @RequestHeader("isSimulate") String isSimulate) throws Exception {
        try {
            ProcessExecutionCommand processExecutionCommand = command.getProcessExecutionCommand();
            processExecutionCommand.setSimulation(false);
            InstanceResource instance = start(processExecutionCommand);

            if (instance == null)
                return null;
            String instId = instance.getInstanceId();
            List<WorklistEntity> worklistEntity = worklistRepository
                    .findCurrentWorkItemByInstId(Long.parseLong(instId));

            if (worklistEntity == null || worklistEntity.isEmpty())
                return null;

            String taskId = worklistEntity.get(0).getTaskId().toString();

            if (command.getVariables() != null) {
                for (String varName : command.getVariables().keySet()) {
                    String json = command.getVariables().get(varName);
                    setVariableWithTaskId(instId, taskId, varName, json, command.getWorkItem());
                }
            }

            putWorkItemComplete(taskId, command.getWorkItem(), isSimulate);
            return instance;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            e.printStackTrace();
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Error executing dry-run process instance: " + e.getMessage(), e);
        }
    }

    @RequestMapping(value = "/validate", method = RequestMethod.POST, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @ProcessTransactional
    public Serializable validate(@RequestBody String xml)
            throws Exception {
        String decodedXml = URLDecoder.decode(xml, StandardCharsets.UTF_8.name());
        Serializable result = null;
        BpmnXMLParser parser = new BpmnXMLParser();
        ProcessDefinition processDefinition = parser.parse(decodedXml);
        HashMap<String, ValidationContext> validationMessages = new HashMap<>();

        ConcurrentHashMap<String, Activity> childActivities = new ConcurrentHashMap<>(
                processDefinition.getWholeChildActivities());

        for (Map.Entry<String, Activity> entry : childActivities.entrySet()) {
            Activity childActivity = entry.getValue();
            Map<String, Object> options = new HashMap<>();
            options.put(ValidationContext.OPTIONKEY_DISABLE_REPLICATION, true);
            ValidationContext validationContext = childActivity.validate(options);

            if (childActivity instanceof SubProcess) {
                SubProcess subProcess = (SubProcess) childActivity;
                validationContext = subProcess.validate(options);
                validateSequenceFlow(subProcess.getSequenceFlows(), validationMessages);
            }

            if (validationContext != null
                    && validationContext.size() > 0) {
                validationMessages.put(childActivity.getTracingTag(), validationContext);
            }
        }

        ArrayList<SequenceFlow> sequenceFlows = processDefinition.getSequenceFlows();
        validateSequenceFlow(sequenceFlows, validationMessages);

        result = validationMessages;
        return result;
    }

    void validateSequenceFlow(ArrayList<SequenceFlow> sequenceFlows,
            HashMap<String, ValidationContext> validationMessage) {
        for (SequenceFlow sequenceFlow : sequenceFlows) {
            Map<String, Object> options = new HashMap<>();
            options.put(ValidationContext.OPTIONKEY_DISABLE_REPLICATION, true);
            ValidationContext validationContext = sequenceFlow.validate(options);
            if (validationContext != null
                    && validationContext.size() > 0) {
                validationMessage.put(sequenceFlow.getTracingTag(), validationContext);
            }
        }
    }

    @RequestMapping(value = "/work-item", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public List<WorkItemResource> getCurrentWorkItemByCorrKey(@RequestParam("corrKey") String corrKey)
            throws Exception {
        if (corrKey == null)
            return null;

        List<ProcessInstanceEntity> processInstanceList = processInstanceRepository.findByCorrKeyAndStatus(corrKey,
                "Running");
        for (ProcessInstanceEntity processInstanceEntity : processInstanceList) {
            List<WorklistEntity> worklistEntity = worklistRepository
                    .findCurrentWorkItemByInstId(processInstanceEntity.getRootInstId());

            if (worklistEntity != null) {
                List<WorkItemResource> result = new ArrayList<>();
                for (WorklistEntity entity : worklistEntity) {
                    requireExecutionArchive(processInstanceEntity.getInstId().equals(entity.getInstId())
                            ? processInstanceEntity : processInstanceRepository.findById(entity.getInstId()).orElse(null));
                    ProcessDefinition definition = (ProcessDefinition) definitionService
                            .getDefinition(entity.getDefId(), entity.getDefVerId());
                    HumanActivity activity = (HumanActivity) definition.getActivity(entity.getTrcTag());

                    WorkItemResource workItem = new WorkItemResource();
                    workItem.setActivity(activity);
                    workItem.setWorklist(entity);
                    result.add(workItem);
                }

                return result;
            }
        }
        return null;
    }

    @RequestMapping(value = "/work-item/{taskId}/claim", method = RequestMethod.POST)
    @org.springframework.transaction.annotation.Transactional
    @ProcessTransactional // important!
    public void claimWorkItem(@PathVariable("taskId") String taskId, @RequestBody RoleMappingCommand roleMapping)
            throws Exception {
        claimWorkItem(taskId, roleMapping, false);
    }

    /** 일괄배정 대리인 기관 반영용 내부 호출. 일반 선점 계약은 유지한다. */
    @ProcessTransactional
    public void claimWorkItem(String taskId, RoleMappingCommand roleMapping, boolean agentAssignment)
            throws Exception {
        if (taskId == null || taskId.equals("null")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId is required");
        }

        WorklistEntity worklistEntity = worklistRepository.findByIdForUpdate(Long.valueOf(taskId)).orElse(null);
        if (worklistEntity == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        }

        // endpoint가 비어있으면 "선점 해제(unclaim)"로 처리한다.
        boolean unclaim = (roleMapping == null || roleMapping.getEndpoint() == null
                || roleMapping.getEndpoint().trim().isEmpty());

         // unclaim은 반드시 로그인 사용자 컨텍스트가 필요
        String actorEndpoint = null;
        if (unclaim) {
            actorEndpoint = UserContext.getThreadLocalInstance().getUserId();
            if (actorEndpoint == null || actorEndpoint.trim().isEmpty()) {
                actorEndpoint = SecurityAwareServletFilter.getUserId();
            }
            if (actorEndpoint != null) actorEndpoint = actorEndpoint.trim();
            if (actorEndpoint == null || actorEndpoint.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "login user is required for unclaim");
            }
        } else {
            actorEndpoint = roleMapping.getEndpoint().trim();
        }

        GlobalContext.setUserId(actorEndpoint);

        Long rootInstId = worklistEntity.getRootInstId() == null ? worklistEntity.getInstId() : worklistEntity.getRootInstId().longValue();
        String roleName = worklistEntity.getRoleName();
        String scope = worklistEntity.getScope();
        String groupCd = worklistEntity.getGroupCd();
        Integer assignType = worklistEntity.getAssignType();
        WorkItemAssignmentStateService.AssignmentChangeContext assignmentContext =
                assignmentStateService.begin(worklistEntity);

        if (unclaim) {
            // 본인 소유의 건만 해제 허용
            if (UEngineUtil.isNotEmpty(worklistEntity.getEndpoint()) && !actorEndpoint.equals(worklistEntity.getEndpoint())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "No permission to unclaim this task. endpoint=" + worklistEntity.getEndpoint() + ", userId=" + actorEndpoint);
            }

            // assignmentStateService.rememberPreviousIfChanged(worklistEntity, null, null, worklistEntity.getGroupCd());
            worklistEntity.setEndpoint(null);
            worklistEntity.setResName(null);
            worklistRepository.save(worklistEntity);

            if (rootInstId != null && roleName != null && assignType != null) {
                List<WorklistEntity> siblings = worklistRepository.findSiblingsForClaimState(rootInstId, roleName, scope, groupCd, assignType, actorEndpoint);
                if (siblings != null) {
                    for (WorklistEntity wl : siblings) {
                        if (wl == null) continue;
                        // assignmentStateService.rememberPreviousIfChanged(wl, null, null, wl.getGroupCd());
                        wl.setEndpoint(null);
                        wl.setResName(null);
                        worklistRepository.save(wl);
                    }
                }
            }
        } else {
            if (UEngineUtil.isNotEmpty(worklistEntity.getEndpoint())) {
                if (actorEndpoint.equals(worklistEntity.getEndpoint())) {
                    persistClaimedLane(worklistEntity);
                    return;
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Work item is already claimed by " + worklistEntity.getEndpoint());
            }
            // 1) 현재 taskId의 endpoint/resName 보강
            // assignmentStateService.rememberPrevious(worklistEntity);
            if (agentAssignment) {
                worklistEntity.setGroupCd(roleMapping.getGroupName());
                worklistEntity.setResName(null);
            }
            applyActorToWorklistIfEmpty(worklistEntity, actorEndpoint);
            worklistRepository.save(worklistEntity);


            // 2) 동일 역할 + 동일 groupCd/scope/assignType 그룹의 다른 workitem들도 함께 소유자 세팅
            if (rootInstId != null && roleName != null && assignType != null) {
                List<WorklistEntity> siblings = worklistRepository.findSiblingsForClaimState(rootInstId, roleName, scope, groupCd, assignType, null);
                if (siblings != null) {
                    for (WorklistEntity wl : siblings) {
                        if (wl == null) continue;
                        // assignmentStateService.rememberPrevious(wl);
                        if (agentAssignment) {
                            wl.setGroupCd(roleMapping.getGroupName());
                            wl.setResName(null);
                        }
                        applyActorToWorklistIfEmpty(wl, actorEndpoint);
                        worklistRepository.save(wl);
                    }
                }
            }

        }
        if (agentAssignment) {
            ProcessInstance instance = getProcessInstanceLocal(String.valueOf(worklistEntity.getInstId()));
            RoleMapping lane = instance.getRoleMapping(worklistEntity.getRoleName());
            if (lane != null) lane.setGroupName(worklistEntity.getGroupCd());
        }
        persistClaimedLane(worklistEntity);

        // ── [HOOK] 업무 배정  변경 ──────────────
        if (bpmLifecycleService != null) {
            bpmLifecycleService.onTaskAssignmentChanged(
                    worklistEntity, ProcessTransactionContext.getThreadLocalInstance());
        }

        assignmentStateService.finish(assignmentContext);
    }

    private void persistClaimedLane(WorklistEntity workitem) throws Exception {
        if (workitem.getInstId() == null || !hasText(workitem.getRoleName())) return;
        ProcessInstance instance = getProcessInstanceLocal(String.valueOf(workitem.getInstId()));
        RoleMapping mapping = instance.getRoleMapping(workitem.getRoleName());
        if (mapping == null) {
            mapping = RoleMapping.create();
            mapping.setName(workitem.getRoleName());
            mapping.setGroupName(workitem.getGroupCd());
            mapping.setScope(workitem.getScope());
            mapping.setAssignType(workitem.getAssignType());
            mapping.setDispatchingOption(workitem.getDispatchOption());
        }
        mapping.setEndpoint(workitem.getEndpoint());
        mapping.setResourceName(workitem.getResName());
        instance.putRoleMapping(workitem.getRoleName(), mapping);
    }

    /**
     * SKIP 요청값을 workitem.assignType 기준으로 검증한다.
     * - 0 USER: endpoint
     * - 3 GROUP: groupName + endpoint
     * - 4 ROLE: scope + endpoint
     * - 5 GROUP_ROLE: groupName + scope + endpoint
     */
    private void validateTaskSkipCommand(WorklistEntity workitem, TaskSkipCommand command) {
        if (command == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "command is required");
        }
        if (workitem == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Work item not found");
        }

        int assignType = workitem.getAssignType();
        if (!hasText(command.getEndpoint())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endpoint is required");
        }

        switch (assignType) {
            case Role.ASSIGNTYPE_USER:
                return;
            case Role.ASSIGNTYPE_GROUP:
                if (!hasText(command.getGroupName())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "groupName is required");
                }
                return;
            case Role.ASSIGNTYPE_ROLE:
                if (!hasText(command.getScope())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scope is required");
                }
                return;
            case Role.ASSIGNTYPE_GROUP_ROLE:
                if (!hasText(command.getGroupName())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "groupName is required");
                }
                if (!hasText(command.getScope())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scope is required");
                }
                return;
            default:
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Unsupported assignType for skip: " + assignType);
        }
    }

    /**
     * SKIP 처리자를 해당 Lane(roleName) 인스턴스 RoleMapping에 고정한다.
     * assignType/dispatchingOption은 workitem 고정값, endpoint/groupName/scope는 command 값을 세팅.
     */
    private void persistSkippedLane(ProcessInstance instance, WorklistEntity workitem, TaskSkipCommand command)
            throws Exception {
        RoleMapping mapping = RoleMapping.create();
        mapping.setName(workitem.getRoleName());
        mapping.setAssignType(workitem.getAssignType());
        mapping.setDispatchingOption(workitem.getDispatchOption());
        mapping.setEndpoint(command.getEndpoint().trim());
        mapping.setGroupName(hasText(command.getGroupName()) ? command.getGroupName().trim() : null);
        mapping.setScope(hasText(command.getScope()) ? command.getScope().trim() : null);
        try {
            mapping.fill();
        } catch (Exception ignore) {
        }
        instance.putRoleMapping(workitem.getRoleName(), mapping);
    }

    /**
     * SKIP 처리자(command)를 worklist에 무조건 덮어쓴다.
     */
    private void applySkippedActorToWorklist(WorklistEntity wl, TaskSkipCommand command) {
        if (wl == null || command == null || !hasText(command.getEndpoint())) {
            return;
        }

        String endpoint = command.getEndpoint().trim();
        wl.setEndpoint(endpoint);
        wl.setGroupCd(hasText(command.getGroupName()) ? command.getGroupName().trim() : null);
        wl.setScope(hasText(command.getScope()) ? command.getScope().trim() : null);

        try {
            RoleMapping rm = RoleMapping.create();
            rm.setEndpoint(endpoint);
            rm.setAssignType(wl.getAssignType());
            if (hasText(wl.getScope())) {
                rm.setScope(wl.getScope());
            }
            if (hasText(wl.getGroupCd())) {
                rm.setGroupName(wl.getGroupCd());
            }
            rm.fill();
            String filled = rm.getResourceName();
            if (UEngineUtil.isNotEmpty(filled)) {
                wl.setResName(filled);
            } else {
                wl.setResName(endpoint);
            }
        } catch (Exception ignore) {
            wl.setResName(endpoint);
        }
    }

    private void applyActorToWorklistIfEmpty(WorklistEntity wl, String actorEndpoint) {
        if (wl == null || actorEndpoint == null || actorEndpoint.trim().isEmpty()) return;

        if (!UEngineUtil.isNotEmpty(wl.getEndpoint())) {
            wl.setEndpoint(actorEndpoint);
        }

        if (!UEngineUtil.isNotEmpty(wl.getResName()) || (UEngineUtil.isNotEmpty(wl.getEndpoint()) && wl.getResName().equals(wl.getEndpoint()))) {
            try {
                RoleMapping rm = RoleMapping.create();
                if (rm != null) {
                    rm.setEndpoint(wl.getEndpoint());
                    if (UEngineUtil.isNotEmpty(wl.getScope())) rm.setScope(wl.getScope());
                    if (UEngineUtil.isNotEmpty(wl.getGroupCd())) rm.setGroupName(wl.getGroupCd());
                    rm.setAssignType(wl.getAssignType());
                    rm.fill();
                    String filled = rm.getResourceName();
                    if (UEngineUtil.isNotEmpty(filled)) wl.setResName(filled);
                }
            } catch (Exception ignore) {
            }
        }
    }

    private String normalizeDelegateTargetType(RoleMappingCommand command) {
        String targetType = command != null ? command.getTargetType() : null;
        if (targetType == null || targetType.trim().isEmpty()) {
            return "USER";
        }
        return targetType.trim().toUpperCase().replace("-", "_");
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String firstNotEmpty(String... values) {
        if (values == null) return null;
        for (String value : values) {
            if (hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private void validateDelegateRoleMapping(RoleMappingCommand command) {
        if (command == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "delegatedRoleMapping is required");
        }

        String targetType = normalizeDelegateTargetType(command);
        if ("USER".equals(targetType)) {
            if (!hasText(command.getEndpoint())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "delegatedRoleMapping.endpoint is required");
            }
            return;
        }
        if ("GROUP".equals(targetType)) {
            if (!hasText(command.getGroupName())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "delegatedRoleMapping.groupName is required");
            }
            return;
        }
        if ("ROLE".equals(targetType)) {
            if (!hasText(command.getScope())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "delegatedRoleMapping.scope is required");
            }
            return;
        }
        if ("GROUP_ROLE".equals(targetType) || "GROUPROLE".equals(targetType)) {
            if (!hasText(command.getGroupName()) || !hasText(command.getScope())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "delegatedRoleMapping.groupName and scope are required");
            }
            return;
        }

        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported delegatedRoleMapping.targetType: " + command.getTargetType());
    }

    private RoleMapping createDelegateRoleMapping(
            RoleMappingCommand command,
            ProcessInstance instance,
            HumanActivity humanActivity,
            String laneScope,
            String laneGroupName,
            int laneAssignType) throws Exception {
        String targetType = normalizeDelegateTargetType(command);

        if ("USER".equals(targetType)) {
            RoleMapping delegated = RoleMapping.create();
            String targetEndpoint = command.getEndpoint() != null ? command.getEndpoint().trim() : null;
            delegated.setEndpoint(targetEndpoint);

            if (command.getScope() != null) {
                delegated.setScope(command.getScope());
            } else if (UEngineUtil.isNotEmpty(laneScope) && !"null".equalsIgnoreCase(laneScope)) {
                delegated.setScope(laneScope);
            }

            if (command.getGroupName() != null) {
                delegated.setGroupName(command.getGroupName());
            } else if (UEngineUtil.isNotEmpty(laneGroupName) && !"null".equalsIgnoreCase(laneGroupName)) {
                delegated.setGroupName(laneGroupName);
            }

            if (command.getAssignType() != null) {
                delegated.setAssignType(command.getAssignType());
            } else {
                delegated.setAssignType(laneAssignType);
            }

            if (command.getResourceName() != null) {
                delegated.setResourceName(command.getResourceName());
            }

            try {
                delegated.fill();
            } catch (Exception ignore) {
            }
            return delegated;
        }

        String targetGroupName = command.getGroupName();
        if (!hasText(targetGroupName) && "ROLE".equals(targetType)
                && UEngineUtil.isNotEmpty(laneGroupName) && !"null".equalsIgnoreCase(laneGroupName)) {
            targetGroupName = laneGroupName;
        }

        String targetScope = command.getScope();
        if (!hasText(targetScope) && "GROUP".equals(targetType)
                && UEngineUtil.isNotEmpty(laneScope) && !"null".equalsIgnoreCase(laneScope)) {
            targetScope = laneScope;
        }

        IAMRoleResolutionContext resolutionContext = new IAMRoleResolutionContext();
        if (hasText(targetGroupName)) {
            resolutionContext.setGroupName(targetGroupName.trim());
        }
        if (hasText(targetScope)) {
            resolutionContext.setScope(targetScope.trim());
        }

        RoleMapping delegated = resolutionContext.getActualMapping(
                instance.getProcessDefinition(),
                instance,
                humanActivity != null ? humanActivity.getTracingTag() : null,
                new HashMap());

        boolean hasTargetGroupName = hasText(targetGroupName);
        boolean hasTargetScope = hasText(targetScope);
        if (command.getAssignType() != null) {
            delegated.setAssignType(command.getAssignType());
        } else if (hasTargetGroupName && hasTargetScope) {
            delegated.setAssignType(Role.ASSIGNTYPE_GROUP_ROLE);
        } else if (hasTargetGroupName) {
            delegated.setAssignType(Role.ASSIGNTYPE_GROUP);
        } else if (hasTargetScope) {
            delegated.setAssignType(Role.ASSIGNTYPE_ROLE);
        } else {
            delegated.setAssignType(laneAssignType);
        }

        if (command.getResourceName() != null) {
            delegated.setResourceName(command.getResourceName());
        }
        return delegated;
    }

    /**
     * WorkItem 위임(Delegation)
     *
     * - delegateOnlyForWorkitem=false(기본): 완전 이관(인스턴스 레벨 RoleMapping 변경 + 새 workitem 생성)
     * - delegateOnlyForWorkitem=true: 원소유 유지(workitem만 위임, 인스턴스 레벨 RoleMapping 유지)
     *
     * 권한 체크(기본): 현재 task의 endpoint(담당자)와 로그인 사용자ID가 일치해야 위임 가능.
     */
    @RequestMapping(value = "/work-item/{taskId}/delegate", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @org.springframework.transaction.annotation.Transactional
    @ProcessTransactional // important!
    public WorkItemResource delegateWorkItem(
            @PathVariable("taskId") String taskId,
            @RequestBody RoleMappingCommand delegatedRoleMapping,
            @RequestParam(value = "delegateOnlyForWorkitem", required = false, defaultValue = "false") boolean delegateOnlyForWorkitem)
            throws Exception {

        if (taskId == null || taskId.equals("null")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId is required");
        }

        validateDelegateRoleMapping(delegatedRoleMapping);

        // 로그인 사용자 컨텍스트(권한/로깅/RoleResolution 등) 설정
        String userId = SecurityAwareServletFilter.getUserId();
        if (userId != null) {
            GlobalContext.setUserId(userId);
        }

        WorklistEntity worklistEntity = worklistRepository.findById(new Long(taskId)).orElse(null);
        if (worklistEntity == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        }

        String instanceId = worklistEntity.getInstId().toString();
        ProcessInstance instance = getProcessInstanceLocal(instanceId);

        // completeWorkItem 과 동일: worklist.execScope 를 항상 맞춤(null 포함).
        // 캐시된 인스턴스에 이전 스코프가 남으면 getTaskIds() 가 다른 브랜치 taskId 를 읽을 수 있다.
        instance.setExecutionScope(worklistEntity.getExecScope());

        HumanActivity humanActivity = ((HumanActivity) instance.getProcessDefinition()
                .getActivity(worklistEntity.getTrcTag()));

        // 현재 담당자(Worklist 기준 우선, 없으면 ActualMapping fallback)
        String currentOwner = worklistEntity.getEndpoint();
        try {
            if ((currentOwner == null || currentOwner.trim().isEmpty()) && humanActivity != null) {
                RoleMapping actual = humanActivity.getActualMapping(instance);
                if (actual != null) {
                    currentOwner = actual.getEndpoint();
                }
            }
        } catch (Exception ignore) {
        }

        // 권한 체크: 로그인 사용자ID가 있고, 현재 담당자가 확인되면 일치해야 함
        if (userId != null && currentOwner != null && !userId.equals(currentOwner)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "No permission to delegate this task. currentOwner=" + currentOwner + ", userId=" + userId);
        }

        // 실행 중이 아니면 위임 불가(알림 workitem은 정책에 따라 허용할 수 있으나, 기본은 차단)
        if (!instance.isRunning(humanActivity.getTracingTag()) && !humanActivity.isNotificationWorkitem()) {
            throw new UEngineException("Illegal delegation for workitem [" + humanActivity + ":"
                    + humanActivity.getStatus(instance) + "]: Already closed or illegal status.");
        }

        // HumanActivity.delegate 는 인스턴스 속성의 taskId[0] 만 갱신하므로,
        // 요청 taskId 로 항상 pin 한다(스코프 불일치·유실·다른 taskId 잔존 방지).
        humanActivity.setTaskIds(instance, new String[] { taskId });

        // DelegateTest의 동작과 동일하게 kernel 메서드 호출
        String laneScope = worklistEntity.getScope();
        String laneGroupName = worklistEntity.getGroupCd();
        int laneAssignType = worklistEntity.getAssignType();
        // 위임자(A) 정보 — updateWorkItem 이 동일 엔티티 endpoint 를 B 로 바꾸기 전에 캡처
        String prevEndpoint = UEngineUtil.isNotEmpty(currentOwner) ? currentOwner.trim() : null;
        String prevGroupCd = worklistEntity.getGroupCd();
        String prevUserName = worklistEntity.getResName();

        RoleMapping delegated = createDelegateRoleMapping(
                delegatedRoleMapping,
                instance,
                humanActivity,
                laneScope,
                laneGroupName,
                laneAssignType);
        WorkItemAssignmentStateService.AssignmentChangeContext assignmentContext =
                assignmentStateService.begin(worklistEntity);
        assignmentStateService.rememberPrevious(worklistEntity);
        worklistEntity.setDelegated(Boolean.TRUE);
        worklistRepository.save(worklistEntity);
        humanActivity.delegate(instance, delegated, delegateOnlyForWorkitem);

        // 같은 Lane(roleName)의 병렬 태스크들도 동일 사용자로 재할당(NEW/RUNNING만)
        try {
            Long rootInstId = worklistEntity.getRootInstId() == null ? worklistEntity.getInstId() : worklistEntity.getRootInstId().longValue();
            if (rootInstId != null) {
                List<WorklistEntity> currents = worklistRepository.findCurrentWorkItemByInstId(rootInstId);
                if (currents != null) {
                    String laneRoleName = worklistEntity.getRoleName();
                    String targetEndpoint = delegated != null ? delegated.getEndpoint() : null;
                    String targetResName = delegated != null ? delegated.getResourceName() : null;
                    String targetScope = delegated != null ? delegated.getScope() : null;
                    String targetGroupName = delegated != null ? delegated.getGroupName() : null;
                    int targetAssignType = delegated != null ? delegated.getAssignType() : 0;

                    for (WorklistEntity wl : currents) {
                        if (wl == null) continue;
                        if (laneRoleName == null || !laneRoleName.equals(wl.getRoleName())) continue;

                        String targetWorkitemEndpoint = UEngineUtil.isNotEmpty(targetEndpoint)
                                ? targetEndpoint
                                : null;
                        String targetWorkitemResName = UEngineUtil.isNotEmpty(targetEndpoint)
                                ? (UEngineUtil.isNotEmpty(targetResName) ? targetResName : targetEndpoint)
                                : null;
                        String targetWorkitemGroupCd = UEngineUtil.isNotEmpty(targetGroupName)
                                && !"null".equalsIgnoreCase(targetGroupName)
                                ? targetGroupName
                                : wl.getGroupCd();
                        assignmentStateService.rememberPreviousIfChanged(
                                wl,
                                targetWorkitemEndpoint,
                                targetWorkitemResName,
                                targetWorkitemGroupCd);

                        // 기존 Lane 속성 유지(위임 후 생성된 신규 workitem이 groupCd/scope/assignType을 잃는 문제 보정 포함)
                        if (UEngineUtil.isNotEmpty(targetScope) && !"null".equalsIgnoreCase(targetScope)) {
                            wl.setScope(targetScope);
                        } else if (!UEngineUtil.isNotEmpty(wl.getScope()) || "null".equalsIgnoreCase(wl.getScope())) {
                            if (UEngineUtil.isNotEmpty(laneScope) && !"null".equalsIgnoreCase(laneScope)) wl.setScope(laneScope);
                        }
                        if (UEngineUtil.isNotEmpty(targetGroupName) && !"null".equalsIgnoreCase(targetGroupName)) {
                            wl.setGroupCd(targetGroupName);
                        } else if (!UEngineUtil.isNotEmpty(wl.getGroupCd()) || "null".equalsIgnoreCase(wl.getGroupCd())) {
                            if (UEngineUtil.isNotEmpty(laneGroupName) && !"null".equalsIgnoreCase(laneGroupName)) wl.setGroupCd(laneGroupName);
                        }
                        if (targetAssignType != 0) {
                            wl.setAssignType(targetAssignType);
                        } else if (wl.getAssignType() == 0 && laneAssignType != 0) {
                            wl.setAssignType(laneAssignType);
                        }

                        if (UEngineUtil.isNotEmpty(targetEndpoint)) {
                            wl.setEndpoint(targetEndpoint);
                            wl.setResName(UEngineUtil.isNotEmpty(targetResName) ? targetResName : targetEndpoint);

                            // 혹시 resName이 비어있으면 endpoint 기반 fill로 보강
                            applyActorToWorklistIfEmpty(wl, targetEndpoint);

                            // A→B 위임: 현재 처리자=B, 이전 처리자=A (값 존재 시에만 prev* 세팅)
                            if (UEngineUtil.isNotEmpty(prevEndpoint)) {
                                wl.setPrevEndpoint(prevEndpoint);
                            }
                            if (UEngineUtil.isNotEmpty(prevGroupCd)) {
                                wl.setPrevGroupCd(prevGroupCd);
                            }
                            if (UEngineUtil.isNotEmpty(prevUserName)) {
                                wl.setPrevUserName(prevUserName);
                            }
                            wl.setDelegated(Boolean.TRUE);
                        } else {
                            wl.setEndpoint(null);
                            wl.setResName(null);
                        }
                        worklistRepository.save(wl);
                    }
                }
            }
        } catch (Exception ignore) {
        }
        assignmentStateService.finish(assignmentContext);

        // 완전 이관이면 새 taskId가 생길 수 있으므로, 현재 taskIds 기준으로 리턴
        String resultTaskId = taskId;
        try {
            String[] taskIds = humanActivity.getTaskIds(instance);
            if (taskIds != null && taskIds.length > 0 && taskIds[0] != null && taskIds[0].trim().length() > 0) {
                resultTaskId = taskIds[0];
            }
        } catch (Exception ignore) {
        }

        // 감사 로그: 위임·Lane 재할당 등 모두 완료 후 기록
        // if (instanceAuditRecorder != null) {
        //     Long rootInstId = worklistEntity.getRootInstId() != null ? worklistEntity.getRootInstId().longValue() : worklistEntity.getInstId();
        //     Long instId = worklistEntity.getInstId();
        //     instanceAuditRecorder.recordTaskDelegation(rootInstId, instId, worklistEntity.getTrcTag(), taskId,
        //             currentOwner, delegated != null ? delegated.getEndpoint() : null, delegateOnlyForWorkitem, userId);
        // }

        return getWorkItem(resultTaskId);
    }

    /**
     * 관리자 레인 담당자 재배정 (기존 DTO의 taskId로 인스턴스와 레인을 식별).
    */
    @RequestMapping(value = "/work-item/{taskId}/reassignment", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @ProcessTransactional // important!
    public WorkItemResource reassignWorkItem(
        @PathVariable("taskId") String taskId,
        @RequestBody RoleMappingCommand assignment) throws Exception {
        if (taskId == null || taskId.equals("null") || assignment == null || assignment.getEndpoint() == null || assignment.getEndpoint().trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId and assignment endpoint are required");
        }
        WorklistEntity worklist = worklistRepository.findById(Long.parseLong(taskId)).orElse(null);
        if (worklist == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        if (!"NEW".equalsIgnoreCase(worklist.getStatus()) && !"RUNNING".equalsIgnoreCase(worklist.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active work items can be reassigned");
        }
        if (!hasText(worklist.getRoleName())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Work item lane role is required for reassignment");
        }
        WorkItemAssignmentStateService.AssignmentChangeContext assignmentContext =
                assignmentStateService.begin(worklist);
        String targetEndpoint = assignment.getEndpoint().trim();
        String targetResName = hasText(assignment.getResourceName())
                ? assignment.getResourceName().trim()
                : targetEndpoint;
        String targetGroupCd = assignment.getGroupName();

        ProcessInstance instance = getProcessInstanceLocal(String.valueOf(worklist.getInstId()));
        RoleMapping laneMapping = instance.getRoleMapping(worklist.getRoleName());
        if (laneMapping == null) {
            laneMapping = RoleMapping.create();
            laneMapping.setName(worklist.getRoleName());
            laneMapping.setScope(worklist.getScope());
            laneMapping.setGroupName(worklist.getGroupCd());
            laneMapping.setAssignType(worklist.getAssignType());
        }
        laneMapping.setEndpoint(targetEndpoint);
        laneMapping.setResourceName(targetResName);
        if (targetGroupCd != null) {
            laneMapping.setGroupName(targetGroupCd);
        }
        instance.putRoleMapping(worklist.getRoleName(), laneMapping);

        List<WorklistEntity> changed = assignmentStateService.reassignActiveLane(
                worklist.getInstId(),
                worklist.getRoleName(),
                targetEndpoint,
                targetResName,
                targetGroupCd);
        if (changed.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No active work items found in the lane");
        }
        if (bpmLifecycleService != null) {
            for (WorklistEntity changedWorkitem : changed) {
                bpmLifecycleService.onTaskAssignmentChanged(
                        changedWorkitem, ProcessTransactionContext.getThreadLocalInstance());
            }
        }
        assignmentStateService.finish(assignmentContext);
        return getWorkItem(taskId);
    }

    static void validateCompletionOwner(WorklistEntity worklist, String actorEndpoint) {
        if (worklist == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Work item not found");
        }
        if (!UEngineUtil.isNotEmpty(worklist.getEndpoint())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Work item must be claimed before completion");
        }
        if (!UEngineUtil.isNotEmpty(actorEndpoint)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Completion actor is required");
        }
        if (!worklist.getEndpoint().equals(actorEndpoint.trim())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only the current work item owner can complete this task");
        }
    }

    private static String currentActorEndpoint() {
        String actorEndpoint = null;
        UserContext userContext = UserContext.getThreadLocalInstance();
        if (userContext != null) {
            actorEndpoint = userContext.getUserId();
        }
        if (!UEngineUtil.isNotEmpty(actorEndpoint)) {
            actorEndpoint = SecurityAwareServletFilter.getUserId();
        }
        return UEngineUtil.isNotEmpty(actorEndpoint) ? actorEndpoint.trim() : null;
    }


    /**
     * 태스크 반송 가능여부 + 후보 목록
     *
     * - 정책: "실행 전(previous) 태스크"만 후보로 노출 (Activity.getPreviousActivities() 기반)
     * - 이전 태스크가 복수(병렬/분기 등)인 경우, previousActivities의 모든 HumanActivity를 후보로 제공
     * - 반송 시 기존 태스크 삭제 금지: return 실행에서는 현재 workitem을 SUSPENDED로 업데이트하고,
     */
    @RequestMapping(value = "/work-item/{taskId}/return/availability", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public TaskReturnAvailability getTaskReturnAvailability(@PathVariable("taskId") String taskId) throws Exception {
        if (taskId == null || taskId.equals("null")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId is required");
        }

        WorklistEntity current = worklistRepository.findById(new Long(taskId)).orElse(null);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        }

        // 권한/컨텍스트 설정(가능여부 판단에 사용될 수 있음)
        String userId = SecurityAwareServletFilter.getUserId();
        if (userId != null) {
            GlobalContext.setUserId(userId);
        }

        String instanceId = String.valueOf(current.getInstId());
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Instance not found for taskId=" + taskId);
        }

        Activity currentActivity = instance.getProcessDefinition().getActivity(current.getTrcTag());
        if (!(currentActivity instanceof HumanActivity)) {
            return TaskReturnAvailability.disabled("Human task only.");
        }

        HumanActivity humanActivity = (HumanActivity) currentActivity;
        if (!instance.isRunning(humanActivity.getTracingTag()) && !humanActivity.isNotificationWorkitem()) {
            return TaskReturnAvailability.disabled("Already closed or illegal status.");
        }

        Long rootInstId = current.getRootInstId() == null ? current.getInstId() : current.getRootInstId().longValue();

        // 실행 직전(previous) HumanActivity를 후보로 사용
        // - 병렬 Join에서는 구조적 previous 가 split 지점으로 튀는 경우가 있어,
        //   "정의 그래프(incoming sequence flow)" 기준으로 역방향 탐색하여 join 직전 HumanTask를 찾는다.
        List<Activity> previousHumanActivities = collectPreviousHumanActivities(currentActivity, current.getTrcTag());
        if (previousHumanActivities == null || previousHumanActivities.isEmpty()) {
            return TaskReturnAvailability.disabled("No previous human tasks.");
        }

        // UI 표시를 위해, 이전 activity(tracingTag)에 대응되는 최근 종료(Completed/Skipped) workitem 정보를 보강
        List<WorklistEntity> history = processInstanceRepository.findAllWorklistsByRootInstId(rootInstId);

        List<TaskReturnCandidate> candidates = new ArrayList<>();
        for (Activity prev : previousHumanActivities) {
            if (prev == null) continue;

            // 기본: 자기 자신은 후보에서 제외
            if (prev.getTracingTag() != null && prev.getTracingTag().equals(current.getTrcTag())) {
                continue;
            }

            WorklistEntity best = null;
            if (history != null) {
                // 1차: execScope가 있으면 동일 execScope만 우선 매칭
                boolean hasExecScope = current.getExecScope() != null && current.getExecScope().trim().length() > 0;
                for (WorklistEntity wl : history) {
                    if (wl == null) continue;
                    if (wl.getTrcTag() == null) continue;
                    if (!wl.getTrcTag().equals(prev.getTracingTag())) continue;
                    if (wl.getStatus() == null) continue;
                    if (!(wl.getStatus().equalsIgnoreCase("COMPLETED") || wl.getStatus().equalsIgnoreCase("SKIPPED"))) {
                        continue;
                    }

                    if (hasExecScope) {
                        if (wl.getExecScope() == null) continue;
                        if (!current.getExecScope().equals(wl.getExecScope())) continue;
                    }

                    if (best == null) {
                        best = wl;
                        continue;
                    }

                    Date bestEnd = best.getEndDate();
                    Date wlEnd = wl.getEndDate();
                    if (bestEnd == null && wlEnd != null) {
                        best = wl;
                    } else if (bestEnd != null && wlEnd != null && wlEnd.after(bestEnd)) {
                        best = wl;
                    } else if (bestEnd == null && wlEnd == null && wl.getTaskId() != null && best.getTaskId() != null
                            && wl.getTaskId() > best.getTaskId()) {
                        best = wl;
                    }
                }

                // 2차: execScope 매칭이 실패했으면 scope 무시하고 매칭
                if (best == null && hasExecScope) {
                    for (WorklistEntity wl : history) {
                        if (wl == null) continue;
                        if (wl.getTrcTag() == null) continue;
                        if (!wl.getTrcTag().equals(prev.getTracingTag())) continue;
                        if (wl.getStatus() == null) continue;
                        if (!(wl.getStatus().equalsIgnoreCase("COMPLETED") || wl.getStatus().equalsIgnoreCase("SKIPPED"))) {
                            continue;
                        }

                        if (best == null) {
                            best = wl;
                            continue;
                        }

                        Date bestEnd = best.getEndDate();
                        Date wlEnd = wl.getEndDate();
                        if (bestEnd == null && wlEnd != null) {
                            best = wl;
                        } else if (bestEnd != null && wlEnd != null && wlEnd.after(bestEnd)) {
                            best = wl;
                        } else if (bestEnd == null && wlEnd == null && wl.getTaskId() != null && best.getTaskId() != null
                                && wl.getTaskId() > best.getTaskId()) {
                            best = wl;
                        }
                    }
                }
            }

            TaskReturnCandidate c = new TaskReturnCandidate();
            c.setTracingTag(prev.getTracingTag());
            c.setActivityName(prev.getName());

            // 실제 수행(종료) 이력이 있는 태스크만 후보로 노출
            // - 모델 상으로는 이전이지만 이번 인스턴스에서 실행되지 않은 분기/태스크는 제외
            if (best == null) {
                continue;
            }

            c.setTaskId(best.getTaskId());
            c.setEndpoint(best.getEndpoint());
            c.setCompletedAt(best.getEndDate());
            c.setExecScope(best.getExecScope());

            candidates.add(c);
        }

        if (candidates.isEmpty()) {
            return TaskReturnAvailability.disabled("No previous human tasks.");
        }

        return TaskReturnAvailability.enabled(candidates);
    }

    /**
     * 현재 액티비티의 "직전" HumanActivity 후보를 수집합니다.
     * - previous 가 Gateway/Flow 노드로만 떨어지는 경우를 위해, HumanActivity가 나올 때까지 역방향으로 탐색합니다.
     * - HumanActivity를 발견하면 해당 노드는 후보로 추가하고 더 이상 그 뒤로는 확장하지 않습니다(직전 후보만).
     */
    private List<Activity> collectPreviousHumanActivities(Activity currentActivity, String excludeTracingTag) {
        if (currentActivity == null) return java.util.Collections.emptyList();

        // tracingTag 기준으로 방문 체크(동일 노드 중복/루프 방지)
        java.util.Set<String> visited = new java.util.HashSet<>();
        java.util.Deque<Activity> queue = new java.util.ArrayDeque<>();
        java.util.List<Activity> result = new java.util.ArrayList<>();
        java.util.Set<String> addedTracingTags = new java.util.LinkedHashSet<>();

        // 1) 우선: 그래프 기반 incoming sequence flow 사용 (BPMN join의 "직전"을 가장 정확히 표현)
        java.util.List<org.uengine.kernel.bpmn.SequenceFlow> incomings = currentActivity.getIncomingSequenceFlows();
        if (incomings != null && !incomings.isEmpty()) {
            for (org.uengine.kernel.bpmn.SequenceFlow f : incomings) {
                if (f == null) continue;
                Activity src = f.getSourceActivity();
                if (src != null) {
                    queue.add(src);
                }
            }
        } else {
            // 2) fallback: 기존 previousActivities (그래프가 구성되지 않은 모델 대비)
            Vector prevs = currentActivity.getPreviousActivities();
            if (prevs != null) {
                for (Object obj : prevs) {
                    if (obj instanceof Activity) {
                        queue.add((Activity) obj);
                    }
                }
            }
        }

        int guard = 0;
        while (!queue.isEmpty() && guard++ < 5000) {
            Activity a = queue.poll();
            if (a == null) continue;

            String tag = a.getTracingTag();
            if (tag != null) {
                if (!visited.add(tag)) continue;
            }
            if (tag != null && excludeTracingTag != null && tag.equals(excludeTracingTag)) {
                continue;
            }

            if (a instanceof HumanActivity) {
                // tracingTag 가 null 인 경우도 방어적으로 허용하되, 중복 방지를 위해 tag 기준 우선 사용
                if (tag == null || addedTracingTags.add(tag)) {
                    result.add(a);
                }
                continue;
            }

            // non-human 노드는 계속 upstream 탐색
            java.util.List<org.uengine.kernel.bpmn.SequenceFlow> moreIncomings = a.getIncomingSequenceFlows();
            if (moreIncomings != null && !moreIncomings.isEmpty()) {
                for (org.uengine.kernel.bpmn.SequenceFlow f : moreIncomings) {
                    if (f == null) continue;
                    Activity src = f.getSourceActivity();
                    if (src != null) queue.add(src);
                }
            } else {
                Vector more = a.getPreviousActivities();
                if (more != null) {
                    for (Object obj : more) {
                        if (obj instanceof Activity) {
                            queue.add((Activity) obj);
                        }
                    }
                }
            }
        }

        return result;
    }


    @RequestMapping(value = "/work-item/{taskId}/return", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    public TaskReturnResult returnWorkItem(
            @PathVariable("taskId") String taskId,
            @RequestBody TaskReturnCommand command) throws Exception {

        if (taskId == null || taskId.equals("null")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId is required");
        }
        if (command == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "command is required");
        }

        // 요청 사용자(현재 로그인 사용자) 컨텍스트
        String requestUserId = UserContext.getThreadLocalInstance().getUserId();
        if (requestUserId == null || requestUserId.trim().isEmpty()) {
            requestUserId = SecurityAwareServletFilter.getUserId();
        }
        if (requestUserId != null && requestUserId.trim().length() > 0) {
            GlobalContext.setUserId(requestUserId);
        }

        WorklistEntity current = worklistRepository.findById(new Long(taskId)).orElse(null);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        }

        String instanceId = String.valueOf(current.getInstId());
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Instance not found for taskId=" + taskId);
        }

        Activity currentActivity = instance.getProcessDefinition().getActivity(current.getTrcTag());
        if (!(currentActivity instanceof HumanActivity)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Human task only.");
        }
        HumanActivity humanActivity = (HumanActivity) currentActivity;

        // 권한 체크: 현재 담당자(Worklist 우선, 없으면 ActualMapping fallback)
        String currentOwner = current.getEndpoint();
        try {
            if ((currentOwner == null || currentOwner.trim().isEmpty()) && humanActivity != null) {
                RoleMapping actual = humanActivity.getActualMapping(instance);
                if (actual != null) {
                    currentOwner = actual.getEndpoint();
                }
            }
        } catch (Exception ignore) {
        }
        if (requestUserId != null && currentOwner != null && !requestUserId.equals(currentOwner)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "No permission to return this task. currentOwner=" + currentOwner + ", userId=" + requestUserId);
        }

        // 실행 중이 아니면 반송 불가(알림 workitem은 정책에 따라 허용)
        if (!instance.isRunning(humanActivity.getTracingTag()) && !humanActivity.isNotificationWorkitem()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Illegal return for workitem [" + humanActivity + ":" + humanActivity.getStatus(instance)
                            + "]: Already closed or illegal status.");
        }

        // 후보/가능여부 재검증(TOCTOU 방지)
        TaskReturnAvailability availability = getTaskReturnAvailability(taskId);
        if (!availability.isEnabled() || availability.getCandidates() == null || availability.getCandidates().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    availability.getReason() != null ? availability.getReason() : "Not allowed.");
        }

        String targetTracingTag = null;
        String targetExecScope = null;

        TaskReturnCandidate hit = null;
        if (command.getTaskId() != null) {
            Long targetTaskId = command.getTaskId();
            for (TaskReturnCandidate c : availability.getCandidates()) {
                if (c != null && c.getTaskId() != null && c.getTaskId().equals(targetTaskId)) {
                    hit = c;
                    break;
                }
            }
            if (hit == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetTaskId is not a valid candidate.");
            }
            targetTracingTag = hit.getTracingTag();
            targetExecScope = hit.getExecScope();
        } else if (command.getTracingTag() != null && command.getTracingTag().trim().length() > 0) {
            String requested = command.getTracingTag().trim();
            for (TaskReturnCandidate c : availability.getCandidates()) {
                if (c != null && requested.equals(c.getTracingTag())) {
                    hit = c;
                    break;
                }
            }
            if (hit == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "tracingTag is not a valid candidate.");
            }
            targetTracingTag = hit.getTracingTag();
            targetExecScope = (command.getExecScope() != null && command.getExecScope().trim().length() > 0)
                    ? command.getExecScope().trim()
                    : hit.getExecScope();
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetTaskId or tracingTag is required.");
        }

        // 엔진 재실행(backToHere) 시 workitem이 "이전 담당자(B)"에게 생성되도록 컨텍스트 전환
        // - HumanActivity.getActualMapping()의 일부 권한/initiator 체크는 UserContext 기반으로 수행됨
        // - 따라서 backToHere 수행 동안만 UserContext/GlobalContext를 후보 endpoint로 잠깐 바꾼 뒤 원복한다.
        String engineUserId = null;
        if (hit != null && hit.getEndpoint() != null && hit.getEndpoint().trim().length() > 0) {
            engineUserId = hit.getEndpoint().trim();
        }
        if (engineUserId == null) {
            engineUserId = requestUserId;
        }
        String originalUserId = UserContext.getThreadLocalInstance().getUserId();
        String originalGlobalUserId = GlobalContext.getUserId();

        // 반송은 "삭제"가 아닌 "상태 업데이트 + 새 workitem 생성"이어야 함
        // - decision/reason은 "이전 담당자(B)에게 생성되는 새 태스크"에만 기록한다.
        current.setStatus(DefaultWorkList.WORKITEM_STATUS_SUSPENDED);
        if (command.getReason() != null && command.getReason().trim().length() > 0) {
            String existing = current.getDescription();
            String reason = command.getReason().trim();
            String msg = "[RETURN] to=" + targetTracingTag + " reason=" + reason;
            current.setDescription(existing == null || existing.trim().isEmpty() ? msg : (existing + "\n" + msg));
        }
        worklistRepository.save(current);

        // 목표 taskId(이전 담당자의 태스크 레코드)가 존재하면, 그 레코드에만 decision/reason을 기록한다.
        // - 과거 반송 기록을 덮어쓰지 않도록, decision이 이미 존재하면 수정하지 않는다.
        if (hit != null && hit.getTaskId() != null) {
            try {
                WorklistEntity targetWorkItem = worklistRepository.findById(hit.getTaskId()).orElse(null);
                if (targetWorkItem != null) {
                    if (targetWorkItem.getDecision() == null || targetWorkItem.getDecision().trim().isEmpty()) {
                        targetWorkItem.setDecision("RETURN");
                    }
                    if ((targetWorkItem.getReason() == null || targetWorkItem.getReason().trim().isEmpty())
                            && command.getReason() != null && !command.getReason().trim().isEmpty()) {
                        targetWorkItem.setReason(command.getReason()); // 그대로 저장
                    }
                    worklistRepository.save(targetWorkItem);
                }
            } catch (Exception ignore) {
            }
        }

        // execScope(있으면) 반영 후 backToHere 실행 → 엔진이 상태(Activity.STATUS_*)를 갱신하고 새 workitem을 추가로 생성
        if (targetExecScope != null && targetExecScope.trim().length() > 0) {
            instance.setExecutionScope(targetExecScope.trim());
        }

        Activity targetActivity = instance.getProcessDefinition().getActivity(targetTracingTag);
        if (targetActivity == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Target activity not found: " + targetTracingTag);
        }
        try {
            if (engineUserId != null && engineUserId.trim().length() > 0) {
                UserContext.getThreadLocalInstance().setUserId(engineUserId);
                GlobalContext.setUserId(engineUserId);
            }
            targetActivity.backToHere(instance);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Return failed: " + e.getMessage(), e);
        } finally {
            // 요청자 컨텍스트 원복
            UserContext.getThreadLocalInstance().setUserId(originalUserId);
            if (originalGlobalUserId != null) {
                GlobalContext.setUserId(originalGlobalUserId);
            }
        }

        Long rootInstId = current.getRootInstId() == null ? current.getInstId() : current.getRootInstId().longValue();
        List<WorklistEntity> currents = worklistRepository.findCurrentWorkItemByInstId(rootInstId);
        List<Long> currentTaskIds = new ArrayList<>();
        if (currents != null) {
            for (WorklistEntity wl : currents) {
                if (wl != null && wl.getTaskId() != null) {
                    currentTaskIds.add(wl.getTaskId());
                }
            }
        }

        TaskReturnResult result = new TaskReturnResult();
        result.setInstanceId(instanceId);
        result.setRootInstId(rootInstId);
        result.setTargetTracingTag(targetTracingTag);
        result.setCurrentTaskIds(currentTaskIds);
        return result;
    }

    /**
     * 태스크 SKIP(건너뛰기) 가능 여부 조회
     *
     * 기본 정책(보수적):
     * - HumanActivity + 실행 중이어야 함
     * - BoundaryEvent(attachedToRef)가 붙어있으면 SKIP 불가(부작용/미처리 이벤트 방지)
     * - 현재 execScope 기준으로 다음으로 진행 가능한 액티비티가 1개 이상 있어야 함
     */
    @RequestMapping(value = "/work-item/{taskId}/skip/availability", method = RequestMethod.GET, produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public TaskSkipAvailability getTaskSkipAvailability(@PathVariable("taskId") String taskId) throws Exception {
        if (taskId == null || taskId.equals("null")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId is required");
        }

        WorklistEntity current = worklistRepository.findById(new Long(taskId)).orElse(null);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        }

        String instanceId = String.valueOf(current.getInstId());
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Instance not found for taskId=" + taskId);
        }

        Activity currentActivity = instance.getProcessDefinition().getActivity(current.getTrcTag());
        if (!(currentActivity instanceof HumanActivity)) {
            return TaskSkipAvailability.disabled("Human task only.");
        }

        HumanActivity humanActivity = (HumanActivity) currentActivity;

        // 일반적인 SKIP 가능 조건(Activity.isSkippable + 실행중)
        String status = humanActivity.getStatus(instance);
        if (!Activity.isSkippable(status) || (!instance.isRunning(humanActivity.getTracingTag()) && !humanActivity.isNotificationWorkitem())) {
            return TaskSkipAvailability.disabled("Already closed or illegal status.");
        }

        // Notification workitem은 기본적으로 SKIP 대상에서 제외(정책)
        if (humanActivity.isNotificationWorkitem()) {
            return TaskSkipAvailability.disabled("Notification workitem is not skippable.");
        }

        // BoundaryEvent(attachedToRef)가 붙어있으면 SKIP 불가(후속 이벤트/보상 처리 누락 방지)
        try {
            List<Activity> all = instance.getProcessDefinition().getChildActivities();
            if (all != null) {
                for (Activity a : all) {
                    if (a instanceof org.uengine.kernel.bpmn.Event) {
                        org.uengine.kernel.bpmn.Event ev = (org.uengine.kernel.bpmn.Event) a;
                        if (ev.getAttachedToRef() != null && ev.getAttachedToRef().equals(humanActivity.getTracingTag())) {
                            return TaskSkipAvailability.disabled("Boundary event attached: " + ev.getTracingTag());
                        }
                    }
                }
            }
        } catch (Exception ignore) {
        }

        // 정의(xml) + 현재 인스턴스 상태 기준으로 다음 진행 가능 여부를 확인(조건 분기 포함)
        try {
            String scope = current.getExecScope();
            List<Activity> nexts = humanActivity.getPossibleNextActivities(instance, scope);
            if (nexts == null || nexts.isEmpty()) {
                return TaskSkipAvailability.disabled("No possible next activity from current state.");
            }
        } catch (Exception e) {
            return TaskSkipAvailability.disabled("Cannot evaluate next activities: " + e.getMessage());
        }

        // ---------------- 변수 매핑 기반 SKIP 가능 여부(정적 분석, 보수적) ----------------
        try {
            TaskSkipAnalyzer.SkipVarReference hit = TaskSkipAnalyzer.findFirstBlockingReference(
                    instance,
                    humanActivity,
                    new TaskSkipAnalyzer.DefinitionResolver() {
                        @Override
                        public ProcessDefinition resolve(String definitionId, String version) throws Exception {
                            Object defObj = definitionService.getDefinition(definitionId, version);
                            if (defObj instanceof ProcessDefinition) {
                                return (ProcessDefinition) defObj;
                            }
                            return null;
                        }
                    });
            if (hit != null) {
                return TaskSkipAvailability.disabled("Uses mapped variable later: " + hit.varName
                        + " at " + hit.whereTracingTag + (hit.whereType != null ? (" (" + hit.whereType + ")") : ""));
            }
        } catch (Exception e) {
            // 분석 실패 시 보수적으로 불가 처리(원치 않으면 enabled로 바꿀 수 있음)
            return TaskSkipAvailability.disabled("Cannot analyze variable mapping usage: " + e.getMessage());
        }

        return TaskSkipAvailability.enabled();
    }

    /**
     * 태스크 SKIP 실행
     * - 기존 프로세스 변수를 유지한 채 업무 완료 경로로 처리
     * - worklist와 엔진 완료 처리 후 다음 태스크로 진행
     */
    @RequestMapping(value = "/work-item/{taskId}/skip", method = RequestMethod.POST, produces = "application/json;charset=UTF-8")
    @ProcessTransactional
    @Transactional(rollbackFor = { Exception.class })
    public TaskSkipResult skipWorkItem(@PathVariable("taskId") String taskId, @RequestBody TaskSkipCommand command) throws Exception {

        if (taskId == null || taskId.equals("null")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "taskId is required");
        }

        WorklistEntity current = worklistRepository.findById(new Long(taskId)).orElse(null);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such work item where taskId = " + taskId);
        }

        // assignType 기준 필수값 검증 후 command 값을 무조건 사용
        validateTaskSkipCommand(current, command);

        // 요청 사용자 컨텍스트
        String requestUserId = command.getEndpoint().trim();
        GlobalContext.setUserId(requestUserId);

        String instanceId = String.valueOf(current.getInstId());
        ProcessInstance instance = getProcessInstanceLocal(instanceId);
        if (instance == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Instance not found for taskId=" + taskId);
        }

        Activity currentActivity = instance.getProcessDefinition().getActivity(current.getTrcTag());
        if (!(currentActivity instanceof HumanActivity)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Human task only.");
        }
        HumanActivity humanActivity = (HumanActivity) currentActivity;

        // 가능여부 재검증(TOCTOU 방지)
        TaskSkipAvailability availability = getTaskSkipAvailability(taskId);
        if (!availability.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    availability.getReason() != null ? availability.getReason() : "Not allowed.");
        }

        // Lane RoleMapping 고정 (완료 전에 반영 → fireReceived/onComplete가 동일 매핑을 참조)
        persistSkippedLane(instance, current, command);

        // execScope 반영 후 SKIP
        if (current.getExecScope() != null && current.getExecScope().trim().length() > 0) {
            instance.setExecutionScope(current.getExecScope().trim());
        }

        // 폼 출력값 없이 지정한 업무를 완료하여 기존 프로세스 변수를 유지한다.
        ResultPayload completion = new ResultPayload();
        completion.setExtendedValue(new KeyedParameter(HumanActivity.PAYLOADKEY_TASKID, taskId));
        humanActivity.fireReceived(instance, completion);

        WorklistEntity after = worklistRepository.findById(new Long(taskId)).orElse(null);
        if (after != null) {
            applySkippedActorToWorklist(after, command);
            worklistRepository.save(after);
        }
    
        Long rootInstId = current.getRootInstId() == null ? current.getInstId() : current.getRootInstId().longValue();
        List<WorklistEntity> currents = worklistRepository.findCurrentWorkItemByInstId(rootInstId);
        List<Long> currentTaskIds = new ArrayList<>();
        if (currents != null) {
            for (WorklistEntity wl : currents) {
                if (wl != null && wl.getTaskId() != null) {
                    currentTaskIds.add(wl.getTaskId());
                }
            }
        }

        TaskSkipResult result = new TaskSkipResult();
        result.setInstanceId(instanceId);
        result.setRootInstId(rootInstId);
        result.setSkippedTracingTag(humanActivity.getTracingTag());
        result.setCurrentTaskIds(currentTaskIds);
        return result;
    }

    // ----------------- scenario API (delegates to ScenarioController) -------------------- //

    @GetMapping(value = "/scenarios/{processDefinitionId}", produces = "application/json;charset=UTF-8")
    public List<Scenario> getScenarios(@PathVariable("processDefinitionId") String processDefinitionId) {
        try {
            return scenarioController.getScenarios(processDefinitionId);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage(), e);
        }
    }

    @RequestMapping(value = "/scenarios/{processDefinitionId}", method = RequestMethod.PUT, consumes = "application/json;charset=UTF-8", produces = "application/json;charset=UTF-8")
    public List<Scenario> putScenarios(@PathVariable("processDefinitionId") String processDefinitionId,
            @RequestBody List<Scenario> scenarios) {
        try {
            return scenarioController.putScenarios(processDefinitionId, scenarios);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage(), e);
        }
    }

    @PostMapping(value = "/scenarios/{processDefinitionId}/generate", produces = "application/json;charset=UTF-8")
    public List<Scenario> generateScenarios(
            @PathVariable("processDefinitionId") String processDefinitionId,
            @RequestParam(value = "merge", defaultValue = "false") boolean merge,
            @RequestParam(value = "includeGatewayBranches", defaultValue = "false") boolean includeGatewayBranches,
            @RequestParam(value = "includeDmnBranches", defaultValue = "false") boolean includeDmnBranches) {
        try {
            return scenarioController.generateScenarios(processDefinitionId, merge, includeGatewayBranches, includeDmnBranches);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage(), e);
        }
    }

    @PostMapping(value = "/scenarios/{processDefinitionId}/generate-branches", produces = "application/json;charset=UTF-8")
    public List<Scenario> generateBranches(@PathVariable("processDefinitionId") String processDefinitionId) {
        try {
            return scenarioController.generateBranches(processDefinitionId);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage(), e);
        }
    }

    @PostMapping(value = "/scenarios/{processDefinitionId}/run", consumes = "application/json;charset=UTF-8", produces = "application/json;charset=UTF-8")
    public RunResult runScenario(@PathVariable("processDefinitionId") String processDefinitionId,
            @RequestBody Map<String, Object> body) {
        try {
            return scenarioController.runScenario(processDefinitionId, body);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage(), e);
        }
    }

    /**
     * Execute business rule by ruleId.
     *
     * @param ruleId  Business rule ID
     * @param request Request body containing inputs map
     * @return Execution result with outcome, note, matchedRuleIndex, and
     *         executionTime
     */
    @PostMapping(value = "/business-rules/{ruleId}/execute", produces = "application/json;charset=UTF-8")
    @ProcessTransactional(readOnly = true)
    public Map<String, Object> executeBusinessRule(@PathVariable("ruleId") String ruleId,
            @RequestBody Map<String, Object> request) throws Exception {

        // 입력값 검증
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> inputs = (Map<String, Object>) request.get("inputs");
        if (inputs == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "inputs field is required");
        }

        // 실행 시간 측정 시작
        long startTime = System.currentTimeMillis();

        try {
            // 룰 조회
            BusinessRuleStore.BusinessRuleFile ruleFile = businessRuleStore.loadOrThrow(ruleId);
            JsonNode ruleJson = ruleFile.getRuleJson();

            Map<String, Object> evaluationResult = businessRuleEvaluator.evaluate(
                    ruleJson, inputs, Boolean.TRUE.equals(request.get("returnRows")));

            // 실행 시간 측정 종료
            long executionTime = System.currentTimeMillis() - startTime;

            // 결과 포맷팅
            Map<String, Object> response = new LinkedHashMap<>(evaluationResult);
            response.put("executionTime", executionTime);

            return response;

        } catch (ResponseStatusException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            // DMN 파싱 실패 등
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "DMN execution error: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Error executing business rule: " + e.getMessage(), e);
        }
    }

}
