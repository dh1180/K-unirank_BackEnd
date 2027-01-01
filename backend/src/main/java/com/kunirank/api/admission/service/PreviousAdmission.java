package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.AdmissionMetricResponse;
import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.repository.AdmissionResultRepository;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.data.jpa.domain.Specification;

/** Compare a single public result on either side. Unit IDs also bind the campus. */
final class PreviousAdmission {
    private PreviousAdmission() {}

    private static final Pattern SPACES = Pattern.compile("(?U)\\s+");
    private static final Pattern LOOSE_PUNCT = Pattern.compile("[·\\-()]");
    private static final Pattern GUN_PATTERN = Pattern.compile("(가군|나군|다군)");
    private static final Pattern GUN_PREFIX_TRACK = Pattern.compile("^(가군|나군|다군)(.+)$");
    private static final Pattern CAMPUS_GROUP_PATTERN = Pattern.compile("([가-힣]+캠퍼스)");
    private static final Pattern UNDERSCORE_SUBTRACK = Pattern.compile("^(.+?)_([가-힣A-Za-z0-9]+)$");
    private static final Pattern INNER_JEONHYEONG = Pattern.compile("전형(?=[I(\\[])");
    private static final Pattern SOOKMYUNG_GENERIC = Pattern.compile("일반학생\\(정시[가나다]군[^)]*\\)");

    private static final Set<String> JEONGSI_GENERIC_NAMES = Set.of(
            "", "일반", "일반학생", "수능", "수능일반", "수능위주", "일반[일반계열]"
    );

    private static final List<String> CATEGORY_PREFIXES = List.of(
            "학생부위주(교과)", "학생부위주(종합)",
            "학생부교과", "학생부종합",
            "수능위주", "수능",
            "실기/실적위주", "실기/실적", "실기위주", "실기",
            "논술위주", "논술"
    );

    private static final List<String> SUSI_PHASE_PREFIXES = List.of("수시모집-", "수시모집", "수시-", "수시");
    private static final List<String> JEONGSI_PHASE_PREFIXES = List.of("정시모집-", "정시모집", "정시-", "정시", "가군", "나군", "다군");
    private static final List<String> JEONGSI_GUN_SUFFIXES = List.of("가군", "나군", "다군");
    private static final List<String> QUOTA_PREFIXES = List.of("정원외_", "정원외-", "정원내_", "정원내-", "정원내", "정원외");
    private static final List<String> DESCRIPTIVE_SUFFIXES = List.of(
            "(정원외)", "(정원내)", "-수능최저학력기준적용", "-수능최저학력기준미적용"
    );

    static String compact(String value) {
        return value == null ? "" : SPACES.matcher(value).replaceAll("");
    }

    static String normalizeDots(String value) {
        return compact(value)
                .replace('ㆍ', '·')
                .replace('・', '·')
                .replace('•', '·')
                .replace('∙', '·');
    }

    static String normDept(String value) {
        return normalizeDots(value);
    }

    static String looseDept(String value) {
        return LOOSE_PUNCT.matcher(normDept(value).toLowerCase(Locale.ROOT)).replaceAll("");
    }

    static boolean isCollegeUniversityType(String universityType) {
        if (universityType == null || universityType.isBlank()) return false;
        return universityType.contains("전문")
                || universityType.contains("기능")
                || universityType.contains("전공대학");
    }

    static boolean isCollegeResult(AdmissionResult row) {
        if ("PROCOLLEGE".equals(row.getSource().getSourceType())) return true;
        return isCollegeUniversityType(row.getUniversity().getUniversityType());
    }

    static String ilbanAlias(String name) {
        return "일반학생".equals(name) ? "일반" : name;
    }

    static String extractGun(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = GUN_PATTERN.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private static String[] splitGunGroup(String rawGroup) {
        String g = normalizeDots(rawGroup);
        Matcher m = GUN_PREFIX_TRACK.matcher(g);
        if (m.matches()) {
            String rest = m.group(2);
            if (!rest.startsWith("·") && !"야간".equals(rest) && !"주간".equals(rest)) {
                return new String[]{m.group(1), rest};
            }
        }
        return new String[]{g, ""};
    }

    private static String normCategory(String rawCategory) {
        String c = normalizeDots(rawCategory);
        return switch (c) {
            case "학생부교과전형" -> "학생부교과";
            case "학생부종합전형" -> "학생부종합";
            case "실기", "실기/실적", "실기·실적", "실기실적", "실기/실적위주", "실기위주" -> "실기/실적";
            case "수능", "수능위주", "수능전형", "수능·정원내", "수능(정원내)" -> "수능";
            case "논술", "논술위주", "논술전형" -> "논술";
            default -> c;
        };
    }

    private static String normGroup(String phase, String rawGroup, boolean college, String rawSelectionName) {
        String g = ("JEONGSI".equals(phase) && !college)
                ? splitGunGroup(rawGroup)[0]
                : normalizeDots(rawGroup);
        if ("SUSI".equals(phase)) {
            if ("수시".equals(g)) return "";
            if (college || g.contains("수시1차") || g.contains("수시2차")) {
                String round = g.contains("수시1차") ? "수시1차" : (g.contains("수시2차") ? "수시2차" : "");
                if (!round.isEmpty()) {
                    if (g.contains("야간")) return round + "·야간";
                    if (g.contains("주야간확인중")) return g;
                    Matcher cm = CAMPUS_GROUP_PATTERN.matcher(g);
                    return cm.find() ? round + "·" + cm.group(1) : round;
                }
            }
            return g;
        }
        if (college || g.contains("정시모집") || "정시".equals(g)
                || g.startsWith("정시·") || g.startsWith("정시야간") || g.startsWith("정시주간")) {
            String gun = extractGun(g);
            if (gun.isEmpty()) {
                if (g.contains("주야간확인중")) return g;
                if (g.contains("야간")) return "정시·야간";
                if ("정시".equals(g) || "정시모집".equals(g) || "정시·주간".equals(g)
                        || "정시모집·주간".equals(g) || "정시주간".equals(g) || "정시모집주간".equals(g)) {
                    return "정시";
                }
            }
        }
        String gun = extractGun(g);
        if (!gun.isEmpty()) {
            return g.contains("야간") ? gun + "·야간" : gun;
        }
        if (g.isEmpty() && !college) {
            String nameGun = extractGun(rawSelectionName);
            if (!nameGun.isEmpty()) return nameGun;
        }
        return g;
    }

    private static String stripOuterBalancedParens(String s) {
        while (s.length() > 2 && s.charAt(0) == '(' && s.charAt(s.length() - 1) == ')') {
            int depth = 0;
            boolean ok = true;
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == '(') depth++;
                else if (ch == ')') {
                    depth--;
                    if (depth == 0 && i < s.length() - 1) {
                        ok = false;
                        break;
                    }
                }
            }
            if (ok && depth == 0) s = s.substring(1, s.length() - 1);
            else break;
        }
        return s;
    }

    private static String unwrapCategoryPrefix(String n, String prefix) {
        if (prefix == null || prefix.isEmpty() || !n.startsWith(prefix)) return null;
        String rest = n.substring(prefix.length());
        if (rest.isEmpty()) return null;
        if (rest.charAt(0) == '(') {
            int depth = 0;
            int closeIdx = -1;
            for (int i = 0; i < rest.length(); i++) {
                char ch = rest.charAt(i);
                if (ch == '(') depth++;
                else if (ch == ')') {
                    depth--;
                    if (depth == 0) {
                        closeIdx = i;
                        break;
                    }
                }
            }
            if (closeIdx > 1) {
                String inner = rest.substring(1, closeIdx);
                String tail = rest.substring(closeIdx + 1);
                if (tail.isEmpty() || "전형".equals(tail) || tail.startsWith("(")) {
                    return inner + ("전형".equals(tail) ? "" : tail);
                }
            }
        }
        char delim = rest.charAt(0);
        if ((delim == ':' || delim == ']' || delim == '-' || delim == '[') && rest.length() > 1) {
            String stripped = rest.substring(1);
            if (delim == '[' && stripped.endsWith("]")) {
                stripped = stripped.substring(0, stripped.length() - 1);
            }
            return stripped;
        }
        return null;
    }

    private static String stripTrailingJeonhyeong(String n) {
        while (n.endsWith("전형") && n.length() > 2) {
            n = n.substring(0, n.length() - 2);
        }
        return n;
    }

    record Normalized(String category, String name, String group, boolean jeongsiGeneric) {
        boolean comparableTrack(boolean college) {
            if (!name.isEmpty()) return true;
            return college && !category.isEmpty() && !group.isEmpty();
        }
    }

    static Normalized normalize(String phase, String rawCategory, String rawName, String rawGroup, boolean college) {
        String cat = normCategory(rawCategory);
        String nameSrc = rawName;
        if ("JEONGSI".equals(phase) && !college && compact(nameSrc).isEmpty()) {
            String grpName = splitGunGroup(rawGroup)[1];
            if (!grpName.isEmpty()) nameSrc = grpName;
        }

        String n = normalizeDots(nameSrc)
                .replace("Ⅰ", "I")
                .replace("Ⅱ", "II")
                .replace("Ⅲ", "III")
                .replace("Ⅳ", "IV");
        n = stripTrailingJeonhyeong(n);

        boolean changed = true;
        while (changed) {
            changed = false;
            String unwrapped = unwrapCategoryPrefix(n, cat);
            if (unwrapped != null) {
                n = unwrapped;
                changed = true;
            }
            if (!changed) {
                for (String pref : CATEGORY_PREFIXES) {
                    unwrapped = unwrapCategoryPrefix(n, pref);
                    if (unwrapped != null) {
                        n = unwrapped;
                        changed = true;
                        break;
                    }
                }
            }
            if (!changed) {
                String unparen = stripOuterBalancedParens(n);
                if (!unparen.equals(n)) {
                    n = unparen;
                    changed = true;
                }
            }
            if (!changed) {
                String trimmed = stripTrailingJeonhyeong(n);
                if (!trimmed.equals(n)) {
                    n = trimmed;
                    changed = true;
                }
            }
        }

        if (("학생부교과".equals(cat) || "학생부종합".equals(cat))
                && n.startsWith(cat) && n.length() > cat.length()) {
            char next = n.charAt(cat.length());
            if (next != 'I' && next != '1' && next != '2' && next != '3' && next != '(' && next != '[') {
                n = n.substring(cat.length());
            }
        }

        if ("SUSI".equals(phase)) {
            for (String pfx : SUSI_PHASE_PREFIXES) {
                if (n.startsWith(pfx) && n.length() > pfx.length()) {
                    n = n.substring(pfx.length());
                    break;
                }
            }
        } else if ("JEONGSI".equals(phase)) {
            for (String pfx : JEONGSI_PHASE_PREFIXES) {
                if (n.startsWith(pfx) && n.length() > pfx.length()) {
                    n = n.substring(pfx.length());
                    break;
                }
            }
            for (String sfx : JEONGSI_GUN_SUFFIXES) {
                if (n.endsWith(sfx) && n.length() > sfx.length()) {
                    n = n.substring(0, n.length() - sfx.length());
                    break;
                }
            }
            n = stripOuterBalancedParens(n);
        }

        for (String pfx : QUOTA_PREFIXES) {
            if (n.startsWith(pfx) && n.length() > pfx.length()) {
                n = n.substring(pfx.length());
                break;
            }
        }
        for (String sfx : DESCRIPTIVE_SUFFIXES) {
            if (n.endsWith(sfx) && n.length() > sfx.length()) {
                n = n.substring(0, n.length() - sfx.length());
            }
        }

        Matcher us = UNDERSCORE_SUBTRACK.matcher(n);
        if (us.matches()) {
            n = us.group(1) + "(" + us.group(2) + ")";
        }
        if (n.startsWith("고른기회전형[") && n.endsWith("]") && n.length() > 8) {
            n = n.substring(7, n.length() - 1);
        }

        n = INNER_JEONHYEONG.matcher(n).replaceAll("");
        n = n.replace("전형)", ")");
        n = stripTrailingJeonhyeong(n);
        n = stripOuterBalancedParens(n);

        if (college && (cat.isEmpty() || "일반전형".equals(cat)) && "일반".equals(n)) {
            cat = "일반전형";
            n = "";
        }

        String group = normGroup(phase, rawGroup, college, rawName);
        boolean generic = "JEONGSI".equals(phase) && !college && "수능".equals(cat)
                && (JEONGSI_GENERIC_NAMES.contains(n) || SOOKMYUNG_GENERIC.matcher(n).matches());
        return new Normalized(cat, n, group, generic);
    }

    private record ExactKey(int year, Long university, Long unit, String phase,
                            String category, String name, String group) {}

    private record CollegeSpecialKey(int year, Long university, Long unit, String phase,
                                     String name, String group) {}

    private record JeongsiNoGroupKey(int year, Long university, Long unit, String category, String nameAlias) {}

    private record JeongsiGenericKey(int year, Long university, Long unit) {}

    private record JeongsiGenericGroupKey(int year, Long university, Long unit, String group) {}

    record Context(
            Map<Long, Long> priorPairs,
            Set<Long> uniqueExact,
            Set<Long> uniqueCollegeSpecial,
            Set<Long> uniqueIlban,
            Set<Long> uniqueJeongsiNoGroup,
            Set<Long> uniqueJeongsiGeneric,
            Set<Long> uniqueJeongsiGenericWithGroup,
            Set<Long> collegeResultIds
    ) {
        static Context empty() {
            return new Context(Map.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of());
        }
    }

    private record RowMeta(AdmissionResult row, boolean college, Normalized norm) {}

    static Context pairs(AdmissionResultRepository repository, List<AdmissionResult> page) {
        Set<Long> units = new HashSet<>();
        Set<Integer> years = new HashSet<>();
        for (var row : page) {
            if (row.getAdmissionYear() <= 2025) continue;
            units.add(row.getUnit().getId());
            years.add(row.getAdmissionYear());
            years.add(row.getAdmissionYear() - 1);
        }
        if (units.isEmpty()) return Context.empty();

        // Check uniqueness outside page boundaries and outside the text filter.
        Specification<AdmissionResult> candidates = AdmissionResultPolicy.visible()
                .and(AdmissionResultPolicy.hasPublicMetric())
                .and((root, query, cb) -> cb.and(root.get("unit").get("id").in(units),
                        root.get("admissionYear").in(years)));
        List<RowMeta> all = repository.findAll(candidates).stream()
                .map(r -> {
                    boolean col = isCollegeResult(r);
                    return new RowMeta(r, col, normalize(r.getPhase(), r.getSelectionCategory(),
                            r.getSelectionName(), r.getRecruitmentGroup(), col));
                })
                .toList();

        Map<ExactKey, List<RowMeta>> byExact = new HashMap<>();
        Map<CollegeSpecialKey, List<RowMeta>> byColSpecial = new HashMap<>();
        Map<ExactKey, List<RowMeta>> byIlban = new HashMap<>();
        Map<JeongsiNoGroupKey, List<RowMeta>> byJeongsiNoGrp = new HashMap<>();
        Map<JeongsiGenericKey, List<RowMeta>> byJeongsiGen = new HashMap<>();
        Map<JeongsiGenericGroupKey, List<RowMeta>> byJeongsiGenGrp = new HashMap<>();

        for (RowMeta m : all) {
            int y = m.row.getAdmissionYear();
            Long uId = m.row.getUniversity().getId();
            Long unitId = m.row.getUnit().getId();
            String ph = m.row.getPhase();
            Normalized n = m.norm;
            byExact.computeIfAbsent(new ExactKey(y, uId, unitId, ph, n.category(), n.name(), n.group()),
                    k -> new ArrayList<>()).add(m);
            if (m.college && !n.name().isEmpty() && (n.category().isEmpty() || "특별전형".equals(n.category()))) {
                byColSpecial.computeIfAbsent(new CollegeSpecialKey(y, uId, unitId, ph, n.name(), n.group()),
                        k -> new ArrayList<>()).add(m);
            }
            byIlban.computeIfAbsent(new ExactKey(y, uId, unitId, ph, n.category(), ilbanAlias(n.name()), n.group()),
                    k -> new ArrayList<>()).add(m);
            if ("JEONGSI".equals(ph) && !m.college) {
                byJeongsiNoGrp.computeIfAbsent(new JeongsiNoGroupKey(y, uId, unitId, n.category(), ilbanAlias(n.name())),
                        k -> new ArrayList<>()).add(m);
                if (n.jeongsiGeneric()) {
                    byJeongsiGen.computeIfAbsent(new JeongsiGenericKey(y, uId, unitId),
                            k -> new ArrayList<>()).add(m);
                    if (!n.group().isEmpty()) {
                        byJeongsiGenGrp.computeIfAbsent(new JeongsiGenericGroupKey(y, uId, unitId, n.group()),
                                k -> new ArrayList<>()).add(m);
                    }
                }
            }
        }

        Map<Long, Long> priorPairs = new HashMap<>();
        Set<Long> uniqueExact = new HashSet<>();
        Set<Long> uniqueColSpecial = new HashSet<>();
        Set<Long> uniqueIlban = new HashSet<>();
        Set<Long> uniqueJeongsiNoGrp = new HashSet<>();
        Set<Long> uniqueJeongsiGen = new HashSet<>();
        Set<Long> uniqueJeongsiGenGrp = new HashSet<>();
        Set<Long> collegeIds = new HashSet<>();

        for (var row : page) {
            int year = row.getAdmissionYear();
            if (year <= 2025) continue;
            boolean col = isCollegeResult(row);
            if (col) collegeIds.add(row.getId());
            Normalized n = normalize(row.getPhase(), row.getSelectionCategory(),
                    row.getSelectionName(), row.getRecruitmentGroup(), col);
            if (!n.comparableTrack(col)) continue;

            Long uId = row.getUniversity().getId();
            Long unitId = row.getUnit().getId();
            String ph = row.getPhase();

            ExactKey ek = new ExactKey(year, uId, unitId, ph, n.category(), n.name(), n.group());
            boolean isUniqExact = isSingle(byExact.get(ek), row.getId());
            if (isUniqExact) uniqueExact.add(row.getId());

            boolean isUniqColSpecial = false;
            if (col && !n.name().isEmpty() && (n.category().isEmpty() || "특별전형".equals(n.category()))) {
                CollegeSpecialKey ck = new CollegeSpecialKey(year, uId, unitId, ph, n.name(), n.group());
                isUniqColSpecial = isSingle(byColSpecial.get(ck), row.getId());
                if (isUniqColSpecial) uniqueColSpecial.add(row.getId());
            }

            ExactKey ik = new ExactKey(year, uId, unitId, ph, n.category(), ilbanAlias(n.name()), n.group());
            boolean isUniqIlban = isSingle(byIlban.get(ik), row.getId());
            if (isUniqIlban) uniqueIlban.add(row.getId());

            boolean isUniqJNoGrp = false;
            boolean isUniqJGen = false;
            boolean isUniqJGenGrp = false;
            if ("JEONGSI".equals(ph) && !col) {
                JeongsiNoGroupKey jk = new JeongsiNoGroupKey(year, uId, unitId, n.category(), ilbanAlias(n.name()));
                isUniqJNoGrp = isSingle(byJeongsiNoGrp.get(jk), row.getId());
                if (isUniqJNoGrp) uniqueJeongsiNoGrp.add(row.getId());
                if (n.jeongsiGeneric()) {
                    isUniqJGen = isSingle(byJeongsiGen.get(new JeongsiGenericKey(year, uId, unitId)), row.getId());
                    if (isUniqJGen) uniqueJeongsiGen.add(row.getId());
                    if (!n.group().isEmpty()) {
                        isUniqJGenGrp = isSingle(byJeongsiGenGrp.get(new JeongsiGenericGroupKey(year, uId, unitId, n.group())), row.getId());
                        if (isUniqJGenGrp) uniqueJeongsiGenGrp.add(row.getId());
                    }
                }
            }

            // Resolve in-PostgreSQL prior year pair with the exact same tiered strictness.
            RowMeta matched = null;
            if (isUniqExact) {
                var p = byExact.getOrDefault(new ExactKey(year - 1, uId, unitId, ph, n.category(), n.name(), n.group()), List.of());
                if (p.size() == 1 && p.getFirst().college == col) matched = p.getFirst();
            }
            if (matched == null && isUniqColSpecial) {
                var p = byColSpecial.getOrDefault(new CollegeSpecialKey(year - 1, uId, unitId, ph, n.name(), n.group()), List.of());
                if (p.size() == 1 && p.getFirst().college) matched = p.getFirst();
            }
            if (matched == null && isUniqIlban && ("일반".equals(n.name()) || "일반학생".equals(n.name()))) {
                var p = byIlban.getOrDefault(new ExactKey(year - 1, uId, unitId, ph, n.category(), "일반", n.group()), List.of());
                if (p.size() == 1 && p.getFirst().college == col) matched = p.getFirst();
            }
            if (matched == null && "JEONGSI".equals(ph) && !col) {
                if (isUniqJNoGrp) {
                    var p = byJeongsiNoGrp.getOrDefault(new JeongsiNoGroupKey(year - 1, uId, unitId, n.category(), ilbanAlias(n.name())), List.of());
                    if (p.size() == 1 && !p.getFirst().college && groupsCompatible(n.group(), p.getFirst().norm.group())) {
                        matched = p.getFirst();
                    }
                }
                if (matched == null && n.jeongsiGeneric()) {
                    var allPriorGen = byJeongsiGen.getOrDefault(new JeongsiGenericKey(year - 1, uId, unitId), List.of());
                    if (isUniqJGenGrp && !n.group().isEmpty()) {
                        var compat = allPriorGen.stream()
                                .filter(c -> groupsCompatible(n.group(), c.norm.group()))
                                .toList();
                        if (compat.size() == 1) matched = compat.getFirst();
                    }
                    if (matched == null && isUniqJGen && allPriorGen.size() == 1
                            && groupsCompatible(n.group(), allPriorGen.getFirst().norm.group())) {
                        matched = allPriorGen.getFirst();
                    }
                }
            }
            if (matched != null) {
                priorPairs.put(row.getId(), matched.row.getId());
            }
        }
        return new Context(priorPairs, uniqueExact, uniqueColSpecial, uniqueIlban,
                uniqueJeongsiNoGrp, uniqueJeongsiGen, uniqueJeongsiGenGrp, collegeIds);
    }

    private static boolean isSingle(List<RowMeta> list, Long id) {
        return list != null && list.size() == 1 && list.getFirst().row.getId().equals(id);
    }

    static boolean groupsCompatible(String currentGroup, String priorGroup) {
        if (currentGroup.isEmpty() || priorGroup.isEmpty()) return true;
        return currentGroup.equals(priorGroup);
    }

    static String canonicalMetricCode(String code, String unit) {
        if ("등급".equals(unit)) {
            return switch (code) {
                case "GUIDE_AVERAGE" -> "COLLEGE_STUDENT_GUIDE_AVERAGE";
                case "GUIDE_LOW" -> "COLLEGE_STUDENT_GUIDE_MINIMUM";
                case "GUIDE_CSAT_AVG" -> "COLLEGE_CSAT_GRADE_GUIDE_AVERAGE";
                case "GUIDE_CSAT_LOW" -> "COLLEGE_CSAT_GRADE_GUIDE_MINIMUM";
                default -> code;
            };
        }
        return code;
    }

    static List<AdmissionMetricResponse> compare(List<AdmissionMetricResponse> current,
                                                 List<AdmissionMetricResponse> prior) {
        if (prior.isEmpty()) return current;
        return current.stream().map(m -> {
            // Converted scores may have different maxima or weighting across years.
            if (!("등급".equals(m.unit()) || "백분위".equals(m.unit())) ||
                    m.code().contains("STDDEV") || m.code().contains("CONVERTED")) return m;
            Optional<AdmissionMetricResponse> exact = prior.stream()
                    .filter(p -> m.code().equals(p.code()) && m.unit().equals(p.unit()))
                    .findFirst();
            if (exact.isPresent()) {
                return new AdmissionMetricResponse(m.code(), m.unit(), m.value(), exact.get().value());
            }
            String canon = canonicalMetricCode(m.code(), m.unit());
            List<AdmissionMetricResponse> equiv = prior.stream()
                    .filter(p -> m.unit().equals(p.unit()) && canon.equals(canonicalMetricCode(p.code(), p.unit())))
                    .toList();
            if (equiv.size() == 1) {
                return new AdmissionMetricResponse(m.code(), m.unit(), m.value(), equiv.getFirst().value());
            }
            return m;
        }).toList();
    }
}
