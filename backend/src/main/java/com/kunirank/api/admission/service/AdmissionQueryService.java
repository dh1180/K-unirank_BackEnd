package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.*;
import com.kunirank.api.admission.entity.*;
import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.policy.AdmissionMetricQuality;
import com.kunirank.api.admission.repository.*;
import com.kunirank.api.university.repository.UniversityRepository;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AdmissionQueryService {
    private final AdmissionResultRepository results;
    private final AdmissionMetricRepository metrics;
    private final RecruitmentUnitRepository units;
    private final UniversityRepository universities;
    private final PublishedAdmissions2026 published;
    private final AdmissionArchive2025 archive;

    public AdmissionQueryService(AdmissionResultRepository results,
                                 AdmissionMetricRepository metrics,
                                 RecruitmentUnitRepository units,
                                 UniversityRepository universities,
                                 PublishedAdmissions2026 published, AdmissionArchive2025 archive) {
        this.results = results;
        this.metrics = metrics;
        this.units = units;
        this.universities = universities;
        this.published = published;
        this.archive = archive;
    }

    @Transactional(readOnly = true)
    public AdmissionPageResponse search(Integer year, String q, String kind, String phase,
                                        String track, String metricsMode, int page, int size) {
        Specification<AdmissionResult> base = Specification.where(AdmissionResultPolicy.visible())
                .and(AdmissionResultPolicy.filtered(kind, phase, track))
                .and(AdmissionResultPolicy.searchable(q));
        boolean publicOnly = !"all".equalsIgnoreCase(metricsMode);
        if (publicOnly) base = base.and(AdmissionResultPolicy.hasPublicMetric());
        Integer selected = year;
        if (selected == null) {
            // Match Django's default: newest visible admission year.
            selected = results.latestYear(base).orElse(null);
        }
        var extra = published.additions(year != null || selected != null && selected > 2026 ? selected : null,
                null, null, q, kind, phase, track, metricsMode);
        if (!extra.isEmpty()) selected = 2026;
        var result = PublishedAdmissions2026.append(page(base, selected, page, size), extra);
        return selected != null && selected == 2025
                ? archive.append(result,null,null,null,q,kind,phase,track) : result;
    }

    @Transactional(readOnly = true)
    public AdmissionPageResponse forUniversity(long universityId, Integer year,
                                               String q, String phase, String track,
                                               String metricsMode, int page, int size) {
        universities.findById(universityId)
                .filter(com.kunirank.api.university.entity.University::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "대학을 찾을 수 없습니다."));
        Specification<AdmissionResult> base = Specification.where(AdmissionResultPolicy.visible())
                .and((root, query, cb) -> cb.equal(root.get("university").get("id"), universityId))
                .and(AdmissionResultPolicy.filtered(null, phase, track))
                .and(AdmissionResultPolicy.searchable(q));
        if (!"all".equalsIgnoreCase(metricsMode)) {
            base = base.and(AdmissionResultPolicy.hasPublicMetric());
        }
        var extra = published.additions(year, universityId, null, q, null, phase, track, metricsMode);
        return archive.append(PublishedAdmissions2026.append(page(base, year, page, size), extra),
                universityId,null,null,q,null,phase,track);
    }

    @Transactional(readOnly = true)
    public AdmissionPageResponse forUnit(long unitId, Integer year, String metricsMode,
                                         int page, int size) {
        if (AdmissionArchive2025.virtual(unitId)) {
            var empty = new AdmissionPageResponse(year, List.of(),page,size,0,0,false);
            var historical = archive.append(empty,null,unitId,null,null,null,null,null);
            if (historical.totalCount()==0 && (year==null || year==2025)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,"모집단위를 찾을 수 없습니다.");
            }
            return historical;
        }
        var unit = units.findByIdAndActiveTrueAndUniversityActiveTrue(unitId);
        if (unit.isEmpty() && PublishedAdmissions2026.virtualUnit(unitId)) {
            var all = published.additions(2026, 30L, unitId, null, null, null, null, "all");
            if (!all.isEmpty()) {
                var extra = all.stream().filter(r -> year == null || r.admissionYear() == year)
                        .filter(r -> "all".equalsIgnoreCase(metricsMode) || !r.metrics().isEmpty()).toList();
                return PublishedAdmissions2026.append(
                        new AdmissionPageResponse(year, List.of(), page, size, 0, 0, false), extra);
            }
        }
        var school = unit.orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "모집단위를 찾을 수 없습니다.")).getUniversity().getId();
        Specification<AdmissionResult> base = Specification.where(AdmissionResultPolicy.visible())
                .and(AdmissionResultPolicy.inUnit(unitId));
        if (!"all".equalsIgnoreCase(metricsMode)) {
            base = base.and(AdmissionResultPolicy.hasPublicMetric());
        }
        var extra = published.additions(year, school, unitId, null, null, null, null, metricsMode);
        return archive.append(PublishedAdmissions2026.append(page(base, year, page, size), extra),
                school,unitId,unit.orElseThrow(),null,null,null,null);
    }

    private AdmissionPageResponse page(Specification<AdmissionResult> base, Integer year,
                                       int page, int size) {
        if (year != null) base = base.and(AdmissionResultPolicy.inYear(year));
        Page<AdmissionResult> selected = results.findAll(base, PageRequest.of(
                page, size, Sort.by("university.name", "phase", "selectionCategory",
                        "selectionName", "unit.name", "id")
        ));
        List<AdmissionResult> content = selected.getContent();
        PreviousAdmission.Context comparison = PreviousAdmission.pairs(results, content);
        Map<Long, Long> prior = comparison.priorPairs();
        Map<Long, List<AdmissionMetricResponse>> byResult = Collections.emptyMap();
        if (!content.isEmpty()) {
            Set<Long> ids = content.stream().map(AdmissionResult::getId).collect(Collectors.toSet());
            ids.addAll(prior.values());
            byResult = metrics.findByResultIdInOrderByResultIdAscMetricCodeAsc(List.copyOf(ids)).stream()
              .filter(m -> AdmissionMetricQuality.isRank(m.getMetricCode()) || AdmissionMetricQuality.valid(m))
              .collect(Collectors.groupingBy(
                      metric -> metric.getResult().getId(),
                      Collectors.mapping(AdmissionMetricResponse::from, Collectors.toList())
              ));
        }
        Map<Long, List<AdmissionMetricResponse>> grouped = byResult;
        List<AdmissionResultResponse> items = content.stream()
                .map(r -> AdmissionResultResponse.from(r,
                        PreviousAdmission.compare(grouped.getOrDefault(r.getId(), List.of()),
                                grouped.getOrDefault(prior.getOrDefault(r.getId(), -1L), List.of()))))
                .map(published::correct)
                .toList();
        return new AdmissionPageResponse(year, archive.compare(items, comparison), page, size, selected.getTotalElements(),
                selected.getTotalPages(), selected.hasNext());
    }
}
