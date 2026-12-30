package ru.ofd.marking.ofd.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Элемент ответа GET /api/integration/v2/kkts/errors (раздел 5.1 API ОФД.ру). */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OfdKktErrorSummaryDto {

    @JsonProperty("RegNumber")
    private String regNumber;

    @JsonProperty("ZnNumber")
    private String znNumber;

    @JsonProperty("Address")
    private String address;

    @JsonProperty("RegState")
    private String regState;

    @JsonProperty("LastReceiptDate")
    private String lastReceiptDate;

    @JsonProperty("Errors")
    private List<ErrorCount> errors;

    @JsonProperty("LastError")
    private LastErrorInfo lastError;

    public String getRegNumber() { return regNumber; }
    public void setRegNumber(String regNumber) { this.regNumber = regNumber; }
    public String getZnNumber() { return znNumber; }
    public void setZnNumber(String znNumber) { this.znNumber = znNumber; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getRegState() { return regState; }
    public void setRegState(String regState) { this.regState = regState; }
    public String getLastReceiptDate() { return lastReceiptDate; }
    public void setLastReceiptDate(String lastReceiptDate) { this.lastReceiptDate = lastReceiptDate; }
    public List<ErrorCount> getErrors() { return errors; }
    public void setErrors(List<ErrorCount> errors) { this.errors = errors; }
    public LastErrorInfo getLastError() { return lastError; }
    public void setLastError(LastErrorInfo lastError) { this.lastError = lastError; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ErrorCount {
        @JsonProperty("Code")
        private String code;

        @JsonProperty("Count")
        private int count;

        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public int getCount() { return count; }
        public void setCount(int count) { this.count = count; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LastErrorInfo {
        @JsonProperty("Code")
        private String code;

        @JsonProperty("Description")
        private String description;

        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }
}
