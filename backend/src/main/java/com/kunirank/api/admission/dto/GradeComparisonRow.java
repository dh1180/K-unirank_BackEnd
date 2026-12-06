package com.kunirank.api.admission.dto;

import java.math.BigDecimal;

public record GradeComparisonRow(
        Long resultId, Long universityId, String universityName,
        Long recruitmentUnitId, String recruitmentUnitName,
        String selectionCategory, String selectionName,
        BigDecimal cut50, BigDecimal cut70, BigDecimal referenceCut,
        String referenceBasis, String sourceType, String sourceName,
        String positionLabel, String positionTone, BigDecimal gap, BigDecimal absoluteGap,
        String recruitmentGroup, Integer recruitmentCount, BigDecimal competitionRate,
        String fitTier, String fitLabel, boolean singleInquiry, boolean selectiveTrack
) {
    public GradeComparisonRow(
            Long resultId, Long universityId, String universityName,
            Long recruitmentUnitId, String recruitmentUnitName,
            String selectionCategory, String selectionName,
            BigDecimal cut50, BigDecimal cut70, BigDecimal referenceCut,
            String referenceBasis, String sourceType, String sourceName,
            String positionLabel, String positionTone, BigDecimal gap, BigDecimal absoluteGap
    ) {
        this(resultId, universityId, universityName, recruitmentUnitId, recruitmentUnitName,
                selectionCategory, selectionName, cut50, cut70, referenceCut, referenceBasis,
                sourceType, sourceName, positionLabel, positionTone, gap, absoluteGap,
                "", null, null, "INFO", "참고", false, false);
    }
}
