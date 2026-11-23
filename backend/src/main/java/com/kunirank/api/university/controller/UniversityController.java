package com.kunirank.api.university.controller;

import com.kunirank.api.university.dto.UniversityPageResponse;
import com.kunirank.api.university.service.UniversityService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import com.kunirank.api.university.dto.UniversityDetailResponse;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/universities")
public class UniversityController {

    private final UniversityService universityService;

    public UniversityController(UniversityService universityService) {
        this.universityService = universityService;
    }

    @GetMapping("/{id}")
    public UniversityDetailResponse detail(@PathVariable @Min(1) Long id) {
        return universityService.findUniversity(id);
    }

    @GetMapping("/{id}/criteria")
    public java.util.Map<String, Object> criteria(@PathVariable @Min(1) Long id) {
        return com.kunirank.api.admission.policy.AdmissionCriteriaCatalog.findByUniversityId(id)
                .<java.util.Map<String, Object>>map(e -> {
                    var m = new java.util.LinkedHashMap<String, Object>();
                    m.put("available", true);
                    m.put("universityId", e.universityId());
                    m.put("university", e.university());
                    m.put("year", e.year());
                    m.put("admissionsUrl", e.admissionsUrl());
                    m.put("guidePageUrl", e.guidePageUrl());
                    m.put("resultsPageUrl", e.resultsPageUrl());
                    m.put("officialPdfs", e.safePdfs());
                    m.put("sourceUrl", e.sourceUrl());
                    m.put("csatMinimum", e.csatMinimum());
                    m.put("susiReflection", e.susiReflection());
                    m.put("jeongsiReflection", e.jeongsiReflection());
                    m.put("susiSelectiveHold", e.susiSelectiveHold());
                    m.put("susiHoldReason", e.susiHoldReason());
                    m.put("jeongsiSelectiveHold", e.jeongsiSelectiveHold());
                    m.put("jeongsiHoldReason", e.jeongsiHoldReason());
                    return m;
                })
                .orElseGet(() -> java.util.Map.of("available", false, "universityId", id));
    }
    @GetMapping("/regions")
    public java.util.List<String> regions() { return universityService.regions(); }

    @GetMapping
    public UniversityPageResponse list(
            @RequestParam(required = false, name = "q") String query,
            @RequestParam(required = false) String region,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return universityService.findActiveUniversities(query, region, page, size);
    }
}
