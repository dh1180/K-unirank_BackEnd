package com.kunirank.api.ranking.discovery;

import com.kunirank.api.admission.policy.AdmissionRankingEligibility;
import com.kunirank.api.admission.policy.AdmissionResultPolicy;
import com.kunirank.api.admission.policy.UniversityMetricQuality;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AdmissionRankingReview {
    public record Assessment(boolean held,int selectiveCount,int totalCount,int reviewedCount,
                             List<AdmissionRankingEligibility.Rule> evidence) {}
    private final JdbcTemplate jdbc;
    public AdmissionRankingReview(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    private static class Count {int total,selective,reviewed;final Set<String> seen=new HashSet<>();String name;}
    public static boolean majority(int selective,int total) {return total>0 && selective>=0 && (long)selective*2>total;}
    public Map<Long,Assessment> assess(int year,String phase,String category,String code) {
        if(AdmissionRankingEligibility.rules(year,phase).isEmpty())return Map.of();
        var universities=AdmissionRankingEligibility.rules(year,phase).stream().map(AdmissionRankingEligibility.Rule::university).distinct().toList();
        var parameters=new ArrayList<Object>(List.of(year,phase,category,"JEONGSI".equals(phase)?"CSAT_%":"STUDENT_GRADE_%"));
        parameters.addAll(universities);
        Map<Long,Count> counts=new HashMap<>();
        jdbc.query("""
            SELECT r.university_id,u.name,r.recruitment_unit_id,r.selection_name,r.recruitment_group,
                   ru.name,ru.college_name,m.value,m.unit,
                   (EXISTS(SELECT 1 FROM admission_metrics a WHERE a.result_id=r.result_id AND a.metric_code='STUDENT_GRADE_50_CUT' AND a.value=1)
                    AND EXISTS(SELECT 1 FROM admission_metrics b WHERE b.result_id=r.result_id AND b.metric_code='STUDENT_GRADE_70_CUT' AND b.value=1)) both_one,m.metric_code
            FROM admission_results r JOIN universities u ON u.university_id=r.university_id
            JOIN admission_sources s ON s.source_id=r.source_id
            JOIN recruitment_units ru ON ru.recruitment_unit_id=r.recruitment_unit_id
            JOIN admission_metrics m ON m.result_id=r.result_id
            WHERE r.admission_year=? AND r.admission_phase=? AND r.selection_category=? AND m.metric_code LIKE ? AND m.metric_code NOT LIKE '%STDDEV%' AND s.source_type IN ('ADIGA','UNIVERSITY') AND u.is_active AND ru.is_active
            """+" AND u.name IN ("+String.join(",",Collections.nCopies(universities.size(),"?"))+")",rs->{
                String university=rs.getString(2),unit=rs.getString(6),college=rs.getString(7);
                if(!AdmissionRankingEligibility.reviewed(year,university,phase,category)
                        || !UniversityMetricQuality.include(university,rs.getString(11),rs.getString(9),rs.getBigDecimal(8)))return;
                boolean protectedMajor=AdmissionResultPolicy.protectedMajorMarkers().stream()
                        .anyMatch(s->unit.contains(s) || college!=null && college.contains(s));
                if(rs.getBoolean(10) && !protectedMajor)return;
                String selection=rs.getString(4),group=rs.getString(5);
                var count=counts.computeIfAbsent(rs.getLong(1),k->new Count());
                String key=rs.getLong(3)+"|"+java.text.Normalizer.normalize(selection==null?"":selection,java.text.Normalizer.Form.NFKC).replaceAll("\\s+","")+"|"+group;
                if(!count.seen.add(key))return; // Repeated publications must not increase the majority.
                count.name=university;count.total++;
                Boolean selective=AdmissionRankingEligibility.restricted(year,university,phase,category,selection,unit);
                if(selective!=null)count.reviewed++;
                if(Boolean.TRUE.equals(selective))count.selective++;
            },parameters.toArray());
        Map<Long,Assessment> result=new HashMap<>();
        counts.forEach((id,c)->result.put(id,new Assessment(majority(c.selective,c.total),c.selective,c.total,c.reviewed,
                AdmissionRankingEligibility.rules(year,phase).stream().filter(r->r.university().equals(c.name)).toList())));
        return result;
    }
}
