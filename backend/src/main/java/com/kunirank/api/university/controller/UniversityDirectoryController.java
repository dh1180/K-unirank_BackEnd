package com.kunirank.api.university.controller;

import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Active schools and programmes for the directory and the ranking list. */
@RestController
public class UniversityDirectoryController {
    public record School(long id, String name, String shortName, String logoPath, String region,
                         String establishmentType, String universityType, long unitCount,
                         boolean majorMatch) {}

    private final JdbcTemplate jdbc;

    public UniversityDirectoryController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/universities/directory")
    @Transactional(readOnly = true)
    public List<School> directory(@RequestParam(defaultValue = "") @Size(max = 100) String major) {
        // Match literally and count ALL active units, including when a search matched just one.
        return jdbc.query("""
                SELECT u.university_id, u.name, u.short_name, u.logo_path, u.region,
                       u.establishment_type, u.university_type, count(ru.recruitment_unit_id),
                       coalesce(bool_or(strpos(lower(ru.name), lower(nullif(?, ''))) > 0), false)
                FROM universities u
                LEFT JOIN recruitment_units ru ON ru.university_id = u.university_id AND ru.is_active
                WHERE u.is_active
                GROUP BY u.university_id
                ORDER BY u.name, u.university_id
                """, (rs, row) -> new School(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                rs.getLong(8), rs.getBoolean(9)), major.strip());
    }
}
