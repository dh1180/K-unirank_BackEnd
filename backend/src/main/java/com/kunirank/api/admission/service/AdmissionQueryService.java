package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.*;
import com.kunirank.api.admission.entity.*;
import com.kunirank.api.admission.policy.AdmissionMetricQuality;
import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.repository.*;
import com.kunirank.api.university.repository.UniversityRepository;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AdmissionQueryService {
    private final AdmissionResultRepository results;
    private final AdmissionMetricRepository metrics;
    private final RecruitmentUnitRepository units;
    private final UniversityRepository universities;
    private final JdbcTemplate jdbc;

    public AdmissionQueryService(AdmissionResultRepository results,
                                 AdmissionMetricRepository metrics,
                                 RecruitmentUnitRepository units,
                                 UniversityRepository universities) {
        this(results, metrics, units, universities, null);
    }

    @Autowired
    public AdmissionQueryService(AdmissionResultRepository results,
                                 AdmissionMetricRepository metrics,
                                 RecruitmentUnitRepository units,
                                 UniversityRepository universities,
                                 JdbcTemplate jdbc) {
        this.results = results;
        this.metrics = metrics;
        this.units = units;
        this.universities = universities;
        this.jdbc = jdbc;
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
            selected = results.latestYear(base).orElse(null);
        }
        return page(base, selected, page, size);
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
        return page(base, year, page, size);
    }

    @Transactional(readOnly = true)
    public AdmissionPageResponse forUnit(long unitId, Integer year, String metricsMode,
                                         int page, int size) {
        units.findByIdAndActiveTrueAndUniversityActiveTrue(unitId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "모집단위를 찾을 수 없습니다."));
        Specification<AdmissionResult> base = Specification.where(AdmissionResultPolicy.visible())
                .and(AdmissionResultPolicy.inUnit(unitId));
        if (!"all".equalsIgnoreCase(metricsMode)) {
            base = base.and(AdmissionResultPolicy.hasPublicMetric());
        }
        return page(base, year, page, size);
    }

    @Transactional(readOnly = true)
    public List<PortfolioBatchItemResponse> batch(String rawIds) {
        if (rawIds == null || rawIds.isBlank()) return List.of();
        List<Long> requested = Arrays.stream(rawIds.split(","))
                .map(String::strip)
                .filter(s -> s.matches("[1-9][0-9]{0,12}"))
                .map(Long::parseLong)
                .distinct()
                .limit(16)
                .toList();
        if (requested.isEmpty()) return List.of();

        List<AdmissionResult> loaded = results.findByIdIn(requested).stream()
                .filter(r -> r.getUniversity().isActive() && r.getUnit().isActive())
                .toList();
        if (loaded.isEmpty()) return List.of();

        Map<Long, List<AdmissionMetricResponse>> grouped = metrics.findByResultIdInOrderByResultIdAscMetricCodeAsc(
                loaded.stream().map(AdmissionResult::getId).toList()
        ).stream()
                .filter(AdmissionMetricQuality::valid)
                .collect(Collectors.groupingBy(
                        m -> m.getResult().getId(),
                        Collectors.mapping(AdmissionMetricResponse::from, Collectors.toList())
                ));

        Set<Long> univIds = loaded.stream().map(r -> r.getUniversity().getId()).collect(Collectors.toSet());
        Map<Long, Map<String, BigDecimal>> indicatorByUniv = new HashMap<>();
        if (jdbc != null && !univIds.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(univIds.size(), "?"));
            jdbc.query("""
                    SELECT DISTINCT ON (university_id, indicator_code) university_id, indicator_code, value
                    FROM university_indicators
                    WHERE university_id IN (""" + placeholders + """
                    ) AND source='ACADEMYINFO' AND value > 0
                      AND indicator_code IN ('AVG_TUITION','EMPLOYMENT_RATE','DORMITORY_CAPACITY_RATE','SCHOLARSHIP_PER_STUDENT')
                    ORDER BY university_id, indicator_code, year DESC, indicator_id DESC
                    """, rs -> {
                indicatorByUniv.computeIfAbsent(rs.getLong(1), k -> new HashMap<>())
                        .put(rs.getString(2), rs.getBigDecimal(3));
            }, univIds.toArray());
        }

        Map<Long, AdmissionResult> byId = loaded.stream()
                .collect(Collectors.toMap(AdmissionResult::getId, r -> r));
        List<PortfolioBatchItemResponse> out = new ArrayList<>();
        for (Long id : requested) {
            AdmissionResult r = byId.get(id);
            if (r == null) continue;
            var u = r.getUniversity();
            Map<String, BigDecimal> inds = indicatorByUniv.getOrDefault(u.getId(), Map.of());
            out.add(new PortfolioBatchItemResponse(
                    AdmissionResultResponse.from(r, grouped.getOrDefault(id, List.of())),
                    u.getRegion(),
                    u.getUniversityType(),
                    u.getLogoPath(),
                    inds.get("AVG_TUITION"),
                    inds.get("EMPLOYMENT_RATE"),
                    inds.get("DORMITORY_CAPACITY_RATE"),
                    inds.get("SCHOLARSHIP_PER_STUDENT")
            ));
        }
        return out;
    }

    private AdmissionPageResponse page(Specification<AdmissionResult> base, Integer year,
                                       int page, int size) {
        if (year != null) base = base.and(AdmissionResultPolicy.inYear(year));
        Page<AdmissionResult> selected = results.findAll(base, PageRequest.of(
                page, size, Sort.by("university.name", "phase", "selectionCategory",
                        "selectionName", "unit.name", "id")
        ));
        List<AdmissionResult> content = selected.getContent();
        Map<Long, List<AdmissionMetricResponse>> byResult = Collections.emptyMap();
        if (!content.isEmpty()) {
            byResult = metrics.findByResultIdInOrderByResultIdAscMetricCodeAsc(
                    content.stream().map(AdmissionResult::getId).toList()
            ).stream()
                    .filter(AdmissionMetricQuality::valid)
                    .collect(Collectors.groupingBy(
                            metric -> metric.getResult().getId(),
                            Collectors.mapping(AdmissionMetricResponse::from, Collectors.toList())
                    ));
        }
        Map<Long, List<AdmissionMetricResponse>> grouped = byResult;
        List<AdmissionResultResponse> items = content.stream()
                .map(r -> AdmissionResultResponse.from(r,
                        grouped.getOrDefault(r.getId(), List.of())))
                .toList();
        return new AdmissionPageResponse(year, items, page, size, selected.getTotalElements(),
                selected.getTotalPages(), selected.hasNext());
    }
}
