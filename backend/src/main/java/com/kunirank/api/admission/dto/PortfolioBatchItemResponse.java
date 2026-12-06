package com.kunirank.api.admission.dto;

import java.math.BigDecimal;

public record PortfolioBatchItemResponse(
        AdmissionResultResponse result,
        String region,
        String universityType,
        String logoPath,
        BigDecimal avgTuition,
        BigDecimal employmentRate,
        BigDecimal dormitoryRate,
        BigDecimal scholarshipPerStudent
) {
}
