package ru.ofd.marking.ofd.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Элемент ответа GET /api/integration/v2/kkt/{rnm}/receipts/errors (раздел 5.2 API ОФД.ру). */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OfdReceiptErrorDto {

    @JsonProperty("FnNumber")
    private String fnNumber;

    @JsonProperty("DocNumber")
    private String docNumber;

    @JsonProperty("RecType")
    private String recType;

    @JsonProperty("DocDate")
    private String docDate;

    @JsonProperty("OfdDate")
    private String ofdDate;

    @JsonProperty("Errors")
    private List<ErrorItem> errors;

    public String getFnNumber() { return fnNumber; }
    public void setFnNumber(String fnNumber) { this.fnNumber = fnNumber; }
    public String getDocNumber() { return docNumber; }
    public void setDocNumber(String docNumber) { this.docNumber = docNumber; }
    public String getRecType() { return recType; }
    public void setRecType(String recType) { this.recType = recType; }
    public String getDocDate() { return docDate; }
    public void setDocDate(String docDate) { this.docDate = docDate; }
    public String getOfdDate() { return ofdDate; }
    public void setOfdDate(String ofdDate) { this.ofdDate = ofdDate; }
    public List<ErrorItem> getErrors() { return errors; }
    public void setErrors(List<ErrorItem> errors) { this.errors = errors; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ErrorItem {
        @JsonProperty("Code")
        private String code;

        @JsonProperty("Name")
        private String name;

        @JsonProperty("Description")
        private String description;

        @JsonProperty("Solution")
        private String solution;

        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getSolution() { return solution; }
        public void setSolution(String solution) { this.solution = solution; }
    }
}
