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
    private final Map<Long,String> archiveNames = new HashMap<>();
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
        archive.query("select distinct school_id,school from results", rs -> {
            archiveNames.put(rs.getLong(1),rs.getString(2));
        });
    }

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

    private static String clean(String s) { return s == null ? "" : s.replaceAll("(?U)\\s+", ""); }

    // Resolve all ambiguous units as historical-only. Never attach them to a current campus.
    private Map<Dept,Long> inventory(Set<Long> schools) {
        if (schools.isEmpty()) return Map.of();
        Map<Dept,Long> unique = new HashMap<>();
        live.query("""
                select university_id, name, recruitment_unit_id from recruitment_units
                where is_active and university_id in (""" + marks(schools.size()) + ")", rs -> {
            Dept dept = new Dept(rs.getLong(1), clean(rs.getString(2)));
            unique.merge(dept, rs.getLong(3), (a,b) -> -1L);
        }, schools.toArray());
        return unique;
    }

    private static String marks(int n) { return String.join(",", Collections.nCopies(n, "?")); }

    private Map<Long,String> schools() {
        var map = new HashMap<Long,String>();
        live.query("select university_id,name from universities where is_active", rs -> {
            if (rs.getString(2).equals(archiveNames.get(rs.getLong(1)))) map.put(rs.getLong(1),rs.getString(2));
        });
        return map;
    }

    private List<AdmissionMetricResponse> scores(ResultSet rs) throws SQLException {
        try {
            var values = json.readValue(rs.getString("scores"), new TypeReference<Map<String,BigDecimal>>(){});
            var labels = json.readValue(rs.getString("units"), new TypeReference<Map<String,String>>(){});
            return values.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .map(e -> new AdmissionMetricResponse(e.getKey(),labels.get(e.getKey()),e.getValue())).toList();
        } catch(IOException e) { throw new SQLException("Invalid 2025 data",e); }
    }

    private AdmissionResultResponse read(ResultSet rs, int index) throws SQLException {
        String campus = rs.getString("campus");
        String dept = rs.getString("dept") + (campus.isBlank() ? "" : " (" + campus + ")");
        return new AdmissionResultResponse(rs.getLong("rid"),2025,rs.getLong("school_id"),rs.getString("school"),
                rs.getLong("unit_id"),dept,rs.getString("phase"),rs.getString("category"),
                rs.getString("selection"),rs.getString("grp"),rs.getString("origin"),rs.getString("url"),
                rs.getObject("quota",Integer.class),rs.getBigDecimal("ratio"),rs.getObject("applicants",Integer.class),
                null,null,scores(rs),null,null,null,false);
    }

    AdmissionPageResponse append(AdmissionPageResponse base, Long school, Long unit, RecruitmentUnit current,
                                 String query, String kind, String phase, String track) {
        if (base.selectedYear()!=null && base.selectedYear()!=2025 || !available()) return base;
        var active = schools();
        if (active.isEmpty()) return base;
        var params = new ArrayList<Object>();
        StringBuilder where = new StringBuilder(" where ");
        if (school!=null) {
            if (!active.containsKey(school)) return base;
            where.append("school_id=? and school=?");
            params.add(school); params.add(active.get(school));
        } else {
            where.append("school_id in (").append(marks(active.size())).append(")");
            params.addAll(active.keySet());
        }
        if (unit!=null) {
            if (virtual(unit)) {
                where.append(" and unit_id=?"); params.add(unit);
            } else {
                if (current==null || school==null) return base;
                String name=clean(current.getName());
                if (!unit.equals(inventory(Set.of(school)).get(new Dept(school,name)))) return base;
                where.append(" and dept_key=? and campus=''"); params.add(name);
            }
        }
        if ("college".equals(kind)) where.append(" and college");
        if ("four".equals(kind)) where.append(" and not college");
        String filter = switch (track==null?"":track) {
            case "student" -> "교과";
            case "holistic" -> "종합";
            case "essay" -> "논술";
            case "csat" -> "수능";
            case "practical" -> "실기";
            default -> "";
        };
        if (!filter.isEmpty()) {
            where.append(" and (locate(?, category)>0 or locate(?, selection)>0)");
            params.add(filter);params.add(filter);
            if (phase==null || phase.isBlank()) {
                if (!filter.equals("실기")) phase=filter.equals("수능")?"JEONGSI":"SUSI";
            }
        }
        if ("SUSI".equals(phase)||"JEONGSI".equals(phase)) {
            where.append(" and phase=?");params.add(phase);
        }
        if(query!=null && !query.isBlank()) {
            for(String word : new LinkedHashSet<>(Arrays.asList(query.strip().toLowerCase(Locale.ROOT).split("(?U)\\s+")))) {
                where.append(" and locate(?,terms)>0");params.add(word);
            }
        }
        long count=archive.queryForObject("select count(*) from results"+where,Long.class,params.toArray());
        if (count==0) return base;
        long total=base.totalCount()+count;
        int pages=(int)((total+base.size()-1)/base.size());
        var items=new ArrayList<>(base.items());
        if(items.size()<base.size() && base.page()<pages) {
            params.add(base.size()-items.size());
            params.add(Math.max(0L,(long)base.page()*base.size()-base.totalCount()));
            var rows = archive.query("select * from results"+where+
                    " order by school,phase,category,selection,dept,rid limit ? offset ?",this::read,params.toArray());
            var ids = inventory(rows.stream().map(AdmissionResultResponse::universityId).collect(Collectors.toSet()));
            for (var r:rows) {
                var id=ids.get(new Dept(r.universityId(),clean(r.recruitmentUnitName())));
                items.add(id!=null && id>0 ? r.withUnitId(id) : r);
            }
        }
        return new AdmissionPageResponse(base.selectedYear(),items,base.page(),base.size(),total,pages,base.page()+1<pages);
    }

    private record Key(Long school,String university,String unit,String phase,String category,String name,String group) {
        static Key of(AdmissionResultResponse r) {
            String cat=clean(r.selectionCategory());
            if (cat.equals("학생부교과전형")) cat="학생부교과";
            if (cat.equals("학생부종합전형")) cat="학생부종합";
            String name=clean(r.selectionName());
            if (!cat.isBlank() && name.startsWith(cat+"(") && name.endsWith(")"))
                name=name.substring(cat.length()+1,name.length()-1);
            if (name.equals("지역균형전형")) name="지역균형";
            String group=clean(r.recruitmentGroup());
            if ("SUSI".equals(r.phase()) && "수시".equals(group)) group="";
            return new Key(r.universityId(),r.universityName(),clean(r.recruitmentUnitName()),r.phase(),cat,name,group);
        }
    }

    List<AdmissionResultResponse> compare(List<AdmissionResultResponse> page, Set<Long> uniqueCurrent) {
        if (page.isEmpty() || uniqueCurrent.isEmpty() || !available()) return page;
        var keys = page.stream().filter(r -> r.admissionYear()==2026 && uniqueCurrent.contains(r.id()))
                .map(Key::of).distinct().toList();
        if (keys.isEmpty()) return page;
        var names=inventory(keys.stream().map(Key::school).collect(Collectors.toSet()));
        var predicate=String.join(" or ",Collections.nCopies(keys.size(),"(school_id=? and dept_key=?)"));
        List<Object> args=new ArrayList<>();
        keys.forEach(k->{ args.add(k.school());args.add(k.unit()); });
        var old = archive.query("select * from results where campus='' and (" + predicate + ")",this::read,args.toArray())
                .stream().collect(Collectors.groupingBy(Key::of));
        return page.stream().map(r->{
            Key key=Key.of(r);
            if (r.admissionYear()!=2026 || !uniqueCurrent.contains(r.id()) ||
                    !r.recruitmentUnitId().equals(names.get(new Dept(key.school(),key.unit()))) ||
                    key.name().isBlank() && key.group().isBlank()) return r;
            var prior=old.getOrDefault(key,List.of());
            if (prior.size()!=1) return r;
            boolean college = r.metrics().stream().anyMatch(m -> m.code().startsWith("COLLEGE_"));
            if (college != "PROCOLLEGE".equals(prior.getFirst().sourceType())) return r;
            return r.withMetrics(PreviousAdmission.compare(r.metrics(),prior.getFirst().metrics()));
        }).toList();
    }
}