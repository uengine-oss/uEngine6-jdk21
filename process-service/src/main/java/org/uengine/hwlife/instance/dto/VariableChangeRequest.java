package org.uengine.hwlife.instance.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 인스턴스 변수 변경 요청 — POST /instance/variables.
 *
 * <p>대상 인스턴스는 {@code loanPcesMgmtNo}(= {@code bpm_procinst.corr_key}) 로 찾는다.</p>
 */
public class VariableChangeRequest {

    /** 대출프로세스관리번호 */
    private String loanPcesMgmtNo;

    /** 대출총합계금액 */
    private BigDecimal loanSumAmt;

    /** 대출희망일자 (ESB: yyyyMMdd) */
    @JsonFormat(pattern = "yyyyMMdd")
    private Date loanHopeDate;

    public String getLoanPcesMgmtNo() {
        return loanPcesMgmtNo;
    }

    public void setLoanPcesMgmtNo(String loanPcesMgmtNo) {
        this.loanPcesMgmtNo = loanPcesMgmtNo;
    }

    public BigDecimal getLoanSumAmt() {
        return loanSumAmt;
    }

    public void setLoanSumAmt(BigDecimal loanSumAmt) {
        this.loanSumAmt = loanSumAmt;
    }

    public Date getLoanHopeDate() {
        return loanHopeDate;
    }

    public void setLoanHopeDate(Date loanHopeDate) {
        this.loanHopeDate = loanHopeDate;
    }
}
