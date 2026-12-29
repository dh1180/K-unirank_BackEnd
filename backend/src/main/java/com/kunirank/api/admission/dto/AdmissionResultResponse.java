package com.kunirank.api.admission.dto;

import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionMetricQuality;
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
        BigDecimal competitionRate, Integer applicantCount, Integer finalRank, Integer reserveRank,
        List<AdmissionMetricResponse> metrics,
        BigDecimal csatCompetitionRate, BigDecimal schoolCompetitionRate,
        String supplementalSourceUrl, boolean sharedQuota
) {
    public AdmissionResultResponse withUnitId(long unitId) {
        return new AdmissionResultResponse(id,admissionYear,universityId,universityName,unitId,recruitmentUnitName,
                phase,selectionCategory,selectionName,recruitmentGroup,sourceType,sourceUrl,recruitmentCount,
                competitionRate,applicantCount,finalRank,reserveRank,metrics,csatCompetitionRate,schoolCompetitionRate,
                supplementalSourceUrl,sharedQuota);
    }

    public AdmissionResultResponse withMetrics(List<AdmissionMetricResponse> values) {
        return new AdmissionResultResponse(id, admissionYear, universityId, universityName,
                recruitmentUnitId, recruitmentUnitName, phase, selectionCategory, selectionName,
                recruitmentGroup, sourceType, sourceUrl, recruitmentCount, competitionRate,
                applicantCount, finalRank, reserveRank, values, csatCompetitionRate, schoolCompetitionRate,
                supplementalSourceUrl, sharedQuota);
    }

    private static Integer rank(List<AdmissionMetricResponse> metrics, String code) {
        return metrics.stream().filter(m -> code.equals(m.code()))
                .map(AdmissionMetricResponse::value)
                .filter(v -> v != null && v.signum() >= 0 && v.stripTrailingZeros().scale() <= 0
                        && v.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0)
                .map(BigDecimal::intValueExact).findFirst().orElse(null);
    }

    public static AdmissionResultResponse from(AdmissionResult result, List<AdmissionMetricResponse> metrics) {
        String sourceType = result.getSource().getSourceType();
        String sourceUrl = result.getSource().getSourceUrl();
        if (result.getAdmissionYear() == 2026 && !"UNIVERSITY".equals(sourceType)) {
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
        if (result.getAdmissionYear() == 2026 && !"UNIVERSITY".equals(result.getSource().getSourceType()) && (quota == null || comp == null)) {
            var ratio = OfficialRatioCatalog.find(
                    result.getAdmissionYear(),
                    result.getUniversity().getId(),
                    result.getPhase(),
                    result.getUnit().getName(),
                    result.getSelectionName(), result.getRecruitmentGroup(), quota, comp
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
                result.getSelectionName(),
                result.getRecruitmentGroup() == null ? "" : result.getRecruitmentGroup().strip(),
                sourceType,
                sourceUrl, quota,
                comp, result.getApplicantCount(),
                rank(metrics, AdmissionMetricQuality.FINAL_RANK),
                rank(metrics, AdmissionMetricQuality.RESERVE_RANK),
                metrics.stream().filter(m -> !AdmissionMetricQuality.isRank(m.code())).toList(),
                null, null, null, false
        );
    }
}
