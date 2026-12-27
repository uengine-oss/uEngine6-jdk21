package org.uengine.five.service;

import java.io.Serializable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.uengine.five.framework.ProcessTransactionContext;
import org.uengine.kernel.Activity;
import org.uengine.kernel.Evaluate;
import org.uengine.kernel.ExecutionScopeContext;
import org.uengine.kernel.HumanActivity;
import org.uengine.kernel.ProcessDefinition;
import org.uengine.kernel.ProcessInstance;
import org.uengine.kernel.SubProcessActivity;
import org.uengine.kernel.bpmn.EndEvent;
import org.uengine.kernel.bpmn.Event;
import org.uengine.kernel.bpmn.ExclusiveGateway;
import org.uengine.kernel.bpmn.SequenceFlow;
import org.uengine.kernel.bpmn.StartEvent;
import org.uengine.kernel.bpmn.SubProcess;

/** Advances a file simulation using only activities already opened by the process engine. */
final class SimulationTargetAdvance {
    private static final int LIMIT = 128;
    private static final int UNREACHABLE = Integer.MAX_VALUE;

    interface Operations {
        ProcessInstance open(String id) throws Exception;
        Map<String, Object> payload(String activityId);
    }

    private record Running(ProcessInstance instance, ExecutionScopeContext scope, Activity activity, String goal,
            int distance) {}
    private record Scope(String instanceId, String scopeId) {}
    private record Route(ExclusiveGateway gateway, String next) {}

    private final ProcessInstance request;
    private final String target;
    private final String rootId;
    private final Operations operations;
    private final Map<ProcessDefinition, Map<String, Map<String, Integer>>> distances = new HashMap<>();

    SimulationTargetAdvance(ProcessInstance request, String target, Operations operations) {
        this.request = request;
        this.target = target;
        this.rootId = request.getRootProcessInstanceId();
        this.operations = operations;
    }

    static int attempts(Object supplied) {
        if (supplied == null) return LIMIT;
        if (supplied instanceof Number number
                && number.doubleValue() == number.intValue()
                && number.intValue() >= 1 && number.intValue() <= LIMIT) {
            return number.intValue();
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "시뮬레이션 이동 횟수는 1~128 사이 정수여야 합니다.");
    }

    void advance(int maxAttempts) throws Exception {
        for (int completed = 0; ; completed++) {
            List<Running> running = new ArrayList<>();
            collect(request, target, new HashSet<>(), running);
            if (running.stream().anyMatch(item -> item.instance() == request
                    && target.equals(item.activity().getTracingTag()))) return;

            List<Running> reachable = running.stream()
                    .filter(item -> item.distance() != UNREACHABLE).toList();
            Running next = reachable.stream().filter(item -> item.activity() instanceof HumanActivity)
                    .min(Comparator.comparingInt(Running::distance)).orElse(null);
            if (next == null) {
                Event waiting = reachable.stream().map(Running::activity)
                        .filter(Event.class::isInstance).map(Event.class::cast)
                        .filter(Event::isIntermediate).findFirst().orElse(null);
                if (waiting != null) {
                    throw conflict("대기 중인 이벤트가 있습니다: " + label(waiting)
                            + ". 앞 업무를 진행한 뒤 시뮬레이션에서 이벤트를 실행해 주세요.");
                }
                throw conflict("현재 진행 경로에서 목표 업무에 도달할 수 없습니다: " + target);
            }
            if (completed == maxAttempts) {
                throw new ResponseStatusException(HttpStatus.REQUEST_TIMEOUT,
                        "자동 이동 한도(" + maxAttempts + "회)에 도달했습니다. 가까운 업무부터 이동해 주세요.");
            }
            complete(next);
        }
    }

    private void collect(ProcessInstance instance, String goal, Set<Scope> visited, List<Running> running)
            throws Exception {
        ExecutionScopeContext original = instance.getExecutionScopeContext();
        try {
            List<ExecutionScopeContext> scopes = new ArrayList<>();
            scopes.add(null);
            if (instance.getExecutionScopeContexts() != null) scopes.addAll(instance.getExecutionScopeContexts());
            for (ExecutionScopeContext scope : scopes) {
                Scope key = new Scope(instance.getInstanceId(), scope == null ? null : scope.getExecutionScope());
                if (!visited.add(key)) continue;
                instance.setExecutionScopeContext(scope);
                for (Activity activity : instance.getCurrentRunningActivities()) {
                    if (!Activity.STATUS_RUNNING.equals(instance.getStatus(activity.getTracingTag()))) continue;
                    int distance = distance(instance.getProcessDefinition(), activity, goal);
                    if (activity instanceof SubProcessActivity call && distance != UNREACHABLE) {
                        for (String childId : call.getSubprocessIds(instance)) {
                            if (!isFileId(childId)) continue;
                            ProcessInstance child = operations.open(childId);
                            if (child != null && rootId.equals(child.getRootProcessInstanceId())) {
                                collect(child, null, visited, running);
                            }
                        }
                    } else {
                        running.add(new Running(instance, scope, activity, goal, distance));
                    }
                }
            }
        } finally {
            instance.setExecutionScopeContext(original);
        }
    }

    private static boolean isFileId(String id) {
        try {
            return ProcessTransactionContext.isFileSimulationId(Long.valueOf(id));
        } catch (NumberFormatException failure) {
            return false;
        }
    }

    private void complete(Running next) throws Exception {
        ProcessInstance instance = next.instance();
        ExecutionScopeContext original = instance.getExecutionScopeContext();
        try {
            instance.setExecutionScopeContext(next.scope());
            List<Route> choices = prepareRoute(next);
            HumanActivity human = (HumanActivity) next.activity();
            human.fireReceived(instance, operations.payload(human.getTracingTag()));
            instance.setExecutionScopeContext(next.scope());
            for (Route choice : choices) {
                if (!selects(choice.gateway(), instance, choice.next())) {
                    throw conflict("업무 완료 후 분기 조건이 달라져 자동 이동을 중단했습니다: " + label(choice.gateway()));
                }
            }
        } finally {
            instance.setExecutionScopeContext(original);
        }
    }

    private List<Route> prepareRoute(Running next) throws Exception {
        List<Route> choices = new ArrayList<>();
        ProcessInstance instance = next.instance();
        ProcessDefinition definition = instance.getProcessDefinition();
        Activity successor = singleSuccessor(definition, next.activity());
        Set<Activity> visited = new HashSet<>();
        while (successor instanceof ExclusiveGateway gateway && visited.add(gateway)) {
            if (gateway.getOutgoingSequenceFlows().size() > 1) {
                SequenceFlow preferred = gateway.getOutgoingSequenceFlows().stream()
                        .filter(flow -> distance(definition, definition.getActivity(flow.getTargetRef()), next.goal()) != UNREACHABLE)
                        .min(Comparator.comparingInt(flow -> distance(definition,
                                definition.getActivity(flow.getTargetRef()), next.goal()))).orElse(null);
                if (preferred == null) break;
                String branch = preferred.getTargetRef();
                if (!selects(gateway, instance, branch)) {
                    if (!(preferred.getCondition() instanceof Evaluate evaluate)
                            || !"==".equals(evaluate.getCondition())
                            || "variable".equalsIgnoreCase(evaluate.getType())
                            || "loopCount".equalsIgnoreCase(evaluate.getType())
                            || !(evaluate.getValue() instanceof String || evaluate.getValue() instanceof Number
                                    || evaluate.getValue() instanceof Boolean)
                            || evaluate.getKey() == null || definition.getProcessVariable(evaluate.getKey()) == null) {
                        throw conflict("목표 방향의 분기 조건을 자동으로 맞출 수 없습니다: " + label(gateway));
                    }
                    instance.set("", evaluate.getKey(), (Serializable) evaluate.getValue());
                    if (!selects(gateway, instance, branch)) {
                        throw conflict("목표 방향의 분기 조건을 확정할 수 없습니다: " + label(gateway));
                    }
                }
                choices.add(new Route(gateway, branch));
                successor = definition.getActivity(branch);
            } else {
                successor = singleSuccessor(definition, gateway);
            }
        }
        for (Route choice : choices) {
            if (!selects(choice.gateway(), instance, choice.next())) {
                throw conflict("연속 분기의 조건을 동시에 맞출 수 없습니다: " + label(choice.gateway()));
            }
        }
        return choices;
    }

    private static Activity singleSuccessor(ProcessDefinition definition, Activity activity) {
        List<SequenceFlow> flows = activity.getOutgoingSequenceFlows();
        return flows.size() == 1 ? definition.getActivity(flows.get(0).getTargetRef()) : null;
    }

    private static boolean selects(ExclusiveGateway gateway, ProcessInstance instance, String target) throws Exception {
        List<Activity> matches = gateway.getPossibleNextActivities(instance, "");
        return matches.size() == 1 && target.equals(matches.get(0).getTracingTag());
    }

    private int distance(ProcessDefinition definition, Activity activity, String goal) {
        if (activity == null) return UNREACHABLE;
        return distances.computeIfAbsent(definition, ignored -> new HashMap<>())
                .computeIfAbsent(goal, ignored -> distancesTo(definition, goal))
                .getOrDefault(activity.getTracingTag(), UNREACHABLE);
    }

    private static Map<String, Integer> distancesTo(ProcessDefinition definition, String goal) {
        Map<String, List<String>> predecessors = new HashMap<>();
        Map<String, Integer> result = new HashMap<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (Object entry : definition.getWholeChildActivities().values()) {
            Activity activity = (Activity) entry;
            String tag = activity.getTracingTag();
            if (Objects.equals(tag, goal) || (goal == null && activity instanceof EndEvent
                    && activity.getParentActivity() == definition)) {
                result.put(tag, 0);
                queue.add(tag);
            }
            for (SequenceFlow flow : activity.getOutgoingSequenceFlows()) {
                addEdge(predecessors, tag, flow.getTargetRef());
            }
            if (activity instanceof SubProcess sub) {
                for (Object childEntry : sub.getChildActivities()) {
                    Activity child = (Activity) childEntry;
                    if (child instanceof EndEvent) {
                        for (SequenceFlow flow : sub.getOutgoingSequenceFlows()) {
                            addEdge(predecessors, child.getTracingTag(), flow.getTargetRef());
                        }
                    } else if (child instanceof StartEvent || child.getIncomingSequenceFlows().isEmpty()) {
                        addEdge(predecessors, tag, child.getTracingTag());
                    }
                }
            }
        }
        while (!queue.isEmpty()) {
            String tag = queue.remove();
            for (String predecessor : predecessors.getOrDefault(tag, List.of())) {
                if (result.putIfAbsent(predecessor, result.get(tag) + 1) == null) queue.add(predecessor);
            }
        }
        return result;
    }

    private static void addEdge(Map<String, List<String>> predecessors, String from, String to) {
        if (from != null && to != null) predecessors.computeIfAbsent(to, ignored -> new ArrayList<>()).add(from);
    }

    private static String label(Activity activity) {
        return activity.getName() == null || activity.getName().isBlank()
                ? activity.getTracingTag() : activity.getName();
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
