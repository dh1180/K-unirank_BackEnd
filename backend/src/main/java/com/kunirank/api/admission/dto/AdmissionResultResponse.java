package com.kunirank.api.admission.dto;

import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionCriteriaCatalog;
import java.math.BigDecimal;
import java.util.List;

public record AdmissionResultResponse(
        Long id, int admissionYear, Long universityId, String universityName,
        Long recruitmentUnitId, String recruitmentUnitName,
        String phase, String selectionCategory, String selectionName,
        String sourceType, String sourceUrl, Integer recruitmentCount,
        BigDecimal competitionRate, List<AdmissionMetricResponse> metrics
) {
    public static AdmissionResultResponse from(AdmissionResult result, List<AdmissionMetricResponse> metrics) {
        String sourceType = result.getSource().getSourceType();
        String sourceUrl = result.getSource().getSourceUrl();
        if (!"UNIVERSITY".equals(sourceType)) {
            var official = AdmissionCriteriaCatalog.findByUniversityId(result.getUniversity().getId())
                    .or(() -> AdmissionCriteriaCatalog.findByUniversityName(result.getUniversity().getName()));
            if (official.isPresent()) {
                String candidate = official.get().resultsPageUrl();
                if (candidate == null || !candidate.startsWith("http")) {
                    candidate = official.get().admissionsUrl();
                }
                if (candidate != null && candidate.startsWith("http")) {
                    sourceType = "UNIVERSITY";
                    sourceUrl = candidate;
                }
            }
        }
        return new AdmissionResultResponse(
                result.getId(), result.getAdmissionYear(), result.getUniversity().getId(),
                result.getUniversity().getName(), result.getUnit().getId(),
                result.getUnit().getName(), result.getPhase(), result.getSelectionCategory(),
                result.getSelectionName(), sourceType,
                sourceUrl, result.getRecruitmentCount(),
                result.getCompetitionRate(), metrics
        );
    }
}
