package com.kunirank.api.ranking.discovery;

import com.kunirank.api.admission.entity.AdmissionMetric;
import com.kunirank.api.admission.entity.AdmissionResult;
import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.policy.AdmissionMetricQuality;
import com.kunirank.api.admission.policy.UniversityMetricQuality;
import com.kunirank.api.admission.service.CleanAdmissionAggregates;
import com.kunirank.api.admission.repository.AdmissionMetricRepository;
import com.kunirank.api.admission.repository.AdmissionResultRepository;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class RankingDiscoveryService {
    public record Metric(String slug, String code, String label, String category, String kind,
                         boolean ascending, String description) {}
    public record Card(Metric metric, Integer year, int universityCount) {}
    public record Row(Integer rank, long universityId, String name, String logoPath, String region,
                      BigDecimal value, int sampleCount, String sourceUrl, int year, AdmissionRankingReview.Assessment rankAssessment, Boolean singleInquiry) {
        public Row(Integer rank,long id,String name,String logo,String region,BigDecimal value,int count,String url,int year) {
            this(rank,id,name,logo,region,value,count,url,year,null,null);
        }
        boolean held() {return rankAssessment!=null && rankAssessment.held();}
        Row ranked(Integer rank) { return new Row(rank, universityId, name, logoPath, region, value, sampleCount, sourceUrl, year,rankAssessment,singleInquiry); }
        Row reviewed(AdmissionRankingReview.Assessment assessment) {return new Row(rank,universityId,name,logoPath,region,value,sampleCount,sourceUrl,year,assessment,singleInquiry);}
        Row withSingleInquiry(Boolean single) {return new Row(rank,universityId,name,logoPath,region,value,sampleCount,sourceUrl,year,rankAssessment,single);}
    }
    public record Page(Metric metric, Integer selectedYear, List<Integer> availableYears,
                       List<String> regions, int totalCount, int page, int size, boolean hasNext, List<Row> items) {}
    public static final List<Metric> INDICATORS = List.of(
        new Metric("employment-rate","EMPLOYMENT_RATE","취업률","취업","percent",false,"졸업생 취업 현황"),
        new Metric("average-tuition","AVG_TUITION","평균 등록금","비용","money",true,"연간 평균 등록금"),
        new Metric("scholarship-per-student","SCHOLARSHIP_PER_STUDENT","학생 1인당 장학금","장학","money",false,"재학생 1인당 장학금"),
        new Metric("dormitory-capacity-rate","DORMITORY_CAPACITY_RATE","기숙사 수용률","생활","percent",false,"재학생 대비 기숙사 수용 가능 비율"),
        new Metric("education-cost-per-student","EDUCATION_COST_PER_STUDENT","학생 1인당 교육비","교육","money",false,"학생 1인당 교육 투자 규모"),
        new Metric("students-per-faculty","STUDENTS_PER_FULLTIME_FACULTY","전임교원 1인당 학생 수","교육","person",true,"전임교원 1명이 담당하는 학생 수"),
        new Metric("faculty-securing-rate","FULLTIME_FACULTY_SECURING_RATE","전임교원 확보율","교육","percent",false,"법정 정원 대비 전임교원 확보 수준")
    );
    private final JdbcTemplate jdbc;
    private final AdmissionResultRepository results;
    private final AdmissionMetricRepository metrics;
    private final CleanAdmissionAggregates aggregates;
    private final AdmissionRankingReview review;

    public RankingDiscoveryService(JdbcTemplate jdbc, AdmissionResultRepository results, AdmissionMetricRepository metrics,CleanAdmissionAggregates aggregates,AdmissionRankingReview review) {
        this.jdbc=jdbc; this.results=results; this.metrics=metrics;this.aggregates=aggregates;
        this.review=review;
    }
    public List<Card> catalog() {
        return INDICATORS.stream().map(spec -> {
            List<Integer> years=indicatorYears(spec.code());
            Integer year=years.isEmpty()?null:years.get(0);
            int count=year==null?0:jdbc.queryForObject("""
                SELECT count(DISTINCT i.university_id) FROM university_indicators i
                JOIN universities u ON u.university_id=i.university_id
                WHERE i.indicator_code=? AND i.source='ACADEMYINFO' AND i.value>0 AND u.is_active AND i.year=?
                """, Integer.class,spec.code(),year);
            return new Card(spec,year,count);
        }).toList();
    }
    private List<Integer> indicatorYears(String code) {
        return jdbc.queryForList("""
            SELECT DISTINCT i.year FROM university_indicators i JOIN universities u ON u.university_id=i.university_id
            WHERE i.indicator_code=? AND i.source='ACADEMYINFO' AND i.value>0 AND u.is_active ORDER BY i.year DESC
            """,Integer.class,code);
    }
    private Integer selected(Integer requested,List<Integer> years) {
        return requested!=null && years.contains(requested)?requested:years.isEmpty()?null:years.get(0);
    }
    public Page indicator(String slug,Integer year,String query,String region,int page,int size) {
        Metric spec=INDICATORS.stream().filter(m->m.slug().equals(slug)).findFirst()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"지원하지 않는 지표"));
        List<Integer> years=indicatorYears(spec.code());
        Integer chosen=selected(year,years);
        List<Row> rows=chosen==null?List.of():jdbc.query("""
            SELECT u.university_id,u.name,u.logo_path,u.region,i.value,i.source_url,i.year
            FROM university_indicators i JOIN universities u ON u.university_id=i.university_id
            WHERE i.indicator_code=? AND i.source='ACADEMYINFO' AND i.value>0 AND u.is_active AND i.year=?
            """ + " ORDER BY i.value " + (spec.ascending()?"ASC":"DESC") + ",u.name",(rs,n)->new Row(0,rs.getLong("university_id"),rs.getString("name"),rs.getString("logo_path"),
                rs.getString("region"),rs.getBigDecimal("value"),0,rs.getString("source_url"),rs.getInt("year")),
            spec.code(),chosen);
        return paginate(spec,chosen,years,rows,query,region,page,size);
    }
    public Page admissions(String rawKind,String rawPhase,Integer year,String query,String region,int page,int size) {
        boolean college="college".equals(rawKind), susi=!"JEONGSI".equals(rawPhase);
        String phase=susi?"SUSI":"JEONGSI";
        String code=college?(susi?"COLLEGE_STUDENT_AVERAGE":"COLLEGE_CSAT_AVERAGE"):(susi?"STUDENT_GRADE_70_CUT":"CSAT_PERCENTILE_MEAN_70_CUT");
        String unit=susi?"등급":"백분위";
        Metric spec=new Metric("admissions",code,college?(susi?"학생부 합격자 평균":"수능 합격자 평균"):(susi?"학생부교과 70% 컷":"공식 평균 백분위 70% 컷"),
            college?"전문대":"4년제",unit,susi,college?"모집인원이 있는 표본의 가중평균, 없는 경우 단순평균":"기존 대학 단위 입결 집계값");
        List<Integer> years=jdbc.queryForList("SELECT DISTINCT admission_year FROM admission_results ORDER BY admission_year DESC",Integer.class);
        Integer chosen=selected(year,years);
        List<Row> rows=new ArrayList<>();
        if(chosen!=null && !college) {
            Map<Long,CleanAdmissionAggregates.Aggregate> clean=new HashMap<>();
            aggregates.load(chosen,null,phase,susi?"학생부교과":"수능",code).forEach(a->clean.put(a.key().universityId(),a));
            final int selectedYear=chosen;
            rows=jdbc.query("SELECT university_id,name,logo_path,region FROM universities WHERE is_active ORDER BY name",(rs,n)-> {
                var a=clean.get(rs.getLong(1));
                return a==null?null:new Row(0,rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),a.value(),a.sampleCount(),"",selectedYear);
            }).stream().filter(Objects::nonNull).toList();
        } else if(chosen!=null) {
            // Reuse the existing invalid-double-one and active/source filters before aggregation.
            List<AdmissionResult> eligible=results.findAll(AdmissionResultPolicy.visible()
                .and(AdmissionResultPolicy.inYear(chosen)).and(AdmissionResultPolicy.filtered("college",phase,null)));
            Map<Long,AdmissionResult> byId=new HashMap<>();
            eligible.forEach(r->byId.put(r.getId(),r));
            Map<Long,List<AdmissionMetric>> groups=new HashMap<>();
            if(!byId.isEmpty()) for(var metric:metrics.findByResultIdInOrderByResultIdAscMetricCodeAsc(byId.keySet())) {
                boolean validScoreRange=susi || (metric.getValue().compareTo(BigDecimal.valueOf(9))>0 && metric.getValue().compareTo(BigDecimal.valueOf(100))<=0);
                boolean validUnit=(unit.equals(metric.getUnit()) || (!susi && (metric.getUnit()==null||metric.getUnit().isEmpty()))) && validScoreRange;
                if(code.equals(metric.getMetricCode()) && validUnit && UniversityMetricQuality.include(metric)) groups.computeIfAbsent(metric.getResult().getUniversity().getId(),ignored->new ArrayList<>()).add(metric);
            }
            Map<String, com.kunirank.api.admission.policy.AdmissionRankingEligibility.Rule> collegeRules=new HashMap<>();
            for(var rule:com.kunirank.api.admission.policy.AdmissionRankingEligibility.rules(chosen,phase)) {
                collegeRules.put(rule.university(),rule);
            }
            for(var group:groups.values()) {
                var weighted=group.stream().filter(m->m.getResult().getRecruitmentCount()!=null && m.getResult().getRecruitmentCount()>0).toList();
                var used=weighted.isEmpty()?group:weighted;
                BigDecimal numerator=BigDecimal.ZERO,denominator=BigDecimal.ZERO;
                for(var metric:used) {
                    BigDecimal weight=weighted.isEmpty()?BigDecimal.ONE:BigDecimal.valueOf(metric.getResult().getRecruitmentCount());
                    numerator=numerator.add(metric.getValue().multiply(weight)); denominator=denominator.add(weight);
                }
                var u=used.get(0).getResult().getUniversity();
                Row row=new Row(0,u.getId(),u.getName(),u.getLogoPath(),u.getRegion(),numerator.divide(denominator,MathContext.DECIMAL128),used.size(),"",chosen);
                var explicitRule=collegeRules.get(u.getName());
                if(explicitRule!=null) {
                    row=row.reviewed(new AdmissionRankingReview.Assessment(true,used.size(),used.size(),used.size(),List.of(explicitRule)));
                } else if(isCollegeHealthOnlyTinySample(u.getName(), used)) {
                    var autoRule=new com.kunirank.api.admission.policy.AdmissionRankingEligibility.Rule(
                            "college-health-bias-"+u.getId(), u.getName(), chosen, phase,
                            "소수 보건·간호 표본 편향",
                            "공개 표본이 3개 이하이며 간호·보건계열만 집계되어 대학 전체 순위 비교 불가",
                            "");
                    row=row.reviewed(new AdmissionRankingReview.Assessment(true,used.size(),used.size(),used.size(),List.of(autoRule)));
                }
                rows.add(row);
            }
            // Django's college aggregator sorts in Python; preserve its Unicode name tie-break.
            rows.sort(Comparator.comparing(Row::name));
        }
        if(chosen!=null && !college) {
            var assessments=review.assess(chosen,phase,susi?"학생부교과":"수능",code);
            Set<Long> singleInq=susi?Set.of():loadSingleInquiryUniversities(chosen);
            rows=rows.stream().map(row->{
                Row reviewed=row.reviewed(assessments.get(row.universityId()));
                return susi?reviewed:reviewed.withSingleInquiry(singleInq.contains(row.universityId()));
            }).toList();
        }
        return paginate(spec,chosen,years,rows,query,region,page,size);
    }
    private static final Set<String> TWO_INQUIRY_EXCLUSIONS = Set.of(
            "연세대학교 미래캠퍼스",
            "국립창원대학교"
    );

    private static final List<String> COLLEGE_HEALTH_MARKERS = List.of(
            "간호", "치위생", "물리치료", "방사선", "임상병리", "응급구조", "작업치료", "치기공", "안경광학"
    );

    private static boolean isCollegeHealthOnlyTinySample(String universityName, List<AdmissionMetric> used) {
        if (used.size() > 3 || universityName == null) return false;
        if (universityName.contains("간호") || universityName.contains("보건")) return false;
        int healthCount = 0;
        for (var m : used) {
            String unit = m.getResult().getUnit() == null ? "" : m.getResult().getUnit().getName();
            if (unit != null && COLLEGE_HEALTH_MARKERS.stream().anyMatch(unit::contains)) {
                healthCount++;
            }
        }
        return healthCount == used.size();
    }

    private Set<Long> loadSingleInquiryUniversities(int year) {
        Map<Long,int[]> counts=new HashMap<>();
        jdbc.query("""
            SELECT r.university_id, u.name, ru.name, ru.college_name, r.selection_name,
                   EXISTS(SELECT 1 FROM admission_metrics m1 WHERE m1.result_id=r.result_id AND m1.metric_code='CSAT_INQUIRY1_PERCENTILE_70_CUT') AS has_i1,
                   EXISTS(SELECT 1 FROM admission_metrics m2 WHERE m2.result_id=r.result_id AND m2.metric_code='CSAT_INQUIRY2_PERCENTILE_70_CUT') AS has_i2,
                   EXISTS(SELECT 1 FROM admission_metrics m3 WHERE m3.result_id=r.result_id AND m3.metric_code='CSAT_INQUIRY1_PERCENTILE_70_CUT' AND m3.value <> floor(m3.value)) AS has_decimal_i1
            FROM admission_results r
            JOIN universities u ON u.university_id=r.university_id
            JOIN recruitment_units ru ON ru.recruitment_unit_id=r.recruitment_unit_id
            WHERE r.admission_year=? AND r.admission_phase='JEONGSI' AND r.selection_category='수능' AND u.is_active AND ru.is_active
            """, rs -> {
                String univName = rs.getString(2);
                if(TWO_INQUIRY_EXCLUSIONS.contains(univName)) return;
                if(CleanAdmissionAggregates.isExcludedForGeneralRanking(univName,rs.getString(3),rs.getString(4),rs.getString(5))) return;
                boolean i1=rs.getBoolean(6), i2=rs.getBoolean(7), decimalI1=rs.getBoolean(8);
                if(!i1 && !i2) return;
                int[] c=counts.computeIfAbsent(rs.getLong(1),k->new int[3]);
                c[0]++;
                if(i1 && i2) c[1]++;
                if(decimalI1) c[2]++;
            }, year);
        Set<Long> single=new HashSet<>();
        for(var entry:counts.entrySet()) {
            int total=entry.getValue()[0], both=entry.getValue()[1], decimals=entry.getValue()[2];
            // Single CSAT inquiry percentiles are integers; frequent .5 values indicate a 2-subject inquiry average stored in INQUIRY1.
            boolean storedAsTwoSubjectAvg = decimals >= 2 || (total > 0 && decimals * 5 >= total);
            if(total>0 && (total-both)*2>total && !storedAsTwoSubjectAvg) single.add(entry.getKey());
        }
        return single;
    }
    private Page paginate(Metric metric,Integer year,List<Integer> years,List<Row> source,String query,String region,int page,int size) {
        Comparator<Row> order=Comparator.comparing(Row::value);
        if(!metric.ascending()) order=order.reversed();
        // Stable value sort preserves PostgreSQL collation for official/aggregate ties.
        final Comparator<Row> values=order;
        List<Row> sorted=source.stream().sorted((a,b)->a.held()!=b.held()?Boolean.compare(a.held(),b.held()):a.held()?a.name().compareTo(b.name()):values.compare(a,b)).toList();
        List<String> regions=sorted.stream().map(Row::region).filter(Objects::nonNull).filter(r->!r.isBlank()).distinct().sorted().toList();
        String q=query==null?"":query.strip().toLowerCase(Locale.ROOT);
        List<Row> filtered=new ArrayList<>();
        int rank=0;
        for(int i=0;i<sorted.size();i++) {
            Row item=sorted.get(i);
            Row row=item.ranked(item.held()?null:++rank);
            if((q.isBlank()||row.name().toLowerCase(Locale.ROOT).contains(q)) && (region==null||region.isBlank()||region.equals(row.region()))) filtered.add(row);
        }
        int start=(int)Math.min((long)Math.max(0,page)*size,filtered.size()),end=Math.min(start+size,filtered.size());
        return new Page(metric,year,years,regions,filtered.size(),page,size,end<filtered.size(),filtered.subList(start,end));
    }
}
