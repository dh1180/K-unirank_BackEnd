package com.kunirank.api.admission.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.admission.dto.*;
import com.kunirank.api.admission.entity.RecruitmentUnit;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** An immutable, separately built historical database. PostgreSQL always wins after import. */
@Component
final class AdmissionArchive2025 {
    private final JdbcTemplate live;
    private final HikariDataSource pool;
    private final JdbcTemplate archive;
    private final Path file;
    private final Map<Long, String> archiveNames = new HashMap<>();
    private final Set<Long> mixedCampusSchools = new HashSet<>();
    private final Set<Dept> multiCampusDepts = new HashSet<>();
    private final Map<Dept, String> uniqueLooseDepts = new HashMap<>();
    private final Map<Dept, String> uniqueStemDepts = new HashMap<>();
    private final Map<Dept, String> uniqueSubmajorDepts = new HashMap<>();
    private final Map<Dept, String> uniqueMultiParentDepts = new HashMap<>();
    private final Map<Dept, String> uniqueBroadStemDepts = new HashMap<>();
    private final ObjectMapper json = new ObjectMapper();

    AdmissionArchive2025(JdbcTemplate live) throws IOException {
        this.live = live;
        file = Files.createTempFile("admissions-", ".mv.db");
        file.toFile().deleteOnExit();
        try (var in = new ClassPathResource("scores25.mv.db").getInputStream()) {
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
        }
        String path = file.toAbsolutePath().toString();
        pool = new HikariDataSource();
        pool.setJdbcUrl("jdbc:h2:file:" + path.substring(0, path.length() - ".mv.db".length())
                + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r;CACHE_SIZE=4096;DB_CLOSE_ON_EXIT=FALSE");
        pool.setUsername("sa");
        pool.setPassword("");
        pool.setPoolName("public-2025");
        pool.setReadOnly(true);
        pool.setMinimumIdle(0);
        pool.setMaximumPoolSize(2);
        archive = new JdbcTemplate(pool);

        Map<Long, Set<String>> schoolCampuses = new HashMap<>();
        Map<Dept, Set<String>> deptCampuses = new HashMap<>();
        List<ArchiveDeptMeta> distinctDepts = new ArrayList<>();
        archive.query("select distinct school_id, school, dept, campus from results", rs -> {
            long sid = rs.getLong(1);
            String sch = rs.getString(2);
            String dept = rs.getString(3);
            String camp = rs.getString(4);
            archiveNames.put(sid, sch);
            schoolCampuses.computeIfAbsent(sid, k -> new HashSet<>()).add(camp);
            String normD = PreviousAdmission.normDept(dept);
            deptCampuses.computeIfAbsent(new Dept(sid, normD), k -> new HashSet<>()).add(camp);
            distinctDepts.add(new ArchiveDeptMeta(sid, dept, normD, camp));
        });
        schoolCampuses.forEach((sid, cs) -> {
            if (cs.contains("") && cs.size() > 1) mixedCampusSchools.add(sid);
        });
        deptCampuses.forEach((d, cs) -> {
            if (cs.size() > 1) multiCampusDepts.add(d);
        });

        Map<Dept, Set<String>> looseToNorm = new HashMap<>();
        Map<Dept, Set<String>> stemToNorm = new HashMap<>();
        Map<Dept, Set<String>> subToNorm = new HashMap<>();
        Map<Dept, Set<String>> multiToNorm = new HashMap<>();
        Map<Dept, Set<String>> broadToNorm = new HashMap<>();
        for (ArchiveDeptMeta m : distinctDepts) {
            if (mixedCampusSchools.contains(m.schoolId()) && !m.campus().isEmpty()) continue;
            looseToNorm.computeIfAbsent(new Dept(m.schoolId(), PreviousAdmission.looseDept(m.rawDept())),
                    k -> new HashSet<>()).add(m.normDept());
            stemToNorm.computeIfAbsent(new Dept(m.schoolId(), PreviousAdmission.stemDept(m.rawDept())),
                    k -> new HashSet<>()).add(m.normDept());
            subToNorm.computeIfAbsent(new Dept(m.schoolId(), PreviousAdmission.submajorStem(m.rawDept())),
                    k -> new HashSet<>()).add(m.normDept());
            multiToNorm.computeIfAbsent(new Dept(m.schoolId(), PreviousAdmission.multiSubmajorParent(m.rawDept())),
                    k -> new HashSet<>()).add(m.normDept());
            String bs = PreviousAdmission.broadStem(m.rawDept());
            if (!bs.isEmpty()) {
                broadToNorm.computeIfAbsent(new Dept(m.schoolId(), bs),
                        k -> new HashSet<>()).add(m.normDept());
            }
        }
        looseToNorm.forEach((d, ns) -> {
            if (ns.size() == 1) uniqueLooseDepts.put(d, ns.iterator().next());
        });
        stemToNorm.forEach((d, ns) -> {
            if (ns.size() == 1) uniqueStemDepts.put(d, ns.iterator().next());
        });
        subToNorm.forEach((d, ns) -> {
            if (ns.size() == 1) uniqueSubmajorDepts.put(d, ns.iterator().next());
        });
        multiToNorm.forEach((d, ns) -> {
            if (ns.size() == 1) uniqueMultiParentDepts.put(d, ns.iterator().next());
        });
        broadToNorm.forEach((d, ns) -> {
            if (ns.size() == 1) uniqueBroadStemDepts.put(d, ns.iterator().next());
        });
    }

    private record ArchiveDeptMeta(long schoolId, String rawDept, String normDept, String campus) {}

    @PreDestroy void close() throws IOException {
        pool.close();
        Files.deleteIfExists(file);
    }

    boolean available() {
        return Boolean.FALSE.equals(live.queryForObject(
                "select exists(select 1 from admission_results where admission_year=2025)", Boolean.class));
    }

    static boolean virtual(long id) { return id > 2025000000L && id < 2025100000L; }

    private record Dept(long school, String name) {}

    private static String clean(String s) { return PreviousAdmission.compact(s); }

    private record UnitEntry(long unitId, String collegeName, boolean has2026) {}

    private record UnitInventory(
            Map<Dept, Long> exact,
            Map<Dept, Long> loose,
            Map<Dept, Long> stem,
            Map<Dept, Long> submajor,
            Map<Dept, Long> multiParent,
            Map<Dept, Long> broadStem
    ) {}

    // Resolve ambiguous units as historical-only. Allow duplicate active names only when all share
    // the exact same college_name and exactly one unit_id actually has 2026 public-metric results.
    private UnitInventory inventoryForCompare(Set<Long> schools) {
        if (schools.isEmpty()) {
            return new UnitInventory(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }
        Map<Dept, List<UnitEntry>> byExact = new HashMap<>();
        Map<Dept, List<UnitEntry>> byLoose = new HashMap<>();
        Map<Dept, List<UnitEntry>> byStem = new HashMap<>();
        Map<Dept, List<UnitEntry>> bySub = new HashMap<>();
        Map<Dept, List<UnitEntry>> byMulti = new HashMap<>();
        Map<Dept, List<UnitEntry>> byBroad = new HashMap<>();
        live.query("""
                select ru.university_id, ru.name, coalesce(ru.college_name, ''), ru.recruitment_unit_id,
                       exists(select 1 from admission_results ar
                              join admission_metrics m on m.result_id = ar.result_id
                              where ar.recruitment_unit_id = ru.recruitment_unit_id
                                and ar.admission_year = 2026
                                and m.metric_code not in ('ADMISSION_FINAL_RANK', 'ADMISSION_RESERVE_RANK')
                                and upper(m.metric_code) not like '%REFERENCE_MEAN%')
                from recruitment_units ru
                where ru.is_active and ru.university_id in (""" + marks(schools.size()) + ")", rs -> {
            long sid = rs.getLong(1);
            String rawName = rs.getString(2);
            String colName = clean(rs.getString(3));
            long uid = rs.getLong(4);
            boolean has26 = rs.getBoolean(5);
            UnitEntry entry = new UnitEntry(uid, colName, has26);
            byExact.computeIfAbsent(new Dept(sid, PreviousAdmission.normDept(rawName)), k -> new ArrayList<>()).add(entry);
            byLoose.computeIfAbsent(new Dept(sid, PreviousAdmission.looseDept(rawName)), k -> new ArrayList<>()).add(entry);
            byStem.computeIfAbsent(new Dept(sid, PreviousAdmission.stemDept(rawName)), k -> new ArrayList<>()).add(entry);
            bySub.computeIfAbsent(new Dept(sid, PreviousAdmission.submajorStem(rawName)), k -> new ArrayList<>()).add(entry);
            byMulti.computeIfAbsent(new Dept(sid, PreviousAdmission.multiSubmajorParent(rawName)), k -> new ArrayList<>()).add(entry);
            String bs = PreviousAdmission.broadStem(rawName);
            if (!bs.isEmpty()) {
                byBroad.computeIfAbsent(new Dept(sid, bs), k -> new ArrayList<>()).add(entry);
            }
        }, schools.toArray());

        Map<Dept, Long> exact = new HashMap<>();
        byExact.forEach((k, list) -> exact.put(k, resolveUniqueUnit(list)));

        return new UnitInventory(exact, uniquePositive(byLoose), uniquePositive(byStem),
                uniquePositive(bySub), uniquePositive(byMulti), uniquePositive(byBroad));
    }

    private static Map<Dept, Long> uniquePositive(Map<Dept, List<UnitEntry>> grouped) {
        Map<Dept, Long> out = new HashMap<>();
        grouped.forEach((k, list) -> {
            long resolved = resolveUniqueUnit(list);
            if (resolved > 0) out.put(k, resolved);
        });
        return out;
    }

    private static long resolveUniqueUnit(List<UnitEntry> list) {
        if (list.size() == 1) return list.getFirst().unitId();
        Set<String> colleges = list.stream().map(UnitEntry::collegeName).collect(Collectors.toSet());
        if (colleges.size() != 1) return -1L;
        List<UnitEntry> used = list.stream().filter(UnitEntry::has2026).toList();
        return used.size() == 1 ? used.getFirst().unitId() : -1L;
    }

    private static String marks(int n) { return String.join(",", Collections.nCopies(n, "?")); }

    private Map<Long, String> schools() {
        var map = new HashMap<Long, String>();
        live.query("select university_id,name from universities where is_active", rs -> {
            if (rs.getString(2).equals(archiveNames.get(rs.getLong(1)))) map.put(rs.getLong(1), rs.getString(2));
        });
        return map;
    }

    private List<AdmissionMetricResponse> scores(ResultSet rs) throws SQLException {
        try {
            var values = json.readValue(rs.getString("scores"), new TypeReference<Map<String, BigDecimal>>() {});
            var labels = json.readValue(rs.getString("units"), new TypeReference<Map<String, String>>() {});
            return values.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .map(e -> new AdmissionMetricResponse(e.getKey(), labels.get(e.getKey()), e.getValue())).toList();
        } catch (IOException e) { throw new SQLException("Invalid 2025 data", e); }
    }

    private AdmissionResultResponse read(ResultSet rs, int index) throws SQLException {
        String campus = rs.getString("campus");
        String dept = rs.getString("dept") + (campus.isBlank() ? "" : " (" + campus + ")");
        return new AdmissionResultResponse(rs.getLong("rid"), 2025, rs.getLong("school_id"), rs.getString("school"),
                rs.getLong("unit_id"), dept, rs.getString("phase"), rs.getString("category"),
                rs.getString("selection"), rs.getString("grp"), rs.getString("origin"), rs.getString("url"),
                rs.getObject("quota", Integer.class), rs.getBigDecimal("ratio"), rs.getObject("applicants", Integer.class),
                null, null, scores(rs), null, null, null, false);
    }

    private record ArchiveCandidate(
            long schoolId, String school, String rawDept, String normDept,
            String campus, String phase, boolean college, PreviousAdmission.Normalized norm,
            String softAlias, String looseTrack, List<AdmissionMetricResponse> metrics
    ) {}

    private List<ArchiveCandidate> readCandidates(ResultSet rs) throws SQLException {
        long sid = rs.getLong("school_id");
        String sch = rs.getString("school");
        String rawDept = rs.getString("dept");
        String normD = PreviousAdmission.normDept(rawDept);
        String campus = rs.getString("campus");
        String phase = rs.getString("phase");
        String cat = rs.getString("category");
        String sel = rs.getString("selection");
        String grp = rs.getString("grp");
        boolean col = rs.getBoolean("college") || "PROCOLLEGE".equals(rs.getString("origin"));
        String effectiveGrp = (multiCampusDepts.contains(new Dept(sid, normD)) && !campus.isBlank())
                ? (grp + "·" + campus + "캠퍼스")
                : grp;
        List<AdmissionMetricResponse> metricList = scores(rs);

        String[] parts = (sel != null && sel.contains(" / ") && !sel.contains("%"))
                ? sel.split("\\s+/\\s+")
                : new String[]{sel};
        List<ArchiveCandidate> out = new ArrayList<>(parts.length);
        for (String part : parts) {
            PreviousAdmission.Normalized norm = PreviousAdmission.normalize(phase, cat, part, effectiveGrp, col);
            String sa = PreviousAdmission.softTrackAlias(norm.category(), norm.name(), phase, col);
            String lt = PreviousAdmission.canonTrackLoose(norm.category(), norm.name(), phase, col);
            out.add(new ArchiveCandidate(sid, sch, rawDept, normD, campus, phase, col, norm, sa, lt, metricList));
        }
        return out;
    }

    AdmissionPageResponse append(AdmissionPageResponse base, Long school, Long unit, RecruitmentUnit current,
                                 String query, String kind, String phase, String track) {
        if (base.selectedYear() != null && base.selectedYear() != 2025 || !available()) return base;
        var active = schools();
        if (active.isEmpty()) return base;
        var params = new ArrayList<Object>();
        StringBuilder where = new StringBuilder(" where ");
        if (school != null) {
            if (!active.containsKey(school)) return base;
            where.append("school_id=? and school=?");
            params.add(school); params.add(active.get(school));
        } else {
            where.append("school_id in (").append(marks(active.size())).append(")");
            params.addAll(active.keySet());
        }
        if (unit != null) {
            if (virtual(unit)) {
                where.append(" and unit_id=?"); params.add(unit);
            } else {
                if (current == null || school == null) return base;
                String normName = PreviousAdmission.normDept(current.getName());
                if (!unit.equals(inventoryForCompare(Set.of(school)).exact().get(new Dept(school, normName)))) return base;
                String rawKey = clean(current.getName());
                where.append(" and dept_key=?"); params.add(rawKey);
                if (mixedCampusSchools.contains(school) || multiCampusDepts.contains(new Dept(school, normName))) {
                    where.append(" and campus=''");
                }
            }
        }
        if ("college".equals(kind)) where.append(" and college");
        if ("four".equals(kind)) where.append(" and not college");
        String filter = switch (track == null ? "" : track) {
            case "student" -> "교과";
            case "holistic" -> "종합";
            case "essay" -> "논술";
            case "csat" -> "수능";
            case "practical" -> "실기";
            default -> "";
        };
        if (!filter.isEmpty()) {
            where.append(" and (locate(?, category)>0 or locate(?, selection)>0)");
            params.add(filter); params.add(filter);
            if (phase == null || phase.isBlank()) {
                if (!filter.equals("실기")) phase = filter.equals("수능") ? "JEONGSI" : "SUSI";
            }
        }
        if ("SUSI".equals(phase) || "JEONGSI".equals(phase)) {
            where.append(" and phase=?"); params.add(phase);
        }
        if (query != null && !query.isBlank()) {
            for (String word : new LinkedHashSet<>(Arrays.asList(query.strip().toLowerCase(Locale.ROOT).split("(?U)\\s+")))) {
                where.append(" and locate(?,terms)>0"); params.add(word);
            }
        }
        long count = archive.queryForObject("select count(*) from results" + where, Long.class, params.toArray());
        if (count == 0) return base;
        long total = base.totalCount() + count;
        int pages = (int) ((total + base.size() - 1) / base.size());
        var items = new ArrayList<>(base.items());
        if (items.size() < base.size() && base.page() < pages) {
            params.add(base.size() - items.size());
            params.add(Math.max(0L, (long) base.page() * base.size() - base.totalCount()));
            var rows = archive.query("select * from results" + where +
                    " order by school,phase,category,selection,dept,rid limit ? offset ?", this::read, params.toArray());
            var ids = inventoryForCompare(rows.stream().map(AdmissionResultResponse::universityId).collect(Collectors.toSet())).exact();
            for (var r : rows) {
                var id = ids.get(new Dept(r.universityId(), PreviousAdmission.normDept(r.recruitmentUnitName())));
                items.add(id != null && id > 0 ? r.withUnitId(id) : r);
            }
        }
        return new AdmissionPageResponse(base.selectedYear(), items, base.page(), base.size(), total, pages, base.page() + 1 < pages);
    }

    private record ExactKey(long school, String university, String dept, String phase,
                            String category, String name, String group) {}

    private record ColSpecialKey(long school, String university, String dept, String phase,
                                 String name, String group) {}

    private record ColJeongsiIlbanKey(long school, String university, String dept, String group) {}

    private record JeongsiNoGroupKey(long school, String university, String dept, String category, String nameAlias) {}

    private record JeongsiGenericKey(long school, String university, String dept) {}

    private static List<ArchiveCandidate> filterCampus(
            List<ArchiveCandidate> cands, boolean isMultiCampusDept, String camp26Tag) {
        if (isMultiCampusDept || camp26Tag.isEmpty()) return cands;
        return cands.stream()
                .filter(c -> PreviousAdmission.campusMatches(camp26Tag, c.campus()))
                .toList();
    }

    List<AdmissionResultResponse> compare(List<AdmissionResultResponse> page, PreviousAdmission.Context ctx) {
        if (page.isEmpty() || !available()) return page;
        Set<Long> schoolIds = page.stream()
                .filter(r -> r.admissionYear() == 2026 && archiveNames.containsKey(r.universityId())
                        && archiveNames.get(r.universityId()).equals(r.universityName()))
                .map(AdmissionResultResponse::universityId)
                .collect(Collectors.toSet());
        if (schoolIds.isEmpty()) return page;

        UnitInventory inv = inventoryForCompare(schoolIds);
        List<ArchiveCandidate> candidates = new ArrayList<>();
        archive.query(
                "select * from results where school_id in (" + marks(schoolIds.size()) + ")",
                rs -> { candidates.addAll(readCandidates(rs)); },
                schoolIds.toArray()
        );

        Map<ExactKey, List<ArchiveCandidate>> byExact = new HashMap<>();
        Map<ColSpecialKey, List<ArchiveCandidate>> byColSpecial = new HashMap<>();
        Map<ExactKey, List<ArchiveCandidate>> bySoftAlias = new HashMap<>();
        Map<ExactKey, List<ArchiveCandidate>> byLooseTrack = new HashMap<>();
        Map<ColJeongsiIlbanKey, List<ArchiveCandidate>> byColJeongsiIlban = new HashMap<>();
        Map<JeongsiNoGroupKey, List<ArchiveCandidate>> byJeongsiNoGrp = new HashMap<>();
        Map<JeongsiNoGroupKey, List<ArchiveCandidate>> byJeongsiNoGrpLoose = new HashMap<>();
        Map<JeongsiGenericKey, List<ArchiveCandidate>> byJeongsiGen = new HashMap<>();
        Set<Dept> archiveDepts = new HashSet<>();

        for (ArchiveCandidate c : candidates) {
            // Never match branch-campus 2025 rows against unlabeled 2026 rows for mixed empty+branch schools (e.g. Kangwon).
            if (mixedCampusSchools.contains(c.schoolId()) && !c.campus().isEmpty()) continue;
            archiveDepts.add(new Dept(c.schoolId(), c.normDept()));
            PreviousAdmission.Normalized n = c.norm();
            byExact.computeIfAbsent(new ExactKey(c.schoolId(), c.school(), c.normDept(), c.phase(),
                    n.category(), n.name(), n.group()), k -> new ArrayList<>()).add(c);
            if (c.college() && !n.name().isEmpty() && (n.category().isEmpty() || "특별전형".equals(n.category()))) {
                byColSpecial.computeIfAbsent(new ColSpecialKey(c.schoolId(), c.school(), c.normDept(), c.phase(),
                        n.name(), n.group()), k -> new ArrayList<>()).add(c);
            }
            bySoftAlias.computeIfAbsent(new ExactKey(c.schoolId(), c.school(), c.normDept(), c.phase(),
                    n.category(), c.softAlias(), n.group()), k -> new ArrayList<>()).add(c);
            if (!c.looseTrack().isEmpty()) {
                byLooseTrack.computeIfAbsent(new ExactKey(c.schoolId(), c.school(), c.normDept(), c.phase(),
                        n.category(), c.looseTrack(), n.group()), k -> new ArrayList<>()).add(c);
            }
            if ("JEONGSI".equals(c.phase()) && c.college() && "일반전형".equals(n.category()) && n.name().isEmpty()) {
                byColJeongsiIlban.computeIfAbsent(new ColJeongsiIlbanKey(c.schoolId(), c.school(), c.normDept(), n.group()),
                        k -> new ArrayList<>()).add(c);
            }
            if ("JEONGSI".equals(c.phase()) && !c.college()) {
                byJeongsiNoGrp.computeIfAbsent(new JeongsiNoGroupKey(c.schoolId(), c.school(), c.normDept(),
                        n.category(), c.softAlias()), k -> new ArrayList<>()).add(c);
                if (!c.looseTrack().isEmpty()) {
                    byJeongsiNoGrpLoose.computeIfAbsent(new JeongsiNoGroupKey(c.schoolId(), c.school(), c.normDept(),
                            n.category(), c.looseTrack()), k -> new ArrayList<>()).add(c);
                }
                if (n.jeongsiGeneric()) {
                    byJeongsiGen.computeIfAbsent(new JeongsiGenericKey(c.schoolId(), c.school(), c.normDept()),
                            k -> new ArrayList<>()).add(c);
                }
            }
        }

        return page.stream().map(r -> {
            if (r.admissionYear() != 2026) return r;
            long sid = r.universityId();
            String sch = r.universityName();
            if (!sch.equals(archiveNames.get(sid))) return r;

            String normD = PreviousAdmission.normDept(r.recruitmentUnitName());
            Long resolvedUnit = inv.exact().get(new Dept(sid, normD));
            if (!r.recruitmentUnitId().equals(resolvedUnit)) return r;

            // Tiered 1:1 department fallback when exact normalized dept has no 2025 rows.
            String targetDept = normD;
            if (!archiveDepts.contains(new Dept(sid, normD))) {
                String looseD = PreviousAdmission.looseDept(r.recruitmentUnitName());
                String stemD = PreviousAdmission.stemDept(r.recruitmentUnitName());
                String subD = PreviousAdmission.submajorStem(r.recruitmentUnitName());
                String multiD = PreviousAdmission.multiSubmajorParent(r.recruitmentUnitName());
                String broadD = PreviousAdmission.broadStem(r.recruitmentUnitName());
                String mappedLoose = uniqueLooseDepts.get(new Dept(sid, looseD));
                String mappedStem = uniqueStemDepts.get(new Dept(sid, stemD));
                String mappedSub = uniqueSubmajorDepts.get(new Dept(sid, subD));
                String mappedMulti = uniqueMultiParentDepts.get(new Dept(sid, multiD));
                String mappedBroad = broadD.isEmpty() ? null : uniqueBroadStemDepts.get(new Dept(sid, broadD));
                if (mappedLoose != null && r.recruitmentUnitId().equals(inv.loose().get(new Dept(sid, looseD)))) {
                    targetDept = mappedLoose;
                } else if (mappedStem != null && r.recruitmentUnitId().equals(inv.stem().get(new Dept(sid, stemD)))) {
                    targetDept = mappedStem;
                } else if (mappedSub != null && r.recruitmentUnitId().equals(inv.submajor().get(new Dept(sid, subD)))) {
                    targetDept = mappedSub;
                } else if (mappedMulti != null && r.recruitmentUnitId().equals(inv.multiParent().get(new Dept(sid, multiD)))) {
                    targetDept = mappedMulti;
                } else if (mappedBroad != null && r.recruitmentUnitId().equals(inv.broadStem().get(new Dept(sid, broadD)))) {
                    targetDept = mappedBroad;
                } else {
                    return r;
                }
            }

            boolean college = ctx.collegeResultIds().contains(r.id())
                    || r.metrics().stream().anyMatch(m -> m.code().startsWith("COLLEGE_")
                            || m.code().startsWith("GUIDE_")
                            || m.code().startsWith("FINAL_"));
            PreviousAdmission.Normalized n = PreviousAdmission.normalize(
                    r.phase(), r.selectionCategory(), r.selectionName(), r.recruitmentGroup(), college);
            if (!n.comparableTrack(college)) return r;

            boolean isMulti = multiCampusDepts.contains(new Dept(sid, targetDept));
            String[] grpParts = PreviousAdmission.splitGroupCampus(n.group());
            String baseGrp = grpParts[0];
            String camp26Tag = grpParts[1];
            String lookupGrp = (isMulti || camp26Tag.isEmpty()) ? n.group() : baseGrp;
            String sa = PreviousAdmission.softTrackAlias(n.category(), n.name(), r.phase(), college);
            String lt = PreviousAdmission.canonTrackLoose(n.category(), n.name(), r.phase(), college);
            String ren = PreviousAdmission.schoolRenamedPriorName(sch, r.phase(), n.category(), n.name());

            ArchiveCandidate matched = null;

            // Tier 1: Exact normalized match
            if (ctx.uniqueExact().contains(r.id())) {
                var prior = filterCampus(
                        byExact.getOrDefault(new ExactKey(sid, sch, targetDept, r.phase(), n.category(), n.name(), lookupGrp), List.of()),
                        isMulti, camp26Tag);
                if (prior.size() == 1 && prior.getFirst().college() == college) {
                    matched = prior.getFirst();
                }
            }

            // Tier 1C: College blank category vs 특별전형 (e.g. 오산대·강동대 특성화고/일반고)
            if (matched == null && college && !n.name().isEmpty()
                    && (n.category().isEmpty() || "특별전형".equals(n.category()))
                    && ctx.uniqueCollegeSpecial().contains(r.id())) {
                var prior = filterCampus(
                        byColSpecial.getOrDefault(new ColSpecialKey(sid, sch, targetDept, r.phase(), n.name(), lookupGrp), List.of()),
                        isMulti, camp26Tag);
                if (prior.size() == 1 && prior.getFirst().college()) {
                    matched = prior.getFirst();
                }
            }

            // Tier 2: Soft track alias (일반<->일반학생, self-named 학생부교과/학생부->일반, 지역인재(...권), 일반(안성,평택))
            if (matched == null && ctx.uniqueSoftAlias().contains(r.id())) {
                var prior = filterCampus(
                        bySoftAlias.getOrDefault(new ExactKey(sid, sch, targetDept, r.phase(), n.category(), sa, lookupGrp), List.of()),
                        isMulti, camp26Tag);
                if (prior.size() == 1 && prior.getFirst().college() == college) {
                    matched = prior.getFirst();
                }
            }

            // Tier 2B: General statutory track spelling & punctuation normalization
            if (matched == null && !lt.isEmpty() && ctx.uniqueLooseTrack().contains(r.id())) {
                var prior = filterCampus(
                        byLooseTrack.getOrDefault(new ExactKey(sid, sch, targetDept, r.phase(), n.category(), lt, lookupGrp), List.of()),
                        isMulti, camp26Tag);
                if (prior.size() == 1 && prior.getFirst().college() == college) {
                    matched = prior.getFirst();
                }
            }

            // Tier 2C: Officially verified 1:1 2025 -> 2026 school track renames
            if (matched == null && ren != null && ctx.uniqueSchoolRenamed().contains(r.id())) {
                var prior = filterCampus(
                        byExact.getOrDefault(new ExactKey(sid, sch, targetDept, r.phase(), n.category(), ren, lookupGrp), List.of()),
                        isMulti, camp26Tag);
                if (prior.size() == 1 && prior.getFirst().college() == college) {
                    matched = prior.getFirst();
                }
            }

            // Tier 2D: College JEONGSI (수능, 일반, 정시) <-> (일반전형, '', 정시) (e.g. 동양미래대)
            if (matched == null && college && "JEONGSI".equals(r.phase())
                    && "수능".equals(n.category()) && ("일반".equals(n.name()) || "일반학생".equals(n.name()))
                    && ctx.uniqueCollegeJeongsiIlban().contains(r.id())) {
                var prior = filterCampus(
                        byColJeongsiIlban.getOrDefault(new ColJeongsiIlbanKey(sid, sch, targetDept, lookupGrp), List.of()),
                        isMulti, camp26Tag);
                if (prior.size() == 1 && prior.getFirst().college()) {
                    matched = prior.getFirst();
                }
            }

            // Tier 3: Four-year JEONGSI optional group & generic CSAT track
            if (matched == null && "JEONGSI".equals(r.phase()) && !college) {
                if (ctx.uniqueJeongsiNoGroup().contains(r.id())) {
                    var prior = byJeongsiNoGrp.getOrDefault(
                            new JeongsiNoGroupKey(sid, sch, targetDept, n.category(), sa),
                            List.of()).stream()
                            .filter(c -> !c.college() && PreviousAdmission.groupsCompatible(n.group(), c.norm().group()))
                            .toList();
                    if (prior.size() == 1) {
                        matched = prior.getFirst();
                    }
                }
                if (matched == null && !lt.isEmpty() && ctx.uniqueJeongsiNoGroupLoose().contains(r.id())) {
                    var prior = byJeongsiNoGrpLoose.getOrDefault(
                            new JeongsiNoGroupKey(sid, sch, targetDept, n.category(), lt),
                            List.of()).stream()
                            .filter(c -> !c.college() && PreviousAdmission.groupsCompatible(n.group(), c.norm().group()))
                            .toList();
                    if (prior.size() == 1) {
                        matched = prior.getFirst();
                    }
                }
                if (matched == null && n.jeongsiGeneric()) {
                    var allPriorGen = byJeongsiGen.getOrDefault(new JeongsiGenericKey(sid, sch, targetDept), List.of());
                    if (!n.group().isEmpty() && ctx.uniqueJeongsiGenericWithGroup().contains(r.id())) {
                        var compat = allPriorGen.stream()
                                .filter(c -> PreviousAdmission.groupsCompatible(n.group(), c.norm().group()))
                                .toList();
                        if (compat.size() == 1) matched = compat.getFirst();
                    }
                    if (matched == null && ctx.uniqueJeongsiGeneric().contains(r.id())
                            && allPriorGen.size() == 1
                            && PreviousAdmission.groupsCompatible(n.group(), allPriorGen.getFirst().norm().group())) {
                        matched = allPriorGen.getFirst();
                    }
                }
            }

            if (matched == null) return r;
            if (!PreviousAdmission.yearTagsCompatible(r.recruitmentUnitName(), matched.rawDept())
                    || !PreviousAdmission.dayNightDeptCompatible(n.group(), r.recruitmentUnitName(), matched.rawDept())) {
                return r;
            }
            return r.withMetrics(PreviousAdmission.compare(r.metrics(), matched.metrics()));
        }).toList();
    }
}
