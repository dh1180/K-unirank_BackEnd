package com.kunirank.api.admission.service;

import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.policy.UniversityMetricQuality;
import java.math.*;
import java.text.Normalizer;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Repairs contaminated aggregates in memory without modifying collected source data. */
@Service @Transactional(readOnly=true)
public class CleanAdmissionAggregates {
    public record Key(long universityId,String phase,String category,String code) {}
    public record Aggregate(Key key,BigDecimal value,int sampleCount) {}
    private record Stored(Key key,String method,BigDecimal value,int count,String university) {}
    private record Sample(BigDecimal value,Integer weight,String unit,String unitName,String collegeName,String selectionName) {}

    private static final List<String> ARTS_PE_MARKERS = List.of(
            "무용", "음악", "성악", "기악", "관현악", "국악", "작곡", "피아노", "실용음악",
            "회화", "조소", "조형", "공예", "도자", "판화", "한국화", "서양화", "동양화",
            "미술", "디자인", "연극", "영화", "연기", "무대", "방송연예", "뮤지컬",
            "체육", "스포츠", "태권도", "무도", "경호", "골프", "레저", "발레",
            "만화", "애니메이션", "사진", "뷰티", "미용", "예술", "운동건강", "미술대학", "음악대학", "체육대학"
    );

    private static final List<String> SPECIAL_TRACK_MARKERS = List.of(
            "특성화고", "농어촌", "기회균형", "기회균등", "고른기회", "사회배려", "사회통합", "사회기여자",
            "기초생활", "차상위", "만학도", "재직자", "평생학습", "서해5도", "장애인", "계약학과", "군사학과",
            "특수교육대상", "국가보훈", "보훈", "실기", "특기자", "체육특기", "재외국민", "외국인", "북한이탈"
    );

    private final JdbcTemplate jdbc;
    public CleanAdmissionAggregates(JdbcTemplate jdbc) {this.jdbc=jdbc;}

    private static String normalize(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC).replaceAll("\\s+", "");
    }

    public static boolean isExcludedForGeneralRanking(String universityName, String unitName, String collegeName, String selectionName) {
        return isExcludedForGeneralRanking(universityName, null, unitName, collegeName, selectionName);
    }

    public static boolean isExcludedForGeneralRanking(String universityName, String phase, String unitName, String collegeName, String selectionName) {
        String sel = normalize(selectionName);
        if ("수원대학교".equals(universityName) && (sel.contains("일반전형2") || sel.contains("일반전형II"))) {
            return true;
        }
        for (String marker : SPECIAL_TRACK_MARKERS) {
            if (sel.contains(marker)) {
                return true;
            }
        }
        // 한국체대·추계예대 수시 학생부교과(비실기 전과목)는 일반 교과전형과 동일하므로 수시 순위에서 유지
        if ("SUSI".equals(phase) && ("한국체육대학교".equals(universityName) || "추계예술대학교".equals(universityName))) {
            return false;
        }
        String unit = normalize(unitName);
        String college = normalize(collegeName);
        String combined = unit + " " + college;
        for (String marker : ARTS_PE_MARKERS) {
            if ("미술".equals(marker) && unit.contains("미술사")) {
                continue;
            }
            if (combined.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public List<Aggregate> load(int year,Long universityId,String phase,String category,String code) {
        List<Object> args=new ArrayList<>(List.of(year));
        String where=".admission_year=?";
        // The two bounded queries share filters; metric_code belongs to metrics in the raw query.
        String aggregateWhere="a"+where,rawWhere="r"+where;
        if(universityId!=null) {aggregateWhere+=" AND a.university_id=?";rawWhere+=" AND r.university_id=?";args.add(universityId);}
        if(phase!=null) {aggregateWhere+=" AND a.admission_phase=?";rawWhere+=" AND r.admission_phase=?";args.add(phase);}
        if(category!=null) {aggregateWhere+=" AND a.selection_category=?";rawWhere+=" AND r.selection_category=?";args.add(category);}
        if(code!=null) {aggregateWhere+=" AND a.metric_code=?";rawWhere+=" AND m.metric_code=?";args.add(code);}
        var stored=jdbc.query("SELECT a.university_id,a.admission_phase,a.selection_category,a.metric_code,a.aggregation_method,a.value,a.sample_count,u.name FROM admission_aggregates a JOIN universities u ON u.university_id=a.university_id WHERE "+aggregateWhere+
            " ORDER BY CASE WHEN a.aggregation_method='WEIGHTED_BY_RECRUITMENT' THEN 0 ELSE 1 END,a.aggregate_id",
            (rs,n)->new Stored(new Key(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4)),rs.getString(5),rs.getBigDecimal(6),rs.getInt(7),rs.getString(8)),args.toArray());
        Set<Key> keys=new HashSet<>();stored.forEach(s->keys.add(s.key()));
        Map<Key,List<Sample>> groups=new HashMap<>();
        if(!stored.isEmpty()) {
            List<Object> rawArgs=new ArrayList<>(args);
            var protectedChecks=new ArrayList<String>();
            for(String marker:AdmissionResultPolicy.protectedMajorMarkers()) {protectedChecks.add("(ru.name LIKE ? OR ru.college_name LIKE ?)");rawArgs.add("%"+marker+"%");rawArgs.add("%"+marker+"%");}
            String visible=" AND (("+String.join(" OR ",protectedChecks)+") OR NOT (EXISTS (SELECT 1 FROM admission_metrics q50 WHERE q50.result_id=r.result_id AND q50.metric_code='STUDENT_GRADE_50_CUT' AND q50.value=1) AND EXISTS (SELECT 1 FROM admission_metrics q70 WHERE q70.result_id=r.result_id AND q70.metric_code='STUDENT_GRADE_70_CUT' AND q70.value=1)))";
            jdbc.query("SELECT r.university_id,r.admission_phase,r.selection_category,m.metric_code,m.value,r.recruitment_count,m.unit,ru.name,ru.college_name,r.selection_name FROM admission_results r JOIN recruitment_units ru ON ru.recruitment_unit_id=r.recruitment_unit_id JOIN admission_metrics m ON m.result_id=r.result_id WHERE "+rawWhere+visible,
                rs->{var key=new Key(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4));
                    if(keys.contains(key)) groups.computeIfAbsent(key,k->new ArrayList<>()).add(
                        new Sample(rs.getBigDecimal(5),(Integer)rs.getObject(6),rs.getString(7),rs.getString(8),rs.getString(9),rs.getString(10)));},rawArgs.toArray());
        }
        Map<Key,Aggregate> clean=new LinkedHashMap<>();
        for(var row:stored) {
            if(clean.containsKey(row.key())) continue;
            var samples=groups.getOrDefault(row.key(),List.of());
            String metric=row.key().code();
            String unit=metric.contains("PERCENTILE")?"백분위":metric.contains("GRADE")?"등급":"점";
            boolean contaminated=samples.stream().anyMatch(s->
                    !UniversityMetricQuality.include(row.university(),metric,s.unit(),s.value())
                    || isExcludedForGeneralRanking(row.university(),row.key().phase(),s.unitName(),s.collegeName(),s.selectionName()));
            BigDecimal value=row.value();int count=row.count();
            if(contaminated || !UniversityMetricQuality.include(row.university(),metric,unit,value)) {
                var valid=samples.stream().filter(s->
                        UniversityMetricQuality.include(row.university(),metric,s.unit(),s.value())
                        && !isExcludedForGeneralRanking(row.university(),row.key().phase(),s.unitName(),s.collegeName(),s.selectionName())).toList();
                var weighted=valid.stream().filter(s->s.weight()!=null && s.weight()>0).toList();
                boolean useWeights="WEIGHTED_BY_RECRUITMENT".equals(row.method()) && !weighted.isEmpty();
                var used=useWeights?weighted:valid;
                if(used.isEmpty()) continue;
                BigDecimal sum=BigDecimal.ZERO,weights=BigDecimal.ZERO;
                for(var sample:used) {BigDecimal w=useWeights?BigDecimal.valueOf(sample.weight()):BigDecimal.ONE;sum=sum.add(sample.value().multiply(w));weights=weights.add(w);}
                value=sum.divide(weights,MathContext.DECIMAL128);count=used.size();
            }
            if(UniversityMetricQuality.include(row.university(),metric,unit,value)) clean.put(row.key(),new Aggregate(row.key(),value,count));
        }

        // Supplement direct university-portal disclosures (e.g. 한동대학교) missing from pre-baked admission_aggregates
        List<Object> fallbackArgs=new ArrayList<>(List.of(year));
        StringBuilder fbWhere=new StringBuilder("r.admission_year=? AND s.source_type IN ('ADIGA','UNIVERSITY') AND u.is_active AND ru.is_active");
        if(universityId!=null) { fbWhere.append(" AND r.university_id=?"); fallbackArgs.add(universityId); }
        if(phase!=null) { fbWhere.append(" AND r.admission_phase=?"); fallbackArgs.add(phase); }
        if(category!=null) { fbWhere.append(" AND r.selection_category=?"); fallbackArgs.add(category); }
        if(code!=null) {
            if("CSAT_PERCENTILE_MEAN_70_CUT".equals(code)) {
                fbWhere.append(" AND m.metric_code IN ('CSAT_PERCENTILE_MEAN_70_CUT','CSAT_PERCENTILE_70_CUT')");
            } else {
                fbWhere.append(" AND m.metric_code=?");
                fallbackArgs.add(code);
            }
        }
        Map<Key,String> fbUnivNames=new HashMap<>();
        Map<Key,List<Sample>> fbGroups=new LinkedHashMap<>();
        jdbc.query("SELECT r.university_id,u.name,r.admission_phase,r.selection_category,m.metric_code,m.value,r.recruitment_count,m.unit,ru.name,ru.college_name,r.selection_name " +
                "FROM admission_results r JOIN universities u ON u.university_id=r.university_id JOIN admission_sources s ON s.source_id=r.source_id " +
                "JOIN recruitment_units ru ON ru.recruitment_unit_id=r.recruitment_unit_id JOIN admission_metrics m ON m.result_id=r.result_id WHERE "+fbWhere,
            rs->{
                String effectiveCode="CSAT_PERCENTILE_MEAN_70_CUT".equals(code)?"CSAT_PERCENTILE_MEAN_70_CUT":rs.getString(5);
                Key key=new Key(rs.getLong(1),rs.getString(3),rs.getString(4),effectiveCode);
                if(clean.containsKey(key) || keys.contains(key)) return;
                fbUnivNames.put(key,rs.getString(2));
                fbGroups.computeIfAbsent(key,k->new ArrayList<>()).add(
                    new Sample(rs.getBigDecimal(6),(Integer)rs.getObject(7),rs.getString(8),rs.getString(9),rs.getString(10),rs.getString(11)));
            },fallbackArgs.toArray());
        fbGroups.forEach((key,samples)->{
            String uName=fbUnivNames.get(key);
            String metric=key.code();
            String unit=metric.contains("PERCENTILE")?"백분위":metric.contains("GRADE")?"등급":"점";
            var valid=samples.stream().filter(s->
                    UniversityMetricQuality.include(uName,metric,s.unit(),s.value())
                    && !isExcludedForGeneralRanking(uName,key.phase(),s.unitName(),s.collegeName(),s.selectionName())).toList();
            if(valid.isEmpty()) return;
            var weighted=valid.stream().filter(s->s.weight()!=null && s.weight()>0).toList();
            boolean useWeights=!weighted.isEmpty();
            var used=useWeights?weighted:valid;
            BigDecimal sum=BigDecimal.ZERO,weights=BigDecimal.ZERO;
            for(var sample:used) {BigDecimal w=useWeights?BigDecimal.valueOf(sample.weight()):BigDecimal.ONE;sum=sum.add(sample.value().multiply(w));weights=weights.add(w);}
            BigDecimal value=sum.divide(weights,MathContext.DECIMAL128);
            if(UniversityMetricQuality.include(uName,metric,unit,value)) clean.put(key,new Aggregate(key,value,used.size()));
        });
        return List.copyOf(clean.values());
    }
}
