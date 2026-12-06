package com.kunirank.api.member.controller;

import com.kunirank.api.member.security.MemberSecurityStore;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Anonymous 4-button portfolio prediction vote ("몇 승 예상?") backed by
 * kunirank_member_limits so zero schema DDL changes are required in production.
 */
@RestController
@RequestMapping("/api/v1/member/portfolio/reactions")
public class PortfolioReactionController {
    private static final List<String> CHOICES = List.of("ALL_PASS", "SAFE_TWO", "BALANCED", "PRAY");

    public record VoteRequest(String sig, String choice, String voter) {}
    public record SummaryResponse(String sig, Map<String, Integer> counts, int total, String myChoice) {}

    private final JdbcTemplate jdbc;
    private final MemberSecurityStore store;

    public PortfolioReactionController(JdbcTemplate jdbc, MemberSecurityStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    @GetMapping
    public SummaryResponse get(
            @RequestParam String sig,
            @RequestParam(required = false) String voter
    ) {
        String cleanSig = validateSig(sig);
        return readSummary(cleanSig, cleanVoter(voter));
    }

    @PostMapping
    public SummaryResponse vote(@RequestBody VoteRequest body) {
        if (body == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "잘못된 요청입니다.");
        String cleanSig = validateSig(body.sig());
        String choice = body.choice() == null ? "" : body.choice().strip().toUpperCase(Locale.ROOT);
        if (!CHOICES.contains(choice)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "지원하지 않는 투표 항목입니다.");
        }
        String voter = cleanVoter(body.voter());
        if (voter == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효하지 않은 클라이언트 키입니다.");
        }
        // Global rate limit per voter across all portfolios (30 votes / 10 min)
        if (!store.attempt("pr_rate:" + voter, 30, 600)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요.");
        }
        // 1 vote per (portfolio sig, voter) for 60 days
        boolean firstVote = store.attempt("pr_once:" + cleanSig + ":" + voter, 1, 86400 * 60);
        if (firstVote) {
            int choiceIdx = CHOICES.indexOf(choice) + 1;
            jdbc.update("""
                INSERT INTO kunirank_member_limits(bucket_key, attempts, expires_at)
                VALUES (?, 1, CURRENT_TIMESTAMP + interval '180 days')
                ON CONFLICT(bucket_key) DO UPDATE SET
                  attempts = CASE WHEN kunirank_member_limits.expires_at <= CURRENT_TIMESTAMP
                             THEN 1 ELSE kunirank_member_limits.attempts + 1 END,
                  expires_at = EXCLUDED.expires_at
                """, countBucket(cleanSig, choice));
            jdbc.update("""
                INSERT INTO kunirank_member_limits(bucket_key, attempts, expires_at)
                VALUES (?, ?, CURRENT_TIMESTAMP + interval '60 days')
                ON CONFLICT(bucket_key) DO UPDATE SET
                  attempts = EXCLUDED.attempts,
                  expires_at = EXCLUDED.expires_at
                """, voterChoiceBucket(cleanSig, voter), choiceIdx);
        }
        return readSummary(cleanSig, voter);
    }

    private SummaryResponse readSummary(String sig, String voter) {
        Map<String, String> bucketToChoice = new LinkedHashMap<>();
        for (String c : CHOICES) {
            bucketToChoice.put(countBucket(sig, c), c);
        }
        String voterBucket = voter != null ? voterChoiceBucket(sig, voter) : null;
        List<String> keys = new ArrayList<>(bucketToChoice.keySet());
        if (voterBucket != null) keys.add(voterBucket);

        String placeholders = String.join(",", Collections.nCopies(keys.size(), "?"));
        Map<String, Integer> counts = new LinkedHashMap<>();
        CHOICES.forEach(c -> counts.put(c, 0));
        final String[] myChoice = {null};

        jdbc.query(
                "SELECT bucket_key, attempts FROM kunirank_member_limits WHERE bucket_key IN (" + placeholders + ") AND expires_at > CURRENT_TIMESTAMP",
                rs -> {
                    String k = rs.getString(1);
                    int v = rs.getInt(2);
                    String mapped = bucketToChoice.get(k);
                    if (mapped != null) {
                        counts.put(mapped, Math.max(0, v));
                    } else if (k.equals(voterBucket) && v >= 1 && v <= CHOICES.size()) {
                        myChoice[0] = CHOICES.get(v - 1);
                    }
                },
                keys.toArray()
        );
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        return new SummaryResponse(sig, counts, total, myChoice[0]);
    }

    private static String countBucket(String sig, String choice) {
        return MemberSecurityStore.hash("pr_cnt:" + sig + ":" + choice);
    }

    private static String voterChoiceBucket(String sig, String voter) {
        return MemberSecurityStore.hash("pr_vc:" + sig + ":" + voter);
    }

    private static String validateSig(String sig) {
        if (sig == null || !sig.matches("[A-Za-z0-9_-]{4,80}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "조합 식별자가 올바르지 않습니다.");
        }
        return sig;
    }

    private static String cleanVoter(String voter) {
        if (voter == null || !voter.matches("[a-f0-9]{16,64}")) return null;
        return voter;
    }
}
