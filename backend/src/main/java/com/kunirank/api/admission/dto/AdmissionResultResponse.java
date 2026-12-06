package com.kunirank.api.admission.dto;

import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionCriteriaCatalog;
import com.kunirank.api.admission.policy.OfficialRatioCatalog;
import java.math.BigDecimal;
import java.util.List;

public record AdmissionResultResponse(
        Long id, int admissionYear, Long universityId, String universityName,
        Long recruitmentUnitId, String recruitmentUnitName,
        String phase, String selectionCategory, String selectionName,
        String recruitmentGroup,
        String sourceType, String sourceUrl, Integer recruitmentCount,
        BigDecimal competitionRate, List<AdmissionMetricResponse> metrics
) {
    public static String normalizeGroup(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String trimmed = raw.strip();
        if (trimmed.contains("가")) return "가군";
        if (trimmed.contains("나")) return "나군";
        if (trimmed.contains("다")) return "다군";
        return trimmed;
    }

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
        Integer quota = result.getRecruitmentCount();
        BigDecimal comp = result.getCompetitionRate();
        if (quota == null || comp == null) {
            var ratio = OfficialRatioCatalog.find(
                    result.getAdmissionYear(),
                    result.getUniversity().getId(),
                    result.getPhase(),
                    result.getUnit().getName(),
                    result.getSelectionName()
            );
            if (ratio.isPresent()) {
                if (quota == null) quota = ratio.get().q();
                if (comp == null) comp = ratio.get().c();
            }
        }
        return new AdmissionResultResponse(
                result.getId(), result.getAdmissionYear(), result.getUniversity().getId(),
                result.getUniversity().getName(), result.getUnit().getId(),
                result.getUnit().getName(), result.getPhase(), result.getSelectionCategory(),
                result.getSelectionName(), normalizeGroup(result.getRecruitmentGroup()), sourceType,
                sourceUrl, quota,
                comp, metrics
        );
    }
}
