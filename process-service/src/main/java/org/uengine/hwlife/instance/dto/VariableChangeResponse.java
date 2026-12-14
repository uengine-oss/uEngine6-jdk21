package org.uengine.hwlife.instance.dto;

/**
 * 인스턴스 변수 변경 응답 — POST /instance/variables.
 */
public class VariableChangeResponse {

    private String prcsRsltCntn;

    public String getPrcsRsltCntn() {
        return prcsRsltCntn;
    }

    public void setPrcsRsltCntn(String prcsRsltCntn) {
        this.prcsRsltCntn = prcsRsltCntn;
    }
}
