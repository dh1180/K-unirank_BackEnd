package com.kunirank.api.admission.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.admission.dto.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Read-only publication of reviewed 2026 rows. No inferred scores or allocations.
 * The live inventory wins over the supplement even for a DB row hidden by a score filter.
 */
@Component
final class PublishedAdmissions2026 {
    private record Add(long id, long school, long unit, String dept, String phase, String group,
                       String category, String track, Integer quota, Integer applicants, BigDecimal rate,
                       Map<String, BigDecimal> grades, boolean shared, String source) {}
    private record Correction(long id, long school, long unit, String dept, String phase, String track,
                              String group, Integer old, Integer quota, Integer applicants, BigDecimal rate,
                              BigDecimal csat, BigDecimal schoolRecord, Map<String, BigDecimal> grades, String source) {}
    private record Catalog(Map<String, String> sources, List<Add> additions, List<Correction> updates) {}
    private static final Map<Long, String> SCHOOLS = Map.of(
            30L, "경북과학대학교", 68L, "국제예술대학교", 544L, "경동대학교 메트로폴캠퍼스",
            543L, "경동대학교 메디컬캠퍼스", 29L, "경복대학교");
    private final JdbcTemplate jdbc;
    private final Catalog catalog;
    private final Map<Long, Correction> corrections;

    PublishedAdmissions2026(JdbcTemplate jdbc) throws IOException {
        this.jdbc = jdbc;
        try (var in = PublishedAdmissions2026.class.getResourceAsStream("/admissions/official-20261230.json")) {
            catalog = new ObjectMapper().readValue(in, Catalog.class);
        }
        corrections = catalog.updates.stream().collect(Collectors.toUnmodifiableMap(Correction::id, Function.identity()));
    }

    private static List<AdmissionMetricResponse> grades(Map<String, BigDecimal> values) {
        return values.entrySet().stream().map(e -> new AdmissionMetricResponse(e.getKey(), "등급", e.getValue())).toList();
    }

    AdmissionResultResponse correct(AdmissionResultResponse r) {
        Correction c = corrections.get(r.id());
        if (c == null || r.admissionYear() != 2026 || r.universityId() != c.school
                || !SCHOOLS.get(c.school).equals(r.universityName()) || r.recruitmentUnitId() != c.unit
                || !c.dept.equals(r.recruitmentUnitName()) || !c.phase.equals(r.phase())
                || r.competitionRate() == null || c.rate.compareTo(r.competitionRate().setScale(2, RoundingMode.HALF_UP)) != 0)
            return r;

        boolean split = c.school == 29;
        if (split) {
            if (!c.track.equals((r.selectionCategory() + r.selectionName()).strip())
                    || r.recruitmentGroup().contains("야간")) return r;
        } else if (!c.track.equals(r.selectionName())
                || !(Objects.equals(c.old, r.recruitmentCount()) || Objects.equals(c.quota, r.recruitmentCount()))
                || (r.applicantCount() != null && !r.applicantCount().equals(c.applicants))
                || (!r.recruitmentGroup().isBlank() && !r.recruitmentGroup().equals(c.group))) {
            return r;
        }
        var metrics = new ArrayList<>(r.metrics());
        for (var g : grades(c.grades)) {
            if (r.metrics().stream().noneMatch(m -> m.code().equals(g.code()))) metrics.add(g);
        }
        return new AdmissionResultResponse(r.id(), 2026, r.universityId(), r.universityName(),
                r.recruitmentUnitId(), r.recruitmentUnitName(), r.phase(), r.selectionCategory(), r.selectionName(),
                split ? r.recruitmentGroup() : c.group, r.sourceType(), r.sourceUrl(),
                split ? r.recruitmentCount() : c.quota, r.competitionRate(),
                split ? r.applicantCount() : c.applicants, r.finalRank(), r.reserveRank(),
                List.copyOf(metrics), c.csat, c.schoolRecord, catalog.sources.get(c.source), false);
    }

    private record Existing(long school, String name, Long unit, String dept, boolean active, String phase,
                            String category, String track, String group) {
        boolean sameTrack(Add a) {
            if (!a.phase.equals(phase)) return false;
            String label = (category + track).replaceAll("\\s+", "");
            if (school == 544) return label.contains(a.track);
            String round = group.replace(" ", "");
            if (phase.equals("SUSI") && (round.contains("1차") || round.contains("2차"))
                    && !round.contains(a.group.substring(0,4))) return false;
            if (school == 68) return label.contains(a.track.replace(" ", ""));
            if (round.contains("야간") && !a.group.contains("야간")
                    || round.contains("주간") && a.group.contains("야간")) return false;
            return label.contains(a.track.isEmpty() ? a.category : a.track);
        }
    }

    // Stable public unit keys for the 13 departments not yet present in the school directory.
    static boolean virtualUnit(long id) { return id >= 2026003001L && id <= 2026003013L; }

    private static boolean matches(Add a, String kind, String phase, String track, String[] words) {
        if ("four".equals(kind) && a.school != 544 || "college".equals(kind) && a.school == 544) return false;
        if (("SUSI".equals(phase) || "JEONGSI".equals(phase)) && !a.phase.equals(phase)) return false;
        if (track != null && !track.isBlank()) {
            if ("practical".equals(track) && !a.category.contains("실기")) return false;
            if (Set.of("student","holistic","essay","csat").contains(track)) return false;
        }
        for (String word : words) {
            if (!SCHOOLS.get(a.school).contains(word) && !a.dept.contains(word)
                    && !a.category.contains(word) && !a.track.contains(word)) return false;
        }
        return true;
    }

    List<AdmissionResultResponse> additions(Integer year, Long school, Long unit, String q,
                                             String kind, String phase, String track, String mode) {
        if (year != null && year != 2026) return List.of();
        String[] words = q == null ? new String[0] : q.strip().split("(?U)\\s+");
        var candidates = catalog.additions.stream()
                .filter(a -> school == null || school == a.school)
                .filter(a -> unit == null || unit == a.unit || a.school == 30 && !virtualUnit(unit))
                .filter(a -> "all".equalsIgnoreCase(mode) || !a.grades.isEmpty())
                .filter(a -> matches(a, kind, phase, track, words)).toList();
        if (candidates.isEmpty()) return List.of();

        // One bounded read independent of page size. Include inactive units to prevent resurrecting them.
        var inventory = jdbc.query("""
            SELECT u.university_id,u.name,d.recruitment_unit_id,d.name,d.is_active,
                   r.admission_phase,r.selection_category,r.selection_name,r.recruitment_group
            FROM universities u LEFT JOIN recruitment_units d ON d.university_id=u.university_id
              AND (u.university_id<>544 OR d.recruitment_unit_id=11371)
            LEFT JOIN admission_results r ON r.recruitment_unit_id=d.recruitment_unit_id
              AND r.university_id=u.university_id AND r.admission_year=2026
              AND (u.university_id<>68 OR r.admission_phase='SUSI')
            WHERE u.is_active AND u.university_id IN (30,68,544)
            """, (rs, i) -> new Existing(rs.getLong(1),rs.getString(2),rs.getObject(3,Long.class),
                rs.getString(4),rs.getBoolean(5),rs.getString(6),rs.getString(7),rs.getString(8),rs.getString(9)));
        var extra = new ArrayList<AdmissionResultResponse>();
        for (Add a : candidates) {
            var schoolRows = inventory.stream().filter(x -> x.school == a.school && SCHOOLS.get(a.school).equals(x.name)).toList();
            if (schoolRows.isEmpty()) continue;
            var dept = schoolRows.stream().filter(x -> a.dept.equals(x.dept)).toList();
            long uid = a.unit;
            if (a.school == 30) {
                if (!dept.isEmpty()) {
                    var ids = dept.stream().filter(Existing::active).map(Existing::unit).distinct().toList();
                    if (ids.size() != 1) continue;
                    uid = ids.getFirst();
                }
            } else if (dept.stream().noneMatch(x -> x.active && x.unit == a.unit)) continue;
            if (unit != null && uid != unit || dept.stream().anyMatch(x -> x.sameTrack(a))) continue;
            String link = catalog.sources.get(a.source);
            extra.add(new AdmissionResultResponse(a.id,2026,a.school,SCHOOLS.get(a.school),uid,a.dept,a.phase,
                    a.category,a.track,a.group,a.school == 30 ? "PROCOLLEGE" : "UNIVERSITY",link,
                    a.quota,a.rate,a.applicants,null,null,grades(a.grades),null,null,link,a.shared));
        }
        return extra;
    }

    // Retain the server's stable DB order. Fill the last page first, then serve the remaining rows.
    static AdmissionPageResponse append(AdmissionPageResponse base, List<AdmissionResultResponse> extra) {
        if (extra.isEmpty()) return base;
        long start = (long) base.page() * base.size() - base.totalCount();
        long total = base.totalCount() + extra.size();
        int pages = (int)((total + base.size() - 1) / base.size());
        var rows = new ArrayList<>(base.items());
        extra.stream().skip(Math.max(0, start)).limit(Math.max(0, base.size() + Math.min(start, 0))).forEach(rows::add);
        return new AdmissionPageResponse(base.selectedYear(),List.copyOf(rows),base.page(),base.size(),
                total,pages,base.page()+1 < pages);
    }
}
