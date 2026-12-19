package com.kunirank.api.ranking.service;

import com.kunirank.api.admission.policy.UniversityMetricQuality;
import com.kunirank.api.admission.service.CleanAdmissionAggregates;
import com.kunirank.api.deployment.DeploymentDataSource;
import com.kunirank.api.ranking.discovery.AdmissionRankingReview;
import com.kunirank.api.university.entity.University;
import com.kunirank.api.university.repository.UniversityRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Single source of truth for school category classification (4-year / college / cyber)
 * and multi-source initial Glicko-2 priors (Jeongsi CSAT, Susi GPA fallback, IST/academy
 * benchmarks, and junior-college / cyber baselines).
 */
@Service
public class UniversityPriorService {
    public enum SchoolKind {
        FOUR_YEAR,
        COLLEGE,
        CYBER_OPEN
    }

    public record Prior(
            SchoolKind kind,
            String categoryBadge,
            double rating,
            double rd,
            boolean seeded
    ) {}

    private record CachedSnapshot(Map<Long, Prior> priors, boolean hasAdmissionData, Instant expiresAt) {}

    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    private static final double NEUTRAL_TEST_RATING = 1500.0;
    private static final double NEUTRAL_TEST_RD = 350.0;

    private static final Map<String, Double> SPECIAL_BENCHMARKS = Map.ofEntries(
            Map.entry("한국과학기술원", 1845.0),
            Map.entry("포항공과대학교", 1830.0),
            Map.entry("경찰대학", 1740.0),
            Map.entry("울산과학기술원", 1715.0),
            Map.entry("광주과학기술원", 1710.0),
            Map.entry("대구경북과학기술원", 1705.0),
            Map.entry("한국에너지공과대학교", 1700.0),
            Map.entry("한국예술종합학교", 1665.0),
            Map.entry("육군사관학교", 1650.0),
            Map.entry("공군사관학교", 1645.0),
            Map.entry("해군사관학교", 1635.0),
            Map.entry("국군간호사관학교", 1620.0),
            Map.entry("한국전통문화대학교", 1550.0)
    );

    private static final Set<String> IST_SCHOOLS = Set.of(
            "한국과학기술원", "포항공과대학교", "울산과학기술원",
            "광주과학기술원", "대구경북과학기술원", "한국에너지공과대학교"
    );

    private static final Set<String> SPECIAL_ACADEMIES = Set.of(
            "경찰대학", "육군사관학교", "공군사관학교", "해군사관학교",
            "국군간호사관학교", "한국예술종합학교", "한국전통문화대학교"
    );

    private final UniversityRepository universities;
    private final CleanAdmissionAggregates aggregates;
    private final AdmissionRankingReview review;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate queryTx;
    private volatile CachedSnapshot cache;

    public UniversityPriorService(
            UniversityRepository universities,
            CleanAdmissionAggregates aggregates,
            AdmissionRankingReview review,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager) {
        this.universities = universities;
        this.aggregates = aggregates;
        this.review = review;
        this.jdbc = jdbc;
        this.queryTx = new TransactionTemplate(transactionManager);
        this.queryTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.queryTx.setReadOnly(true);
    }

    public void invalidateCache() {
        this.cache = null;
    }

    public static SchoolKind classifyKind(University u, boolean isProcollegeSource) {
        String name = u.getName() == null ? "" : u.getName().trim();
        String type = u.getUniversityType() == null ? "" : u.getUniversityType().trim();

        if (type.contains("사이버") || type.contains("원격") || type.contains("방송통신")
                || name.contains("사이버") || name.contains("방송통신대") || name.endsWith("디지털대학교")) {
            return SchoolKind.CYBER_OPEN;
        }
        if (isProcollegeSource
                || type.contains("전문") || type.contains("기능") || type.contains("전공대학")
                || name.endsWith("전문대학") || name.endsWith("기능대학")) {
            return SchoolKind.COLLEGE;
        }
        return SchoolKind.FOUR_YEAR;
    }

    public static String resolveBadge(University u, SchoolKind kind) {
        String name = u.getName() == null ? "" : u.getName().trim();
        String type = u.getUniversityType() == null ? "" : u.getUniversityType().trim();
        if (kind == SchoolKind.CYBER_OPEN) {
            return "사이버·원격";
        }
        if (kind == SchoolKind.COLLEGE) {
            return "전문대";
        }
        if (IST_SCHOOLS.contains(name)) {
            return "이공계특성화";
        }
        if (SPECIAL_ACADEMIES.contains(name)) {
            return "특수대학";
        }
        if (type.contains("교육대학") || name.endsWith("교육대학교") || "한국교원대학교".equals(name)) {
            return "교육대";
        }
        if (name.contains("캠퍼스")) {
            return "4년제 · 캠퍼스";
        }
        return "4년제";
    }

    public static boolean matchesKindFilter(SchoolKind kind, String rawFilter) {
        if (rawFilter == null || rawFilter.isBlank() || "all".equalsIgnoreCase(rawFilter)) {
            return true;
        }
        if ("four".equalsIgnoreCase(rawFilter)) {
            return kind == SchoolKind.FOUR_YEAR;
        }
        if ("college".equalsIgnoreCase(rawFilter)) {
            return kind == SchoolKind.COLLEGE;
        }
        return true;
    }

    /** Piecewise-linear 4-year Jeongsi CSAT 70% percentile -> rating [1260, 1895]. */
    public static double jeongsiPercentileToRating(double p) {
        double clamped = Math.max(20.0, Math.min(99.5, p));
        if (clamped >= 90.0) {
            return Math.min(1895.0, 1720.0 + (clamped - 90.0) * 22.0);
        }
        if (clamped >= 80.0) {
            return 1560.0 + (clamped - 80.0) * 16.0;
        }
        if (clamped >= 65.0) {
            return 1425.0 + (clamped - 65.0) * 9.0;
        }
        return Math.max(1260.0, 1425.0 - (65.0 - clamped) * 6.0);
    }

    /** Piecewise-linear 4-year Susi GPA 70% cut (1.0 best .. 9.0) -> rating [1270, 1740]. */
    public static double susiGradeToRating(double grade) {
        double g = Math.max(1.0, Math.min(9.0, grade));
        if (g <= 2.0) {
            return Math.min(1740.0, 1660.0 + (2.0 - g) * 130.0);
        }
        if (g <= 3.5) {
            return 1435.0 + (3.5 - g) * 150.0;
        }
        return Math.max(1270.0, 1435.0 - (g - 3.5) * 65.0);
    }

    /** Junior college GPA average (1.0 .. 9.0) -> rating [1170, 1385]. */
    public static double collegeGradeToRating(double grade) {
        double g = Math.max(1.0, Math.min(9.0, grade));
        return Math.max(1170.0, Math.min(1385.0, 1385.0 - (g - 1.5) * 38.0));
    }

    public Map<Long, Prior> loadPriors(List<University> activeUniversities) {
        CachedSnapshot current = this.cache;
        Instant now = Instant.now();
        if (current != null && current.expiresAt().isAfter(now)
                && current.priors().size() == activeUniversities.size()) {
            return current.priors();
        }
        CachedSnapshot built = DeploymentDataSource.isNonQueryRole()
                ? DeploymentDataSource.withQueryRole(() -> queryTx.execute(status -> buildSnapshot(activeUniversities, now)))
                : buildSnapshot(activeUniversities, now);
        this.cache = built;
        return built.priors();
    }

    public boolean hasAdmissionData(List<University> activeUniversities) {
        loadPriors(activeUniversities);
        CachedSnapshot current = this.cache;
        return current != null && current.hasAdmissionData();
    }

    private CachedSnapshot buildSnapshot(List<University> activeUniversities, Instant now) {
        Integer totalResults = jdbc.queryForObject("SELECT count(*) FROM admission_results", Integer.class);
        boolean hasAdmissions = totalResults != null && totalResults > 0;
        if (!hasAdmissions) {
            Map<Long, Prior> neutral = new HashMap<>();
            for (University u : activeUniversities) {
                SchoolKind kind = classifyKind(u, false);
                neutral.put(u.getId(), new Prior(kind, resolveBadge(u, kind), NEUTRAL_TEST_RATING, NEUTRAL_TEST_RD, false));
            }
            return new CachedSnapshot(Map.copyOf(neutral), false, now.plus(Duration.ofSeconds(5)));
        }

        Set<Long> procollegeIds = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT university_id FROM admission_sources WHERE source_type = 'PROCOLLEGE'",
                Long.class));

        Map<Long, Double> jeongsiMap = loadNonHeld4YearMetric("JEONGSI", "수능", "CSAT_PERCENTILE_MEAN_70_CUT");
        Map<Long, Double> susiMap = loadNonHeld4YearMetric("SUSI", "학생부교과", "STUDENT_GRADE_70_CUT");
        Map<Long, Double> collegeSusiMap = loadCollegeSusiGrades();

        Map<Long, Prior> map = new HashMap<>();
        for (University u : activeUniversities) {
            long uid = u.getId();
            String name = u.getName() == null ? "" : u.getName().trim();
            SchoolKind kind = classifyKind(u, procollegeIds.contains(uid));
            String badge = resolveBadge(u, kind);

            Double benchmark = SPECIAL_BENCHMARKS.get(name);
            if (benchmark != null) {
                Double jeongsi = jeongsiMap.get(uid);
                double rating = jeongsi != null
                        ? Math.max(benchmark, jeongsiPercentileToRating(jeongsi))
                        : benchmark;
                map.put(uid, new Prior(SchoolKind.FOUR_YEAR, badge, rating, 118.0, true));
                continue;
            }

            if (kind == SchoolKind.CYBER_OPEN) {
                map.put(uid, new Prior(kind, badge, 1220.0, 125.0, true));
                continue;
            }

            if (kind == SchoolKind.COLLEGE) {
                Double cg = collegeSusiMap.get(uid);
                double rating = cg != null ? collegeGradeToRating(cg) : 1240.0;
                map.put(uid, new Prior(kind, badge, rating, 125.0, true));
                continue;
            }

            // FOUR_YEAR general / education / industrial universities
            Double jeongsi = jeongsiMap.get(uid);
            Double susi = susiMap.get(uid);
            boolean artsOrPeSchool = name.contains("예술") || name.contains("체육");
            if (jeongsi != null) {
                double jRating = jeongsiPercentileToRating(jeongsi);
                // Blend 85% Jeongsi + 15% Susi when both exist for stability against single-year noise
                double finalRating = susi != null
                        ? jRating * 0.85 + susiGradeToRating(susi) * 0.15
                        : jRating;
                map.put(uid, new Prior(kind, badge, finalRating, 115.0, true));
            } else if (susi != null) {
                double sRating = susiGradeToRating(susi);
                if (artsOrPeSchool) {
                    sRating = Math.min(1560.0, sRating);
                }
                map.put(uid, new Prior(kind, badge, sRating, 130.0, true));
            } else {
                map.put(uid, new Prior(kind, badge, 1360.0, 140.0, true));
            }
        }
        return new CachedSnapshot(Map.copyOf(map), true, now.plus(CACHE_TTL));
    }

    private Map<Long, Double> loadNonHeld4YearMetric(String phase, String category, String code) {
        List<Integer> years = jdbc.queryForList(
                "SELECT DISTINCT admission_year FROM admission_results WHERE admission_phase = ? ORDER BY admission_year DESC",
                Integer.class, phase);
        if (years.isEmpty()) {
            return Map.of();
        }
        int latestYear = years.get(0);
        Map<Long, AdmissionRankingReview.Assessment> assessments =
                review.assess(latestYear, phase, category, code);
        Map<Long, Double> result = new HashMap<>();
        for (CleanAdmissionAggregates.Aggregate agg :
                aggregates.load(latestYear, null, phase, category, code)) {
            long uid = agg.key().universityId();
            AdmissionRankingReview.Assessment assessment = assessments.get(uid);
            if (assessment != null && assessment.held()) {
                continue;
            }
            if (agg.value() != null) {
                result.put(uid, agg.value().doubleValue());
            }
        }

        // Prevent medical/pharmacy/nursing quotas at comprehensive universities from distorting whole-school priors
        if ("JEONGSI".equals(phase)) {
            Map<Long, List<double[]>> nonMedSamples = new HashMap<>();
            jdbc.query("""
                    SELECT r.university_id, u.name, ru.name, ru.college_name, r.selection_name,
                           m.value, m.unit, r.recruitment_count
                    FROM admission_results r
                    JOIN universities u ON u.university_id = r.university_id
                    JOIN admission_sources s ON s.source_id = r.source_id
                    JOIN recruitment_units ru ON ru.recruitment_unit_id = r.recruitment_unit_id
                    JOIN admission_metrics m ON m.result_id = r.result_id
                    WHERE r.admission_year = ? AND r.admission_phase = 'JEONGSI'
                      AND r.selection_category = '수능'
                      AND m.metric_code = ?
                      AND s.source_type IN ('ADIGA', 'UNIVERSITY')
                      AND u.is_active AND ru.is_active
                    """, rs -> {
                long uid = rs.getLong(1);
                if (!result.containsKey(uid)) return;
                String uName = rs.getString(2);
                String unitName = rs.getString(3);
                String collegeName = rs.getString(4);
                String selName = rs.getString(5);
                if (AdmissionRankingReview.isMedicalOrNursingUnit(unitName)
                        || CleanAdmissionAggregates.isExcludedForGeneralRanking(uName, "JEONGSI", unitName, collegeName, selName)
                        || !UniversityMetricQuality.include(uName, code, rs.getString(7), rs.getBigDecimal(6))) {
                    return;
                }
                double val = rs.getDouble(6);
                Integer cnt = (Integer) rs.getObject(8);
                double w = (cnt != null && cnt > 0) ? cnt : 1.0;
                nonMedSamples.computeIfAbsent(uid, k -> new java.util.ArrayList<>()).add(new double[]{val, w});
            }, latestYear, code);

            nonMedSamples.forEach((uid, samples) -> {
                if (samples.size() >= 5) {
                    double wSum = 0.0;
                    double vSum = 0.0;
                    for (double[] pair : samples) {
                        vSum += pair[0] * pair[1];
                        wSum += pair[1];
                    }
                    if (wSum > 0) {
                        result.put(uid, vSum / wSum);
                    }
                }
            });
        }
        return result;
    }

    private Map<Long, Double> loadCollegeSusiGrades() {
        List<Integer> years = jdbc.queryForList(
                "SELECT DISTINCT admission_year FROM admission_results WHERE admission_phase = 'SUSI' ORDER BY admission_year DESC",
                Integer.class);
        if (years.isEmpty()) {
            return Map.of();
        }
        int latestYear = years.get(0);
        Map<Long, List<Double>> samples = new HashMap<>();
        jdbc.query("""
                SELECT r.university_id, u.name, m.value, m.unit
                FROM admission_results r
                JOIN universities u ON u.university_id = r.university_id
                JOIN admission_sources s ON s.source_id = r.source_id
                JOIN admission_metrics m ON m.result_id = r.result_id
                WHERE r.admission_year = ? AND r.admission_phase = 'SUSI'
                  AND (s.source_type = 'PROCOLLEGE' OR (s.source_type = 'UNIVERSITY' AND (
                      u.university_type LIKE '%전문%' OR u.university_type LIKE '%기능%' OR u.university_type LIKE '%전공대학%')))
                  AND m.metric_code = 'COLLEGE_STUDENT_AVERAGE'
                  AND u.is_active
                """, rs -> {
            double val = rs.getDouble(3);
            if (val >= 1.0 && val <= 9.0
                    && UniversityMetricQuality.include(rs.getString(2), "COLLEGE_STUDENT_AVERAGE", rs.getString(4), rs.getBigDecimal(3))) {
                samples.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>()).add(val);
            }
        }, latestYear);

        Map<Long, Double> averages = new HashMap<>();
        final double priorMeanGrade = 4.6;
        final double priorWeight = 6.0;
        samples.forEach((uid, list) -> {
            double sum = list.stream().mapToDouble(Double::doubleValue).sum();
            // Empirical Bayes shrinkage so 1~2 major tiny colleges do not outrank comprehensive top colleges
            double shrunkAvg = (sum + priorWeight * priorMeanGrade) / (list.size() + priorWeight);
            averages.put(uid, shrunkAvg);
        });
        return averages;
    }
}
