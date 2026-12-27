package org.uengine.kernel.bpmn;

import org.uengine.kernel.Activity;
import org.uengine.kernel.ProcessInstance;
import org.uengine.kernel.ValidationContext;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class ParallelGateway extends Gateway {

	public ParallelGateway() {
		super("Parallel");
	}


	@Override
	public List<Activity> getPossibleNextActivities(ProcessInstance instance, String scope) throws Exception {

		//TODO: 모든 outgoing activity 들

		return super.getPossibleNextActivities(instance, scope);
	}

	@Override
	protected boolean isCompletedAllOfPreviousActivities(ProcessInstance instance) throws Exception {
		
		//there are two-phase condition checks: 1. all out sequence flows must be cleared and 2. no remaining running token
		
		SequenceFlow sequenceFlow = null;
		for (Iterator<SequenceFlow> it = getIncomingSequenceFlows().iterator(); it.hasNext(); ) {
			sequenceFlow = it.next();
			Activity sourceActivity = sequenceFlow.getSourceActivity();
			if (sourceActivity == null) {
				return false;
			}

			String status = sourceActivity.getStatus(instance);
			// SKIP/STOP은 "완료"로 간주되어 join이 열려야 한다.
			// (branch 중 하나가 SKIPPED/STOPPED이면 기존 로직은 join이 영원히 열리지 않음)
			if (!(Activity.STATUS_COMPLETED.equals(status) || Activity.STATUS_SKIPPED.equals(status)
					|| Activity.STATUS_STOPPED.equals(status))) {
				return false;
			}

			// 유입이 "조인" 게이트웨이인 경우(incoming > 1):
			// 게이트웨이 COMPLETED 만으로는 이전 블록 잔여 RUNNING 여부를 알 수 없다.
			// split 게이트웨이(incoming == 1)까지 검사하면 불필요하게 join이 막힐 수 있어 제외한다.
			if (sourceActivity instanceof Gateway
					&& sourceActivity.getIncomingSequenceFlows().size() > 1
					&& Gateway.hasTokenInPreviousActivities(instance, sourceActivity)) {
				return false;
			}
		}

		return super.isCompletedAllOfPreviousActivities(instance);
	}


	@Override
	public ValidationContext validate(Map options) {

		//And 임에도 불구하고, outgoing transition 에 조건이  있다면, warning 을 추가...    super.validate(options).add("....");

		return super.validate(options);
	}
}
