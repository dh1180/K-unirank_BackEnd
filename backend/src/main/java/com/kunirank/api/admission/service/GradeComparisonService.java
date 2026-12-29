package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.*;
import com.kunirank.api.admission.entity.AdmissionMetric;
import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.repository.ComparisonMetricRepository;
import com.kunirank.api.university.entity.University;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GradeComparisonService {
    private static final BigDecimal MIN_GRADE = new BigDecimal("1.00");
    private static final BigDecimal MAX_GRADE = new BigDecimal("9.00");
    private static final BigDecimal HALF_RANGE = new BigDecimal("0.50");
    private static final BigDecimal NEAR = new BigDecimal("0.10");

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
    private static final Pattern SPACES = Pattern.compile("(?U)\\s+");
    private static final Set<String> MEDICINE = Set.of("의예", "의예과", "의학과", "의학부");
    // An explicit department is narrower than the keyword 경영 (산업경영공학과, 글로벌금융전공, etc.).
    private static final Pattern BUSINESS = Pattern.compile(
            "(?:경영학(?:과|부|전공)|경영학부\\(경영학(?:전공)?\\)|경영회계계열)(?:\\((?:서울|주간|야간)\\))?");

    private final ComparisonMetricRepository comparisonMetrics;

    public GradeComparisonService(ComparisonMetricRepository comparisonMetrics) {
        this.comparisonMetrics = comparisonMetrics;
    }

    @Transactional(readOnly = true)
    public GradeComparisonResponse compare(BigDecimal inputGrade, Integer requestedYear,
            String rawTrack, String rawSpecial, String rawScope, Integer requestedChartMin,
            String rawQuery, String rawRegion, int page, int size) {
        return compare(inputGrade, requestedYear, rawTrack, rawSpecial, rawScope,
                requestedChartMin, rawQuery, rawRegion, page, size, null);
    }

    @Transactional(readOnly = true)
    public GradeComparisonResponse compare(BigDecimal inputGrade, Integer requestedYear,
            String rawTrack, String rawSpecial, String rawScope, Integer requestedChartMin,
            String rawQuery, String rawRegion, int page, int size, String rawUniversity) {
        BigDecimal grade = inputGrade == null ? null : inputGrade.setScale(2, RoundingMode.HALF_EVEN);
        String track = "holistic".equalsIgnoreCase(rawTrack) ? "holistic" : "student";
        String category = "student".equals(track) ? "학생부교과" : "학생부종합";
        String special = switch (rawSpecial == null ? "" : rawSpecial) {
            case "balanced", "balanceOnly", "all" -> rawSpecial;
            default -> "exclude";
        };
        String scope = grade == null || "all".equals(rawScope) ? "all" : "near";
        int chartMin = requestedChartMin != null && Set.of(1, 2, 3, 5).contains(requestedChartMin)
                ? requestedChartMin : 2;
        List<String> regions = csv(rawRegion, 17, 60);
        if (!VALID_REGIONS.containsAll(regions))
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "지역 조건을 확인해 주세요.");
        List<String> universities = csv(rawUniversity, 10, 160).stream()
                .map(name -> name.replace(" ", "").toLowerCase(Locale.ROOT)).distinct().toList();
        List<String> terms = rawQuery == null ? List.of()
                : Arrays.stream(rawQuery.strip().split(","))
                    .map(GradeComparisonService::compactMajor).filter(t -> !t.isEmpty()).limit(5).toList();

        List<Integer> years = comparisonMetrics.availableYears();
        Integer selectedYear = requestedYear != null && years.contains(requestedYear)
                ? requestedYear : (years.isEmpty() ? null : years.get(0));
        if (selectedYear == null) {
            return new GradeComparisonResponse(grade, null, years, track, special, scope,
                    chartMin, 0, 0, page, size, false, List.of(), List.of());
        }

        // A single result may have both 50% and 70% cut metrics.
        // Source priority must be evaluated BEFORE the near-range filter.
        Map<String, Boolean> includedSelections = new HashMap<>();
        Map<Long, Boolean> regionMatches = new HashMap<>();
        Map<String, Boolean> majorMatches = new HashMap<>();
        Map<Long, RawResult> rawResults = new LinkedHashMap<>();
        // Restrict the fetch by school before materializing entities. Never bind an empty IN list.
        for (AdmissionMetric metric : comparisonMetrics.findComparisonMetrics(selectedYear, category,
                universities.isEmpty(), universities.isEmpty() ? List.of("") : universities)) {
            AdmissionResult result = metric.getResult();
            if (!includedSelections.computeIfAbsent(result.getSelectionName(),
                    name -> GradeComparisonSelection.includes(name, special))) continue;
            if (!regions.isEmpty() && !regionMatches.computeIfAbsent(result.getUniversity().getId(),
                    id -> regions.contains(regionOf(result.getUniversity())))) continue;
            if (!terms.isEmpty() && !majorMatches.computeIfAbsent(result.getUnit().getName(),
                    name -> matchesMajor(name, terms))) continue;

            RawResult row = rawResults.computeIfAbsent(result.getId(), id -> new RawResult(result));
            if ("STUDENT_GRADE_70_CUT".equals(metric.getMetricCode())) {
                row.cut70 = metric.getValue();
            } else if ("STUDENT_GRADE_50_CUT".equals(metric.getMetricCode())) {
                row.cut50 = metric.getValue();
            }
        }

        Map<Key, GradeComparisonRow> deduplicated = new LinkedHashMap<>();
        for (RawResult raw : rawResults.values()) {
            AdmissionResult result = raw.result;
            // Both 1.0 values represent an outlier except the five protected professions.
            if (raw.cut50 != null && raw.cut70 != null
                    && raw.cut50.compareTo(BigDecimal.ONE) == 0
                    && raw.cut70.compareTo(BigDecimal.ONE) == 0
                    && !protectedMajor(result)) continue;

            BigDecimal reference = raw.cut70 != null ? raw.cut70 : raw.cut50;
            if (reference == null) continue;
            BigDecimal gap = grade == null ? null : grade.subtract(reference).setScale(2, RoundingMode.HALF_EVEN);
            GradeComparisonRow row = new GradeComparisonRow(
                    result.getId(), result.getUniversity().getId(), result.getUniversity().getName(),
                    result.getUnit().getId(), result.getUnit().getName(), result.getSelectionCategory(),
                    result.getSelectionName().isBlank() ? "전형명 미확인" : result.getSelectionName(),
                    raw.cut50, raw.cut70, reference,
                    raw.cut70 != null ? "70% 컷" : "50% 컷",
                    result.getSource().getSourceType(),
                    "UNIVERSITY".equals(result.getSource().getSourceType()) ? "대학 입학처" : "대입정보포털 어디가",
                    gap == null ? "공개 입결 조회" : positionLabel(gap), gap == null ? "neutral" : positionTone(gap), gap, gap == null ? null : gap.abs(),
                    result.getRecruitmentCount(), result.getCompetitionRate()
            );
            Key key = new Key(row.universityId(), row.recruitmentUnitId(),
                    row.selectionCategory(), result.getSelectionName().strip().toLowerCase(Locale.ROOT));
            GradeComparisonRow current = deduplicated.get(key);
            if (current == null || strongerSource(row, current)) {
                deduplicated.put(key, row);
            }
        }

        BigDecimal low = grade == null ? MIN_GRADE : grade.subtract(HALF_RANGE).max(MIN_GRADE);
        BigDecimal high = grade == null ? MAX_GRADE : grade.add(HALF_RANGE).min(MAX_GRADE);
        List<GradeComparisonRow> rows = deduplicated.values().stream()
                .filter(row -> "all".equals(scope) ||
                        (row.referenceCut().compareTo(low) >= 0 && row.referenceCut().compareTo(high) <= 0))
                .sorted(Comparator.comparing(GradeComparisonRow::absoluteGap, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(GradeComparisonRow::referenceCut)
                        .thenComparing(GradeComparisonRow::universityName)
                        .thenComparing(GradeComparisonRow::recruitmentUnitName)
                        .thenComparing(GradeComparisonRow::selectionName))
                .toList();
        int totalCount = rows.size();

        Map<Long, List<GradeComparisonRow>> groups = rows.stream()
                .collect(Collectors.groupingBy(GradeComparisonRow::universityId,
                        LinkedHashMap::new, Collectors.toList()));
        List<GradeComparisonChart> charts = new ArrayList<>();
        for (List<GradeComparisonRow> group : groups.values()) {
            if (grade == null) break;
            List<GradeComparisonRow> cuts70 = group.stream().filter(r -> r.cut70() != null).toList();
            List<GradeComparisonRow> comparable = cuts70.isEmpty() ? group : cuts70;
            if (comparable.size() < chartMin) continue;
            BigDecimal average = comparable.stream().map(GradeComparisonRow::referenceCut)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(comparable.size()), 2, RoundingMode.HALF_EVEN);
            BigDecimal gap = grade.subtract(average).setScale(2, RoundingMode.HALF_EVEN);
            GradeComparisonRow representative = group.get(0);
            charts.add(new GradeComparisonChart(representative.universityId(),
                    representative.universityName(), average, comparable.size(),
                    cuts70.isEmpty() ? "50% 컷" : "70% 컷",
                    positionLabel(gap), positionTone(gap), gap.abs()));
        }
        charts.sort(Comparator.comparing(GradeComparisonChart::absoluteGap)
                .thenComparing(GradeComparisonChart::averageCut)
                .thenComparing(GradeComparisonChart::universityName));
        int chartCount = charts.size();
        List<GradeComparisonChart> visibleCharts = charts.subList(0, Math.min(16, charts.size()));
        int start = (int) Math.min((long) page * size, (long) totalCount);
        int end = Math.min(totalCount, start + size);
        return new GradeComparisonResponse(grade, selectedYear, years, track, special,
                scope, chartMin, totalCount, chartCount, page, size,
                end < totalCount, rows.subList(start, end), visibleCharts);
    }

    private static List<String> csv(String raw, int max, int length) {
        if (raw == null || raw.isBlank()) return List.of();
        var values = Arrays.stream(raw.split(",", -1)).map(String::strip).distinct().toList();
        if (raw.length() > length || values.size() > max || values.stream().anyMatch(String::isEmpty))
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "검색 조건을 확인해 주세요.");
        return values;
    }

    private static String compactMajor(String text) {
        return SPACES.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static boolean matchesMajor(String name, List<String> terms) {
        String unit = compactMajor(name);
        for (String term : terms) {
            if ("경영학과".equals(term)) {
                if (BUSINESS.matcher(unit).matches()) return true;
                continue;
            }
            // 의예/의학과 also occur inside 수의예, 치의학과, 한의학과 and 스포츠의학과.
            for (int pos = unit.indexOf(term); pos >= 0; pos = unit.indexOf(term, pos + 1)) {
                if (!MEDICINE.contains(term) || pos == 0 || !Character.isLetter(unit.charAt(pos - 1))
                        || unit.startsWith("의과대학", pos - 4)) return true;
            }
        }
        return false;
    }

    private static String regionOf(University university) {
        String region = province(Objects.toString(university.getRegion(), "").strip());
        if (!region.isEmpty()) return region;
        // A street name or a lower-level city (경기도 광주시) is not the province.
        String address = Objects.toString(university.getAddress(), "").strip()
                .replaceFirst("^[\\[(]?\\d{5}[\\])]?\\s*", "");
        if (address.startsWith("전남광주")) {
            String[] parts = address.split("\\s+");
            if (parts.length < 2) return "";
            if (parts[1].endsWith("시") || parts[1].endsWith("군")) return "전남";
            if (parts[1].endsWith("구")) return "광주";
            return "";
        }
        return province(address);
    }

    private static String province(String text) {
        if (text.startsWith("전남광주")) return "";
        if (text.startsWith("충청북")) return "충북";
        if (text.startsWith("충청남")) return "충남";
        if (text.startsWith("전라북")) return "전북";
        if (text.startsWith("전라남")) return "전남";
        if (text.startsWith("경상북")) return "경북";
        if (text.startsWith("경상남")) return "경남";
        return VALID_REGIONS.stream().filter(text::startsWith).findFirst().orElse("");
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

    private static String positionTone(BigDecimal gap) {
        if (gap.abs().compareTo(NEAR) <= 0) return "near";
        return gap.signum() < 0 ? "ahead" : "behind";
    }

    private static String positionLabel(BigDecimal gap) {
        if (gap.abs().compareTo(NEAR) <= 0) return "컷과 비슷";
        return gap.abs().setScale(2).toPlainString() + "등급 " +
                (gap.signum() < 0 ? "앞섬" : "뒤");
    }

    private record Key(Long universityId, Long unitId, String category, String selection) {}

    private static final class RawResult {
        final AdmissionResult result;
        BigDecimal cut50;
        BigDecimal cut70;

        RawResult(AdmissionResult result) {
            this.result = result;
        }
    }
}
