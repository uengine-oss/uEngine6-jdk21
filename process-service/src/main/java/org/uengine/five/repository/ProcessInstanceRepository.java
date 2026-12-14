package org.uengine.five.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.format.annotation.DateTimeFormat;

import java.util.Date;
import java.util.Collection;
import org.uengine.five.entity.ProcessInstanceEntity;
import org.uengine.five.entity.WorklistEntity;
import org.uengine.five.framework.ProcessTransactional;

import java.util.List;

import org.uengine.five.entity.ProcessInstanceEntity;

/**
 * 프로세스 인스턴스 Repository 공통 정의.
 * 구현체: oracle 프로필 → Oracle, 그 외(default·docker·postgres 등) → H2 스타일 JPQL(ProcessInstanceRepositoryH2).
 */
@org.springframework.data.repository.NoRepositoryBean
public interface ProcessInstanceRepository
        extends JpaRepository<ProcessInstanceEntity, Long>,
                JpaSpecificationExecutor<ProcessInstanceEntity> {

    @Query("select pi from ProcessInstanceEntity pi where exists (select 1 from WorklistEntity wl where wl.endpoint = ?#{loggedUserId})")
    List<ProcessInstanceEntity> findAllICanSee();


    @Query("select pi from ProcessInstanceEntity pi where pi.mainInstId is null")
    List<ProcessInstanceEntity> findMainInstICanSee();

    Page<ProcessInstanceEntity> findFilterICanSee(
            @Param("defId") String defId,
            @Param("instId") Long instId,
            @Param("status") String status,
            @Param("eventHandler") String eventHandler,
            @Param("name") String name,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Param("startedDate") Date startedDate,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Param("finishedDate") Date finishedDate,
            @Param("initEp") String initEp,
            @Param("prevCurrEp") String prevCurrEp,
            @Param("currEp") String currEp,
            @Param("subProcess") Boolean subProcess,
            @Param("rolePattern") String rolePattern,
            @Param("namePattern") String namePattern,
            @Param("corrKey") String corrKey,
            @Param("requester") String requester,
            Pageable pageable);

        @Query("select pi from ProcessInstanceEntity pi where pi.rootInstId = :instId")
        List<ProcessInstanceEntity> findChild(@Param("instId") Long instId);

        /**
         * 인스턴스(루트 인스턴스) 기준으로 모든 태스크(워크리스트)를 조회합니다. (히스토리 표기용)
         * - rootInstId: 서브프로세스 태스크까지 포함
         */
        @Query("select wl from WorklistEntity wl where wl.rootInstId = :rootInstId order by wl.startDate asc, wl.taskId asc")
        List<WorklistEntity> findAllWorklistsByRootInstId(@Param("rootInstId") Long rootInstId);

        /**
         * BackToHere(반송) 후보 태스크만 조회합니다.
         * - 정의: 상태가 COMPLETED 인 태스크만
         */
        @Query("select wl from WorklistEntity wl where wl.rootInstId = :rootInstId and wl.status = 'COMPLETED' order by wl.endDate desc, wl.taskId desc")
        List<WorklistEntity> findReturnableWorklistsByRootInstId(@Param("rootInstId") Long rootInstId);

        @Query("select pi from ProcessInstanceEntity pi where pi.corrKey = :corrKey")
        List<ProcessInstanceEntity> findByCorrKey(@Param("corrKey") String corrKey);

        @Query("select pi from ProcessInstanceEntity pi where pi.corrKey = :corrKey order by pi.startedDate desc, pi.instId desc")
        List<ProcessInstanceEntity> findByCorrKeyOrderByStartedDateDescInstIdDesc(@Param("corrKey") String corrKey);

        @Query("select pi from ProcessInstanceEntity pi where (pi.corrKey = :corrKey and pi.status = :status)")
        List<ProcessInstanceEntity> findByCorrKeyAndStatus(@Param("corrKey") String corrKey,
                @Param("status") String status);

        /**
         * corrKey(대출프로세스관리번호)에 해당하는 진행 중 루트 인스턴스.
         * 서브프로세스({@code instId != rootInstId})는 제외한다.
         */
        @Query("select pi from ProcessInstanceEntity pi "
                + "where pi.corrKey = :corrKey "
                + "and pi.status = 'Running' "
                + "and (pi.rootInstId is null or pi.rootInstId = pi.instId) "
                + "order by pi.startedDate desc, pi.instId desc")
        List<ProcessInstanceEntity> findRunningRootByCorrKey(@Param("corrKey") String corrKey);

        @Query("select pi from ProcessInstanceEntity pi "
                + "where pi.corrKey in :corrKeys and pi.status = :status")
        List<ProcessInstanceEntity> findByCorrKeyInAndStatus(
                @Param("corrKeys") Collection<String> corrKeys,
                @Param("status") String status);

        @Query("select pi from ProcessInstanceEntity pi where pi.status = :status")
        List<ProcessInstanceEntity> findByStatus(@Param("status") String status);

        @Query("select pi from ProcessInstanceEntity pi where pi.loanCntcNo = :loanCntcNo and pi.status = :status")
        List<ProcessInstanceEntity> findByLoanCntcNoAndStatus(
                @Param("loanCntcNo") String loanCntcNo,
                @Param("status") String status);

        @Query("select pi from ProcessInstanceEntity pi order by pi.startedDate desc")
        Page<ProcessInstanceEntity> findAll(Pageable pageable);

        Page<ProcessInstanceEntity> findByName(@Param("name") String name, @Param("status") String status,
            @Param("startedDate") String startedDate, @Param("finishedDate") String finishedDate,
            @Param("subProcess") String subProcess, Pageable pageable);
}
