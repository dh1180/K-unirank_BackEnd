package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.*;
import com.kunirank.api.admission.entity.AdmissionMetric;
import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionMetricQuality;
import com.kunirank.api.admission.policy.AdmissionRankingEligibility;
import com.kunirank.api.admission.policy.OfficialRatioCatalog;
import com.kunirank.api.admission.repository.ComparisonMetricRepository;
import com.kunirank.api.university.entity.University;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class GradeComparisonService {
    private static final BigDecimal MIN_GRADE = new BigDecimal("1.00");
    private static final BigDecimal MAX_GRADE = new BigDecimal("9.00");
    private static final BigDecimal HALF_RANGE_GRADE = new BigDecimal("0.50");
    private static final BigDecimal HALF_RANGE_COLLEGE_GRADE = new BigDecimal("0.80");
    private static final BigDecimal NEAR_GRADE = new BigDecimal("0.10");

    private static final BigDecimal MIN_PCT = new BigDecimal("0.00");
    private static final BigDecimal MAX_PCT = new BigDecimal("100.00");
    private static final BigDecimal HALF_RANGE_PCT = new BigDecimal("6.00");
    private static final BigDecimal NEAR_PCT = new BigDecimal("1.00");

    private static final List<String> RESTRICTED_SELECTION_TERMS = List.of(
            "농어촌", "농·어촌", "특성화고", "특성화 고", "특성화고교",
            "기초생활", "기초수급", "차상위", "저소득", "고른기회",
            "기회균형", "기회균등", "사회통합", "사회배려", "국가보훈",
            "보훈대상", "특수교육", "장애인", "서해5도", "북한이탈",
            "재직자", "만학도", "평생학습", "성인학습",
            "재외국민", "외국인", "다문화", "지역인재"
    );
    private static final List<String> PROTECTED_MAJOR_TERMS = List.of(
            "의예", "의학과", "의학부", "의학전공", "의학계열", "의과대학",
            "치의예", "치의학", "치과대학",
            "한의예", "한의학", "한의과대학",
            "약학", "제약학과", "제약학부",
            "수의예", "수의학", "수의과대학"
    );
    private static final Set<String> VALID_REGIONS = Set.of(
            "서울", "경기", "인천", "부산", "대구", "광주", "대전", "울산", "세종",
            "강원", "충북", "충남", "전북", "전남", "경북", "경남", "제주"
    );
    private static final Map<String, List<String>> REGION_TOKENS = Map.ofEntries(
            Map.entry("광주", List.of("광주", "전남광주")),
            Map.entry("충북", List.of("충청북", "충북")),
            Map.entry("충남", List.of("충청남", "충남")),
            Map.entry("전북", List.of("전북", "전라북")),
            Map.entry("전남", List.of("전남", "전라남")),
            Map.entry("경북", List.of("경상북", "경북")),
            Map.entry("경남", List.of("경상남", "경남"))
    );

    private final ComparisonMetricRepository comparisonMetrics;
    private final JdbcTemplate jdbc;
    private final Map<Integer, Set<Long>> singleInquiryCache = new ConcurrentHashMap<>();

    public GradeComparisonService(ComparisonMetricRepository comparisonMetrics) {
        this(comparisonMetrics, null);
    }

    @Autowired
    public GradeComparisonService(ComparisonMetricRepository comparisonMetrics, JdbcTemplate jdbc) {
        this.comparisonMetrics = comparisonMetrics;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public GradeComparisonResponse compare(BigDecimal inputGrade, Integer requestedYear,
            String rawTrack, String rawSpecial, String rawScope, Integer requestedChartMin,
            String rawQuery, String rawRegion, int page, int size) {
        return compare(inputGrade, requestedYear, "susi", "university", "all",
                rawTrack, rawSpecial, rawScope, requestedChartMin, rawQuery, rawRegion, page, size, null);
    }

    @Transactional(readOnly = true)
    public GradeComparisonResponse compare(BigDecimal inputGrade, Integer requestedYear,
            String rawTrack, String rawSpecial, String rawScope, Integer requestedChartMin,
            String rawQuery, String rawRegion, int page, int size, String rawUniversity) {
        return compare(inputGrade, requestedYear, "susi", "university", "all",
                rawTrack, rawSpecial, rawScope, requestedChartMin, rawQuery, rawRegion, page, size, rawUniversity);
    }

    @Transactional(readOnly = true)
    public GradeComparisonResponse compare(BigDecimal inputGrade, Integer requestedYear,
            String rawMode, String rawSchoolType, String rawGroup,
            String rawTrack, String rawSpecial, String rawScope, Integer requestedChartMin,
            String rawQuery, String rawRegion, int page, int size, String rawUniversity) {
        boolean jeongsi = "jeongsi".equalsIgnoreCase(rawMode);
        String mode = jeongsi ? "jeongsi" : "susi";
        boolean college = "college".equalsIgnoreCase(rawSchoolType);
        String schoolType = college ? "college" : "university";
        String unit = jeongsi ? "백분위" : "등급";
        String group = normalizeGroupParam(rawGroup);

        BigDecimal grade = inputGrade == null ? null : inputGrade.setScale(2, RoundingMode.HALF_EVEN);
        if (grade != null) {
            if (!jeongsi && (grade.compareTo(MIN_GRADE) < 0 || grade.compareTo(MAX_GRADE) > 0)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "내신 등급은 1.00~9.00 범위로 입력해 주세요.");
            }
            if (jeongsi && (grade.compareTo(MIN_PCT) < 0 || grade.compareTo(MAX_PCT) > 0)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "백분위는 0~100 범위로 입력해 주세요.");
            }
        }

        String track = jeongsi ? "csat" : ("holistic".equalsIgnoreCase(rawTrack) ? "holistic" : "student");
        String category = jeongsi ? "수능" : ("student".equals(track) ? "학생부교과" : "학생부종합");
        String special = "all".equals(rawSpecial) ? "all" : "exclude";
        String scope = grade == null || "all".equals(rawScope) ? "all" : "near";
        int chartMin = requestedChartMin != null && Set.of(1, 2, 3, 5).contains(requestedChartMin)
                ? requestedChartMin : 2;
        List<String> regions = csv(rawRegion, 17, 60);
        if (!VALID_REGIONS.containsAll(regions))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "지역 조건을 확인해 주세요.");
        List<String> universities = csv(rawUniversity, 10, 160);
        List<String> terms = rawQuery == null ? List.of()
                : Arrays.stream(rawQuery.strip().split(","))
                    .map(String::strip).filter(t -> !t.isEmpty()).limit(5).toList();

        List<Integer> years = loadAvailableYears(jeongsi, college);
        Integer selectedYear = requestedYear != null && years.contains(requestedYear)
                ? requestedYear : (years.isEmpty() ? null : years.get(0));
        if (selectedYear == null) {
            return new GradeComparisonResponse(grade, null, years, mode, schoolType, group, unit,
                    track, special, scope, chartMin, 0, 0, page, size, false, List.of(), List.of());
        }

        List<AdmissionMetric> loadedMetrics = loadMetrics(selectedYear, jeongsi, college, category);
        Set<Long> singleInqSet = (jeongsi && !college) ? singleInquiryUniversities(selectedYear) : Set.of();

        Map<Long, RawResult> rawResults = new LinkedHashMap<>();
        for (AdmissionMetric metric : loadedMetrics) {
            if (!AdmissionMetricQuality.valid(metric)) continue;
            AdmissionResult result = metric.getResult();
            if ("exclude".equals(special) && RESTRICTED_SELECTION_TERMS.stream()
                    .anyMatch(result.getSelectionName()::contains)) continue;
            String normalizedGroup = AdmissionResultResponse.normalizeGroup(result.getRecruitmentGroup());
            if (jeongsi && !"all".equals(group) && !normalizedGroup.equals(group + "군")) continue;
            if (!terms.isEmpty() && terms.stream().noneMatch(term ->
                    result.getUnit().getName().toLowerCase(Locale.ROOT)
                            .contains(term.toLowerCase(Locale.ROOT)))) continue;
            if (!regions.isEmpty() && regions.stream().noneMatch(r -> matchesRegion(result.getUniversity(), r))) continue;
            if (!universities.isEmpty() && universities.stream().noneMatch(name ->
                    result.getUniversity().getName().replace(" ", "").equalsIgnoreCase(name.replace(" ", "")))) continue;

            RawResult row = rawResults.computeIfAbsent(result.getId(), id -> new RawResult(result));
            String code = metric.getMetricCode();
            if (!jeongsi) {
                if ("STUDENT_GRADE_70_CUT".equals(code) || ("COLLEGE_STUDENT_AVERAGE".equals(code) && row.cut70 == null)) {
                    row.cut70 = metric.getValue();
                    if ("COLLEGE_STUDENT_AVERAGE".equals(code)) row.avgBasis = true;
                } else if ("STUDENT_GRADE_50_CUT".equals(code)) {
                    row.cut50 = metric.getValue();
                }
            } else {
                if ("CSAT_PERCENTILE_MEAN_70_CUT".equals(code)) {
                    row.cut70 = metric.getValue();
                } else if ("CSAT_PERCENTILE_70_CUT".equals(code) && row.cut70 == null) {
                    row.cut70 = metric.getValue();
                } else if ("COLLEGE_CSAT_AVERAGE".equals(code) && row.cut70 == null) {
                    row.cut70 = metric.getValue();
                    row.avgBasis = true;
                } else if ("CSAT_PERCENTILE_MEAN_50_CUT".equals(code)) {
                    row.cut50 = metric.getValue();
                } else if ("CSAT_PERCENTILE_50_CUT".equals(code) && row.cut50 == null) {
                    row.cut50 = metric.getValue();
                }
            }
        }

        String phaseUpper = jeongsi ? "JEONGSI" : "SUSI";
        Map<Key, GradeComparisonRow> deduplicated = new LinkedHashMap<>();
        for (RawResult raw : rawResults.values()) {
            AdmissionResult result = raw.result;
            if (!jeongsi && raw.cut50 != null && raw.cut70 != null
                    && raw.cut50.compareTo(BigDecimal.ONE) == 0
                    && raw.cut70.compareTo(BigDecimal.ONE) == 0
                    && !protectedMajor(result)) continue;

            BigDecimal reference = raw.cut70 != null ? raw.cut70 : raw.cut50;
            if (reference == null) continue;
            BigDecimal gap = grade == null ? null : grade.subtract(reference).setScale(2, RoundingMode.HALF_EVEN);
            String basis = raw.avgBasis ? "평균" : (raw.cut70 != null ? "70% 컷" : "50% 컷");
            String srcType = result.getSource().getSourceType();
            String srcName = "UNIVERSITY".equals(srcType) ? "대학 입학처"
                    : "PROCOLLEGE".equals(srcType) ? "전문대학포털" : "대입정보포털 어디가";

            Integer quota = result.getRecruitmentCount();
            BigDecimal comp = result.getCompetitionRate();
            if (quota == null || comp == null) {
                var ratio = OfficialRatioCatalog.find(
                        result.getAdmissionYear(), result.getUniversity().getId(),
                        result.getPhase(), result.getUnit().getName(), result.getSelectionName());
                if (ratio.isPresent()) {
                    if (quota == null) quota = ratio.get().q();
                    if (comp == null) comp = ratio.get().c();
                }
            }

            String[] fit = fitTierAndLabel(grade, raw.cut50, reference, jeongsi);
            boolean singleInq = singleInqSet.contains(result.getUniversity().getId());
            boolean selective = Boolean.TRUE.equals(AdmissionRankingEligibility.restricted(
                    selectedYear, result.getUniversity().getName(), phaseUpper,
                    result.getSelectionCategory(), result.getSelectionName(), result.getUnit().getName()));
            String normGroup = AdmissionResultResponse.normalizeGroup(result.getRecruitmentGroup());

            GradeComparisonRow row = new GradeComparisonRow(
                    result.getId(), result.getUniversity().getId(), result.getUniversity().getName(),
                    result.getUnit().getId(), result.getUnit().getName(), result.getSelectionCategory(),
                    result.getSelectionName().isBlank() ? "전형명 미확인" : result.getSelectionName(),
                    raw.cut50, raw.cut70, reference, basis, srcType, srcName,
                    gap == null ? "공개 입결 조회" : positionLabel(gap, jeongsi),
                    gap == null ? "neutral" : positionTone(gap, jeongsi),
                    gap, gap == null ? null : gap.abs(),
                    normGroup, quota, comp, fit[0], fit[1], singleInq, selective
            );
            Key key = new Key(row.universityId(), row.recruitmentUnitId(),
                    row.selectionCategory(), result.getSelectionName().strip().toLowerCase(Locale.ROOT), normGroup);
            GradeComparisonRow current = deduplicated.get(key);
            if (current == null || strongerSource(row, current)) {
                deduplicated.put(key, row);
            }
        }

        BigDecimal halfRange = jeongsi ? HALF_RANGE_PCT : (college ? HALF_RANGE_COLLEGE_GRADE : HALF_RANGE_GRADE);
        BigDecimal minBound = jeongsi ? MIN_PCT : MIN_GRADE;
        BigDecimal maxBound = jeongsi ? MAX_PCT : MAX_GRADE;
        BigDecimal low = grade == null ? minBound : grade.subtract(halfRange).max(minBound);
        BigDecimal high = grade == null ? maxBound : grade.add(halfRange).min(maxBound);

        Comparator<GradeComparisonRow> refComparator = jeongsi
                ? Comparator.comparing(GradeComparisonRow::referenceCut).reversed()
                : Comparator.comparing(GradeComparisonRow::referenceCut);

        List<GradeComparisonRow> rows = deduplicated.values().stream()
                .filter(row -> "all".equals(scope) ||
                        (row.referenceCut().compareTo(low) >= 0 && row.referenceCut().compareTo(high) <= 0))
                .sorted(Comparator.comparing(GradeComparisonRow::absoluteGap, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(refComparator)
                        .thenComparing(GradeComparisonRow::universityName)
                        .thenComparing(GradeComparisonRow::recruitmentUnitName)
                        .thenComparing(GradeComparisonRow::selectionName))
                .toList();
        int totalCount = rows.size();

        Map<Long, List<GradeComparisonRow>> groups = rows.stream()
                .collect(Collectors.groupingBy(GradeComparisonRow::universityId,
                        LinkedHashMap::new, Collectors.toList()));
        List<GradeComparisonChart> charts = new ArrayList<>();
        for (List<GradeComparisonRow> grp : groups.values()) {
            if (grade == null) break;
            List<GradeComparisonRow> cuts70 = grp.stream().filter(r -> r.cut70() != null).toList();
            List<GradeComparisonRow> comparable = cuts70.isEmpty() ? grp : cuts70;
            if (comparable.size() < chartMin) continue;
            BigDecimal average = comparable.stream().map(GradeComparisonRow::referenceCut)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(comparable.size()), 2, RoundingMode.HALF_EVEN);
            BigDecimal gap = grade.subtract(average).setScale(2, RoundingMode.HALF_EVEN);
            GradeComparisonRow representative = grp.get(0);
            charts.add(new GradeComparisonChart(representative.universityId(),
                    representative.universityName(), average, comparable.size(),
                    college ? "평균" : (cuts70.isEmpty() ? "50% 컷" : "70% 컷"),
                    positionLabel(gap, jeongsi), positionTone(gap, jeongsi), gap.abs()));
        }
        Comparator<GradeComparisonChart> chartAvgOrder = jeongsi
                ? Comparator.comparing(GradeComparisonChart::averageCut).reversed()
                : Comparator.comparing(GradeComparisonChart::averageCut);
        charts.sort(Comparator.comparing(GradeComparisonChart::absoluteGap)
                .thenComparing(chartAvgOrder)
                .thenComparing(GradeComparisonChart::universityName));
        int chartCount = charts.size();
        List<GradeComparisonChart> visibleCharts = charts.subList(0, Math.min(16, charts.size()));
        int start = (int) Math.min((long) page * size, (long) totalCount);
        int end = Math.min(totalCount, start + size);
        return new GradeComparisonResponse(grade, selectedYear, years, mode, schoolType, group, unit,
                track, special, scope, chartMin, totalCount, chartCount, page, size,
                end < totalCount, rows.subList(start, end), visibleCharts);
    }

    private List<Integer> loadAvailableYears(boolean jeongsi, boolean college) {
        if (!jeongsi && !college) return comparisonMetrics.availableYears();
        if (jeongsi && !college) return comparisonMetrics.availableJeongsiYears();
        if (!jeongsi) return comparisonMetrics.availableCollegeSusiYears();
        return comparisonMetrics.availableCollegeJeongsiYears();
    }

    private List<AdmissionMetric> loadMetrics(int year, boolean jeongsi, boolean college, String category) {
        if (!jeongsi && !college) return comparisonMetrics.findComparisonMetrics(year, category);
        if (jeongsi && !college) return comparisonMetrics.findJeongsiMetrics(year);
        if (!jeongsi) return comparisonMetrics.findCollegeSusiMetrics(year);
        return comparisonMetrics.findCollegeJeongsiMetrics(year);
    }

    private Set<Long> singleInquiryUniversities(int year) {
        if (jdbc == null) return Set.of();
        return singleInquiryCache.computeIfAbsent(year, y -> {
            Map<Long, int[]> counts = new HashMap<>();
            jdbc.query("""
                SELECT r.university_id,
                       EXISTS(SELECT 1 FROM admission_metrics m1 WHERE m1.result_id=r.result_id AND m1.metric_code='CSAT_INQUIRY1_PERCENTILE_70_CUT') AS has_i1,
                       EXISTS(SELECT 1 FROM admission_metrics m2 WHERE m2.result_id=r.result_id AND m2.metric_code='CSAT_INQUIRY2_PERCENTILE_70_CUT') AS has_i2,
                       EXISTS(SELECT 1 FROM admission_metrics m3 WHERE m3.result_id=r.result_id AND m3.metric_code='CSAT_INQUIRY1_PERCENTILE_70_CUT' AND m3.value <> floor(m3.value)) AS has_decimal_i1
                FROM admission_results r
                JOIN universities u ON u.university_id=r.university_id
                JOIN recruitment_units ru ON ru.recruitment_unit_id=r.recruitment_unit_id
                WHERE r.admission_year=? AND r.admission_phase='JEONGSI' AND r.selection_category='수능' AND u.is_active AND ru.is_active
                """, rs -> {
                boolean i1 = rs.getBoolean(2), i2 = rs.getBoolean(3), dec = rs.getBoolean(4);
                if (!i1 && !i2) return;
                int[] c = counts.computeIfAbsent(rs.getLong(1), k -> new int[3]);
                c[0]++;
                if (i1 && i2) c[1]++;
                if (dec) c[2]++;
            }, y);
            Set<Long> out = new HashSet<>();
            counts.forEach((uid, c) -> {
                boolean twoAvg = c[2] >= 2 || (c[0] > 0 && c[2] * 5 >= c[0]);
                if (c[0] > 0 && (c[0] - c[1]) * 2 > c[0] && !twoAvg) out.add(uid);
            });
            return Set.copyOf(out);
        });
    }

    private static String normalizeGroupParam(String raw) {
        if (raw == null || raw.isBlank()) return "all";
        String s = raw.strip();
        if ("가".equals(s) || "가군".equals(s)) return "가";
        if ("나".equals(s) || "나군".equals(s)) return "나";
        if ("다".equals(s) || "다군".equals(s)) return "다";
        return "all";
    }

    private static String[] fitTierAndLabel(BigDecimal grade, BigDecimal cut50, BigDecimal ref, boolean jeongsi) {
        if (grade == null) return new String[]{"INFO", "참고"};
        BigDecimal top = cut50 != null ? cut50 : ref;
        if (jeongsi) {
            if (grade.compareTo(top.add(new BigDecimal("1.50"))) >= 0) return new String[]{"SAFE", "안정"};
            if (grade.compareTo(ref) >= 0) return new String[]{"FIT", "적정"};
            if (grade.compareTo(ref.subtract(new BigDecimal("2.50"))) >= 0) return new String[]{"REACH", "소신"};
            return new String[]{"UPWARD", "상향"};
        }
        if (grade.compareTo(top.subtract(new BigDecimal("0.25"))) <= 0) return new String[]{"SAFE", "안정"};
        if (grade.compareTo(ref) <= 0) return new String[]{"FIT", "적정"};
        if (grade.compareTo(ref.add(new BigDecimal("0.35"))) <= 0) return new String[]{"REACH", "소신"};
        return new String[]{"UPWARD", "상향"};
    }

    private static List<String> csv(String raw, int max, int length) {
        if (raw == null || raw.isBlank()) return List.of();
        var values = Arrays.stream(raw.split(",", -1)).map(String::strip).distinct().toList();
        if (raw.length() > length || values.size() > max || values.stream().anyMatch(String::isEmpty))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "검색 조건을 확인해 주세요.");
        return values;
    }

    private static boolean matchesRegion(University university, String region) {
        String actual = String.valueOf(university.getRegion()) + " " +
                String.valueOf(university.getAddress());
        return REGION_TOKENS.getOrDefault(region, List.of(region)).stream()
                .anyMatch(actual::contains);
    }

    private static boolean protectedMajor(AdmissionResult r) {
        String label = r.getUnit().getName() + " " + r.getUnit().getCollegeName();
        return PROTECTED_MAJOR_TERMS.stream().anyMatch(label::contains);
    }

    private static int sourcePriority(String source) {
        return switch (source) {
            case "UNIVERSITY" -> 2;
            case "ADIGA" -> 1;
            default -> 0;
        };
    }

    private static int countCuts(GradeComparisonRow row) {
        return (row.cut50() == null ? 0 : 1) + (row.cut70() == null ? 0 : 1);
    }

    private static boolean strongerSource(GradeComparisonRow next, GradeComparisonRow previous) {
        int bySource = Integer.compare(sourcePriority(next.sourceType()), sourcePriority(previous.sourceType()));
        return bySource > 0 || (bySource == 0 && countCuts(next) > countCuts(previous));
    }

    private static String positionTone(BigDecimal gap, boolean jeongsi) {
        BigDecimal near = jeongsi ? NEAR_PCT : NEAR_GRADE;
        if (gap.abs().compareTo(near) <= 0) return "near";
        if (jeongsi) return gap.signum() > 0 ? "ahead" : "behind";
        return gap.signum() < 0 ? "ahead" : "behind";
    }

    private static String positionLabel(BigDecimal gap, boolean jeongsi) {
        BigDecimal near = jeongsi ? NEAR_PCT : NEAR_GRADE;
        if (gap.abs().compareTo(near) <= 0) return "컷과 비슷";
        if (jeongsi) {
            return gap.abs().setScale(2).toPlainString() + "점 " + (gap.signum() > 0 ? "앞섬" : "부족");
        }
        return gap.abs().setScale(2).toPlainString() + "등급 " + (gap.signum() < 0 ? "앞섬" : "뒤");
    }

    private record Key(Long universityId, Long unitId, String category, String selection, String group) {}

    private static final class RawResult {
        final AdmissionResult result;
        BigDecimal cut50;
        BigDecimal cut70;
        boolean avgBasis;

        RawResult(AdmissionResult result) {
            this.result = result;
        }
    }
}
