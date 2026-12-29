package com.kunirank.api.admission.dto;

import com.kunirank.api.admission.entity.AdmissionMetric;
import java.math.BigDecimal;

public record AdmissionMetricResponse(String code, String unit, BigDecimal value,
                                      @com.fasterxml.jackson.annotation.JsonInclude(
                                              com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                                      BigDecimal previousValue) {
    public AdmissionMetricResponse(String code, String unit, BigDecimal value) {
        this(code, unit, value, null);
    }

    public static AdmissionMetricResponse from(AdmissionMetric metric) {
        return new AdmissionMetricResponse(metric.getMetricCode(), metric.getUnit(), metric.getValue());
    }
}
