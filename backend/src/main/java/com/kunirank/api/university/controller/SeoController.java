package com.kunirank.api.university.controller;

import com.kunirank.api.ranking.discovery.RankingDiscoveryService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/seo")
public class SeoController {
    public record SitemapUrl(String path, Instant lastModified, String changeFrequency, double priority) {}
    private final JdbcTemplate jdbc;

    public SeoController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/urls")
    @Transactional(readOnly = true)
    public List<SitemapUrl> urls() {
        Instant latestAdmissionAt = queryInstant("SELECT MAX(collected_at) FROM admission_sources");
        Instant latestUnivAt = queryInstant("SELECT MAX(updated_at) FROM universities WHERE is_active");
        Instant latestVoteAt = queryInstant("SELECT MAX(updated_at) FROM university_ratings");
        Instant hubLastMod = maxInstant(latestAdmissionAt, latestUnivAt, latestVoteAt);

        List<SitemapUrl> urls = new ArrayList<>();
        urls.add(new SitemapUrl("/", hubLastMod, "daily", 1.0));
        urls.add(new SitemapUrl("/rankings/", hubLastMod, "daily", 0.95));
        urls.add(new SitemapUrl("/admissions/compare/", latestAdmissionAt != null ? latestAdmissionAt : hubLastMod, "weekly", 0.95));
        urls.add(new SitemapUrl("/admissions/ranking/", latestAdmissionAt != null ? latestAdmissionAt : hubLastMod, "weekly", 0.9));
        urls.add(new SitemapUrl("/ranking/", latestVoteAt != null ? latestVoteAt : hubLastMod, "daily", 0.9));
        urls.add(new SitemapUrl("/universities/", latestUnivAt != null ? latestUnivAt : hubLastMod, "weekly", 0.9));
        urls.add(new SitemapUrl("/vs/", latestVoteAt != null ? latestVoteAt : hubLastMod, "daily", 0.85));
        urls.add(new SitemapUrl("/privacy/", latestUnivAt, "weekly", 0.4));
        urls.add(new SitemapUrl("/terms/", latestUnivAt, "weekly", 0.4));

        urls.addAll(jdbc.query("""
            SELECT '/universities/' || university_id || '/' AS path, updated_at AS lastmod, 0.9 AS priority
            FROM universities WHERE is_active
            UNION ALL
            SELECT '/admissions/university/' || u.university_id || '/', COALESCE(MAX(s.collected_at),u.updated_at), 0.95
            FROM universities u JOIN admission_results r ON r.university_id=u.university_id
            JOIN admission_sources s ON s.source_id=r.source_id
            WHERE u.is_active GROUP BY u.university_id,u.updated_at
            UNION ALL
            SELECT '/admissions/unit/' || ru.recruitment_unit_id || '/', MAX(s.collected_at), 0.85
            FROM recruitment_units ru JOIN universities u ON u.university_id=ru.university_id
            JOIN admission_results r ON r.recruitment_unit_id=ru.recruitment_unit_id
            JOIN admission_sources s ON s.source_id=r.source_id
            WHERE ru.is_active AND u.is_active GROUP BY ru.recruitment_unit_id
            ORDER BY path
            """, (rs, n) -> new SitemapUrl(
                rs.getString("path"),
                rs.getTimestamp("lastmod") == null ? null : rs.getTimestamp("lastmod").toInstant(),
                "weekly",
                rs.getDouble("priority"))));

        Set<String> available = new HashSet<>(jdbc.queryForList("""
            SELECT DISTINCT i.indicator_code FROM university_indicators i
            JOIN universities u ON u.university_id=i.university_id
            WHERE i.source='ACADEMYINFO' AND i.value>0 AND u.is_active
            """, String.class));
        RankingDiscoveryService.INDICATORS.stream()
                .filter(m -> available.contains(m.code()))
                .forEach(m -> urls.add(new SitemapUrl(
                        "/universities/indicators/" + m.slug() + "/",
                        latestUnivAt != null ? latestUnivAt : hubLastMod,
                        "weekly",
                        0.85)));
        return urls;
    }

    private Instant queryInstant(String sql) {
        try {
            Timestamp ts = jdbc.queryForObject(sql, Timestamp.class);
            return ts == null ? null : ts.toInstant();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Instant maxInstant(Instant... instants) {
        Instant best = null;
        for (Instant inst : instants) {
            if (inst != null && (best == null || inst.isAfter(best))) {
                best = inst;
            }
        }
        return best;
    }
}
