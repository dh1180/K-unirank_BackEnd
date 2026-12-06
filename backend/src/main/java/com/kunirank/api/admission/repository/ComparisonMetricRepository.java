package com.kunirank.api.admission.repository;

import com.kunirank.api.admission.entity.AdmissionMetric;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Fetch grade-cut and CSAT-percentile metrics for 4-year universities and junior colleges.
 * Filtering of restricted tracks and source deduplication happens AFTER all
 * metrics are loaded for a result, matching the Django implementation.
 */
public interface ComparisonMetricRepository extends Repository<AdmissionMetric, Long> {
    @Query("""
       select m from AdmissionMetric m
       join fetch m.result r
       join fetch r.university u
       join fetch r.unit unit
       join fetch r.source s
       where r.admissionYear = :year and r.phase = 'SUSI'
         and r.selectionCategory = :category
         and s.sourceType in ('ADIGA', 'UNIVERSITY')
         and u.active = true and unit.active = true
         and m.metricCode in ('STUDENT_GRADE_50_CUT', 'STUDENT_GRADE_70_CUT')
         and m.value between 1 and 9
       order by r.id asc, m.metricCode asc
       """)
    List<AdmissionMetric> findComparisonMetrics(@Param("year") int year,
                                                @Param("category") String category);

    @Query("""
       select distinct r.admissionYear from AdmissionMetric m
       join m.result r join r.source s join r.university u join r.unit unit
       where r.phase = 'SUSI'
         and s.sourceType in ('ADIGA', 'UNIVERSITY')
         and u.active = true and unit.active = true
         and m.metricCode in ('STUDENT_GRADE_50_CUT', 'STUDENT_GRADE_70_CUT')
         and m.value between 1 and 9
       order by r.admissionYear desc
       """)
    List<Integer> availableYears();

    @Query("""
       select m from AdmissionMetric m
       join fetch m.result r
       join fetch r.university u
       join fetch r.unit unit
       join fetch r.source s
       where r.admissionYear = :year and r.phase = 'JEONGSI'
         and r.selectionCategory = '수능'
         and s.sourceType in ('ADIGA', 'UNIVERSITY')
         and u.active = true and unit.active = true
         and m.metricCode in ('CSAT_PERCENTILE_MEAN_50_CUT', 'CSAT_PERCENTILE_MEAN_70_CUT',
                              'CSAT_PERCENTILE_50_CUT', 'CSAT_PERCENTILE_70_CUT')
         and m.value > 1 and m.value <= 100
       order by r.id asc, m.metricCode asc
       """)
    List<AdmissionMetric> findJeongsiMetrics(@Param("year") int year);

    @Query("""
       select distinct r.admissionYear from AdmissionMetric m
       join m.result r join r.source s join r.university u join r.unit unit
       where r.phase = 'JEONGSI'
         and r.selectionCategory = '수능'
         and s.sourceType in ('ADIGA', 'UNIVERSITY')
         and u.active = true and unit.active = true
         and m.metricCode in ('CSAT_PERCENTILE_MEAN_50_CUT', 'CSAT_PERCENTILE_MEAN_70_CUT',
                              'CSAT_PERCENTILE_50_CUT', 'CSAT_PERCENTILE_70_CUT')
         and m.value > 1 and m.value <= 100
       order by r.admissionYear desc
       """)
    List<Integer> availableJeongsiYears();

    @Query("""
       select m from AdmissionMetric m
       join fetch m.result r
       join fetch r.university u
       join fetch r.unit unit
       join fetch r.source s
       where r.admissionYear = :year and r.phase = 'SUSI'
         and s.sourceType = 'PROCOLLEGE'
         and u.active = true and unit.active = true
         and m.metricCode in ('COLLEGE_STUDENT_AVERAGE', 'STUDENT_GRADE_50_CUT', 'STUDENT_GRADE_70_CUT')
         and m.value between 1 and 9
       order by r.id asc, m.metricCode asc
       """)
    List<AdmissionMetric> findCollegeSusiMetrics(@Param("year") int year);

    @Query("""
       select distinct r.admissionYear from AdmissionMetric m
       join m.result r join r.source s join r.university u join r.unit unit
       where r.phase = 'SUSI'
         and s.sourceType = 'PROCOLLEGE'
         and u.active = true and unit.active = true
         and m.metricCode in ('COLLEGE_STUDENT_AVERAGE', 'STUDENT_GRADE_50_CUT', 'STUDENT_GRADE_70_CUT')
         and m.value between 1 and 9
       order by r.admissionYear desc
       """)
    List<Integer> availableCollegeSusiYears();

    @Query("""
       select m from AdmissionMetric m
       join fetch m.result r
       join fetch r.university u
       join fetch r.unit unit
       join fetch r.source s
       where r.admissionYear = :year and r.phase = 'JEONGSI'
         and s.sourceType = 'PROCOLLEGE'
         and u.active = true and unit.active = true
         and m.metricCode in ('COLLEGE_CSAT_AVERAGE', 'CSAT_PERCENTILE_MEAN_50_CUT', 'CSAT_PERCENTILE_MEAN_70_CUT')
         and m.value > 9 and m.value <= 100
       order by r.id asc, m.metricCode asc
       """)
    List<AdmissionMetric> findCollegeJeongsiMetrics(@Param("year") int year);

    @Query("""
       select distinct r.admissionYear from AdmissionMetric m
       join m.result r join r.source s join r.university u join r.unit unit
       where r.phase = 'JEONGSI'
         and s.sourceType = 'PROCOLLEGE'
         and u.active = true and unit.active = true
         and m.metricCode in ('COLLEGE_CSAT_AVERAGE', 'CSAT_PERCENTILE_MEAN_50_CUT', 'CSAT_PERCENTILE_MEAN_70_CUT')
         and m.value > 9 and m.value <= 100
       order by r.admissionYear desc
       """)
    List<Integer> availableCollegeJeongsiYears();
}
