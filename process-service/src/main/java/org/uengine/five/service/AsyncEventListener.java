package org.uengine.five.service;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uengine.five.dto.ProcessExecutionCommand;
import org.uengine.five.dto.ProcessVariableValue;
import org.uengine.five.entity.EventMappingEntity;
import org.uengine.five.entity.ProcessInstanceEntity;
import org.uengine.five.entity.WorklistEntity;
import org.uengine.five.framework.ProcessTransactional;
import org.uengine.five.messaging.NonRetryableInboxException;
import org.uengine.five.repository.EventMappingRepository;
import org.uengine.five.repository.ProcessInstanceRepository;
import org.uengine.five.repository.WorklistRepository;
import org.uengine.kernel.Activity;
import org.uengine.kernel.DefaultProcessInstance;
import org.uengine.kernel.GlobalContext;
import org.uengine.kernel.HumanActivity;
import org.uengine.kernel.ProcessInstance;
import org.uengine.kernel.ReceiveActivity;
import org.uengine.kernel.bpmn.Event;
import org.uengine.util.UEngineUtil;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class AsyncEventListener {

    private static final Logger log = LoggerFactory.getLogger(AsyncEventListener.class);
    private static final Pattern NUMERIC_CSV = Pattern.compile("^\\s*\\d+(\\s*,\\s*\\d+)*\\s*$");

    @Autowired
    ProcessInstanceRepository processInstanceRepository;

    @Autowired
    InstanceService instanceService;

    @Autowired
    InstanceServiceImpl instanceServiceImpl;

    @Autowired
    DefinitionServiceUtil definitionService;

    @Autowired
    EventMappingRepository eventMappingRepository;

    @Autowired
    WorklistRepository worklistRepository;


    public void whatever(String eventString) {
        System.out.println("\n\n##### listener whatever : " + eventString + "\n\n");
    }

    @Transactional(rollbackFor = { Exception.class })
    @ProcessTransactional
    public void wheneverEvent(String eventBody, String typeHeader, String inboxCorrKey) {
        wheneverEvent(eventBody, typeHeader, inboxCorrKey, null);
    }

    @Transactional(rollbackFor = { Exception.class })
    @ProcessTransactional
    public void wheneverEvent(
            String eventBody,
            String typeHeader,
            String inboxCorrKey,
            String actorEndpoint) {
        log.info("[BPM] wheneverEvent called, typeHeader={}, inboxCorrKey={}", typeHeader, inboxCorrKey);
        try {
            String eventType = typeHeader;
            HashMap<String, Object> eventContent = eventObjectMapper().readValue(eventBody, HashMap.class);
            if (!UEngineUtil.isNotEmpty(actorEndpoint)) {
                actorEndpoint = resolveEsbHeaderEmnb(eventContent);
            }
            EventMappingEntity mapping = eventMappingRepository.findByEventName(eventType);
            if (mapping == null) {
                String decoded = decodeNumericCsvIfNeeded(typeHeader);
                if (!decoded.equals(typeHeader)) {
                    eventType = decoded;
                    mapping = eventMappingRepository.findByEventName(eventType);
                }
            }

            if (mapping == null) {
                log.error("[BPM] EventMapping not found for eventType='{}'", eventType);
                throw new IllegalStateException("EventMappingEntity is null for eventType: " + eventType);
            }

            processEventMapping(mapping, eventType, eventContent, inboxCorrKey, actorEndpoint);
        } catch (Exception e) {
            throw new RuntimeException("Error wheneverEvent :" + e.getMessage(), e);
        }
    }

    /**
     * event_inbox payload 에 enrich 된 {@code esbHeader.emnb} 를 actorEndpoint 로 사용.
     * {@link org.uengine.hwlife.events.ExternalEsbInboxSupport#enrichInboxPayload} 참고.
     */
    private String resolveEsbHeaderEmnb(Map<String, Object> eventContent) {
        if (eventContent == null) {
            return null;
        }
        Object esbHeaderObj = eventContent.get("esbHeader");
        if (!(esbHeaderObj instanceof Map<?, ?> esbHeader)) {
            return null;
        }
        Object emnb = esbHeader.get("emnb");
        if (emnb == null) {
            return null;
        }
        String value = emnb.toString().trim();
        return value.isEmpty() ? null : value;
    }

    /**
     * event_name → mapping 1건.
     * corr = inbox.corr_key 우선, 없으면 payload[mapping.correlation_key].
     * 인스턴스 있음 → tracing_tag 단위업무 처리 (진행 중 아니면 에러).
     * 인스턴스 없음 → is_start_event 이면 start, 아니면 에러.
     */
    private void processEventMapping(
            EventMappingEntity mapping,
            String eventType,
            HashMap<String, Object> eventContent,
            String inboxCorrKey,
            String actorEndpoint) throws Exception {
        String correlationValue = resolveCorrelationValue(mapping, eventContent, inboxCorrKey);
        if (!UEngineUtil.isNotEmpty(correlationValue)) {
            throw new NonRetryableInboxException(
                    "correlation value missing for eventType=" + eventType);
        }

        String mappedDefinition = withoutBpmnExtension(mapping.getDefinitionId());
        List<ProcessInstanceEntity> matchingInstances = processInstanceRepository.findByCorrKey(correlationValue)
                .stream()
                .filter(instance -> mappedDefinition.equals(withoutBpmnExtension(instance.getDefId())))
                .toList();
        List<ProcessInstanceEntity> runningInstances = matchingInstances.stream()
                .filter(instance -> "Running".equals(instance.getStatus()))
                .toList();

        if (Boolean.TRUE.equals(mapping.isStartEvent())) {
            if (!matchingInstances.isEmpty()) {
                throw NonRetryableInboxException.duplicate();
            }
            startMappedDefinition(mapping, correlationValue, eventContent);
            return;
        }

        if (runningInstances.isEmpty()) {
            if (!matchingInstances.isEmpty()) {
                throw new NonRetryableInboxException(
                        "Unit of work is not in progress: eventType=" + eventType
                                + ", tracingTag=" + mapping.getTracingTag()
                                + ", corrKey=" + correlationValue);
            }
            throw new NonRetryableInboxException(
                    "Process instance not found: eventType=" + eventType
                            + ", corrKey=" + correlationValue);
        }

        for (ProcessInstanceEntity processInstanceEntity : runningInstances) {
            deliverToTracingTag(processInstanceEntity, mapping, eventType, eventContent, actorEndpoint);
        }
    }

    private void deliverToTracingTag(
            ProcessInstanceEntity processInstanceEntity,
            EventMappingEntity mapping,
            String eventType,
            HashMap<String, Object> eventContent,
            String actorEndpoint) throws Exception {
        String tracingTag = mapping.getTracingTag();
        if (!UEngineUtil.isNotEmpty(tracingTag)) {
            throw new NonRetryableInboxException(
                    "tracingTag missing in EventMapping for eventType=" + eventType);
        }

        ProcessInstance instance = instanceServiceImpl
                .getProcessInstanceLocal(processInstanceEntity.getInstId().toString());
        applyEventValues(instance, eventContent);

        Activity target = findRunningActivity(instance, tracingTag);
        if (target == null) {
            throw new NonRetryableInboxException(
                    "Unit of work is not in progress: eventType=" + eventType
                            + ", tracingTag=" + tracingTag
                            + ", instId=" + processInstanceEntity.getInstId());
        }

        if (target instanceof Event event && !Event.THROW_EVENT.equals(event.getEventType())) {
            event.onMessage(instance, tracingTag);
            return;
        }
        if (target instanceof ReceiveActivity receiveActivity) {
            String previousUserId = GlobalContext.getUserId();
            try {
                validateHumanActivityCompletion(instance, target, actorEndpoint);
                ((DefaultProcessInstance) instance).set(
                        tracingTag,
                        DefaultProcessInstance.EVENT_DATA,
                        (Serializable) eventContent);
                receiveActivity.fireReceived(instance, eventContent);
            } finally {
                GlobalContext.setUserId(previousUserId);
            }
            return;
        }

        throw new NonRetryableInboxException(
                "Unsupported activity for event delivery: eventType=" + eventType
                        + ", tracingTag=" + tracingTag
                        + ", activity=" + target.getClass().getName());
    }

    private static Activity findRunningActivity(ProcessInstance instance, String tracingTag) throws Exception {
        for (Activity activity : instance.getCurrentRunningActivities()) {
            if (tracingTag.equals(activity.getTracingTag())) {
                return activity;
            }
        }
        return null;
    }

    private void startMappedDefinition(
            EventMappingEntity mapping,
            String correlationValue,
            HashMap<String, Object> eventContent) throws Exception {
        ProcessExecutionCommand command = new ProcessExecutionCommand();
        command.setProcessDefinitionId(mapping.getDefinitionId());
        command.setCorrelationKeyValue(correlationValue);
        command.setProcessVariableValues(toProcessVariables(eventContent, mapping.getCorrelationKey()));
        command.setStartEventPayload(eventContent);
        instanceService.start(command);
    }

    /**
     * inbox.corr_key 우선, 없으면 payload[mapping.correlation_key].
     * 인입 시점에 이미 뽑아 둔 업무키를 우선 사용한다.
     */
    private static String resolveCorrelationValue(
            EventMappingEntity mapping,
            Map<String, Object> eventContent,
            String inboxCorrKey) {
        String correlationField = mapping.getCorrelationKey();
        Object payloadCorrelation = correlationField == null || eventContent == null
                ? null
                : eventContent.get(correlationField);
        String payloadValue = payloadCorrelation == null ? null : payloadCorrelation.toString();
        return firstNonBlank(inboxCorrKey, payloadValue);
    }

    private static String withoutBpmnExtension(String definitionId) {
        if (definitionId == null) {
            return "";
        }
        return definitionId.endsWith(".bpmn")
                ? definitionId.substring(0, definitionId.length() - ".bpmn".length())
                : definitionId;
    }

    void validateHumanActivityCompletion(
            ProcessInstance instance,
            Activity activity,
            String actorEndpoint) throws Exception {
        if (!(activity instanceof HumanActivity)) {
            return;
        }
        if (!UEngineUtil.isNotEmpty(actorEndpoint)) {
            throw new NonRetryableInboxException("header.emnb is required to complete a work item");
        }

        HumanActivity humanActivity = (HumanActivity) activity;
        String[] taskIds = humanActivity.getTaskIds(instance);
        WorklistEntity owned = null;
        boolean unclaimed = false;
        if (taskIds != null) {
            for (String taskId : taskIds) {
                if (!UEngineUtil.isNotEmpty(taskId)) {
                    continue;
                }
                WorklistEntity worklist = worklistRepository.findByIdForUpdate(Long.valueOf(taskId)).orElse(null);
                if (worklist == null) {
                    continue;
                }
                if (!"NEW".equals(worklist.getStatus()) && !"RUNNING".equals(worklist.getStatus())) {
                    continue;
                }
                if (!UEngineUtil.isNotEmpty(worklist.getEndpoint())) {
                    unclaimed = true;
                } else if (worklist.getEndpoint().equals(actorEndpoint.trim())) {
                    owned = worklist;
                    break;
                }
            }
        }

        if (owned == null) {
            throw new NonRetryableInboxException(unclaimed
                    ? "Work item must be claimed before completion"
                    : "Only the current work item owner can complete this task");
        }

        instance.setProperty(activity.getTracingTag(), HumanActivity.PVKEY_TASKID,
                String.valueOf(owned.getTaskId()));
        GlobalContext.setUserId(actorEndpoint.trim());
    }

    static ProcessVariableValue[] toProcessVariables(
            HashMap<String, Object> eventContent,
            String correlationKey) {
        List<ProcessVariableValue> variables = new ArrayList<>();
        for (Map.Entry<String, Object> entry : eventContent.entrySet()) {
            if (entry.getKey().equals(correlationKey)
                    || entry.getValue() == null
                    || !(entry.getValue() instanceof Serializable)) {
                continue;
            }

            ProcessVariableValue variable = new ProcessVariableValue();
            variable.setName(entry.getKey());
            variable.setValues(new Serializable[] {(Serializable) entry.getValue()});
            variables.add(variable);
        }
        return variables.toArray(new ProcessVariableValue[0]);
    }

    private static void applyEventValues(ProcessInstance instance, Map<String, Object> eventContent) throws Exception {
        for (Map.Entry<String, Object> entry : eventContent.entrySet()) {
            if (entry.getKey() != null && entry.getValue() instanceof Serializable) {
                instance.set("", entry.getKey(), (Serializable) entry.getValue());
            }
        }
    }

    private static ObjectMapper eventObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.setVisibilityChecker(mapper.getSerializationConfig()
                .getDefaultVisibilityChecker()
                .withFieldVisibility(JsonAutoDetect.Visibility.ANY)
                .withGetterVisibility(JsonAutoDetect.Visibility.NONE)
                .withSetterVisibility(JsonAutoDetect.Visibility.NONE)
                .withCreatorVisibility(JsonAutoDetect.Visibility.NONE));
        mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
        mapper.setSerializationInclusion(JsonInclude.Include.NON_DEFAULT);
        return mapper;
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second == null || second.isBlank() ? null : second;
    }

    private static String decodeNumericCsvIfNeeded(String raw) {
        try {
            if (raw == null) {
                return "";
            }

            String trimmed = raw.trim();
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
            }
            if (!NUMERIC_CSV.matcher(trimmed).matches()) {
                return raw;
            }

            String[] parts = trimmed.split("\\s*,\\s*");
            byte[] bytes = new byte[parts.length];
            for (int i = 0; i < parts.length; i++) {
                bytes[i] = (byte) Integer.parseInt(parts[i]);
            }
            return new String(bytes, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return "";
        }
    }
}
