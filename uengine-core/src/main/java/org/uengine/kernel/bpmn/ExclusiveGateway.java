package org.uengine.kernel.bpmn;

import org.uengine.kernel.Activity;
import org.uengine.kernel.ProcessInstance;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ExclusiveGateway extends Gateway {

	public ExclusiveGateway() {
		// super("Xor");
	}

	@Override
	protected boolean isCompletedAllOfPreviousActivities(ProcessInstance instance) throws Exception {
		// XOR Gateway case,
		// complete this activity, when one previous activity is completed
		for (Activity activity : getRaceBlockMembers()) {
			String status = activity.getStatus(instance);
			if (Activity.STATUS_RUNNING.equals(status) || Activity.STATUS_SUSPENDED.equals(status)
					|| Activity.STATUS_TIMEOUT.equals(status)) {
				activity.stop(instance);
			}
		}
		return true;
	}

	/**
	 * Activities between the split and this join: reachable backward from at least one
	 * non-feedback incoming branch but not shared by all of them. Shared ancestors (the split
	 * and everything before it) and loop-back (feedback) incomings are excluded.
	 */
	private List<Activity> getRaceBlockMembers() {
		List<Activity> branchSources = new ArrayList<Activity>();
		for (SequenceFlow sequenceFlow : getIncomingSequenceFlows()) {
			if (!sequenceFlow.isFeedback() && sequenceFlow.getSourceActivity() != null) {
				branchSources.add(sequenceFlow.getSourceActivity());
			}
		}

		if (branchSources.size() < 2) {
			return new ArrayList<Activity>();
		}

		Map<String, Activity> union = new HashMap<String, Activity>();
		Set<String> common = null;
		for (Activity source : branchSources) {
			Map<String, Activity> ancestors = collectAncestors(source);
			union.putAll(ancestors);
			if (common == null) {
				common = new HashSet<String>(ancestors.keySet());
			} else {
				common.retainAll(ancestors.keySet());
			}
		}

		List<Activity> members = new ArrayList<Activity>();
		for (Map.Entry<String, Activity> entry : union.entrySet()) {
			if (!common.contains(entry.getKey()) && !entry.getKey().equals(getTracingTag())) {
				members.add(entry.getValue());
			}
		}
		return members;
	}

	private static Map<String, Activity> collectAncestors(Activity source) {
		Map<String, Activity> ancestors = new HashMap<String, Activity>();
		Deque<Activity> queue = new ArrayDeque<Activity>();
		ancestors.put(source.getTracingTag(), source);
		queue.add(source);

		while (!queue.isEmpty()) {
			Activity current = queue.poll();
			for (SequenceFlow sequenceFlow : current.getIncomingSequenceFlows()) {
				if (sequenceFlow.isFeedback())
					continue;
				Activity previous = sequenceFlow.getSourceActivity();
				if (previous == null || ancestors.containsKey(previous.getTracingTag()))
					continue;
				ancestors.put(previous.getTracingTag(), previous);
				queue.add(previous);
			}
		}
		return ancestors;
	}

	@Override
	public List<Activity> getPossibleNextActivities(ProcessInstance instance, String scope) throws Exception {

		// return only the first (only-one) matching out-sequence flow

		List<Activity> inclusiveNextActivities = super.getPossibleNextActivities(instance, scope);

		List<Activity> exclusiveNextActivities = new ArrayList<>();

		if (inclusiveNextActivities == null || inclusiveNextActivities.size() == 0)
			return exclusiveNextActivities;

		Activity theOnlyOneActivity = null;
		int minPriority = 10000;

		for (Activity nextActivity : inclusiveNextActivities) {
			SequenceFlow theSequenceFlow = null;

			for (SequenceFlow sequenceFlow : getOutgoingSequenceFlows()) {
				if (nextActivity.getTracingTag().equals(sequenceFlow.getTargetRef())) {
					theSequenceFlow = sequenceFlow;
					break;
				}
			}

			if (theSequenceFlow == null)
				continue;

			if (theSequenceFlow.getPriority() < minPriority) {
				minPriority = theSequenceFlow.getPriority();
				theOnlyOneActivity = nextActivity;
			}
		}

		if (theOnlyOneActivity != null)
			exclusiveNextActivities.add(theOnlyOneActivity);

		return exclusiveNextActivities;
	}
}
