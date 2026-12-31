#!/usr/bin/env python3
"""Generate INSERT-only psql input for the verified 2025 admission edition.

    set -o pipefail
    python3 scripts/import_admissions_2025.py | psql -X -v ON_ERROR_STOP=1

The default runs all checks and rolls back, without advancing any sequence.
Use --commit only for the reviewed input. This program never opens a database.
"""
import argparse
import json
import re
import sys
from decimal import Decimal, InvalidOperation
from pathlib import Path
from urllib.parse import urlsplit


DEFAULT_DIR = Path(__file__).resolve().parents[1] / "backend/src/main/resources/admissions/2025"
HEADER = "uid school unit campus phase track name group quota ratio applicants type url locator metrics units".split()
LIMITS = {"school": 150, "unit": 200, "campus": 150, "track": 100, "name": 200,
          "group": 30, "url": 1000, "locator": 300}
PORTALS = {"ADIGA": "www.adiga.kr", "PROCOLLEGE": "www.procollege.kr"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def unique_object(pairs):
    obj = {}
    for k, v in pairs:
        require(k not in obj, f"repeated JSON key {k!r}")
        obj[k] = v
    return obj


def scores(raw, labels):
    values = json.loads(raw, parse_float=Decimal, parse_int=Decimal, object_pairs_hook=unique_object)
    units = json.loads(labels, object_pairs_hook=unique_object)
    require(isinstance(values, dict) and values and isinstance(units, dict)
            and values.keys() == units.keys(), "expected identical, nonempty metric and unit keys")
    for code, value in values.items():
        require(re.fullmatch(r"[A-Z][A-Z0-9_]{0,99}", code), f"invalid code {code!r}")
        unit = units[code]
        require(isinstance(value, Decimal) and value.is_finite()
                and 0 < value < 1_000_000_000 and value.as_tuple().exponent >= -5,
                f"{code}: expected positive numeric(14,5)")
        require(unit in ("등급", "백분위", "점"), f"{code}: unsupported unit")
        if "PERCENTILE" in code:
            require(unit == "백분위", f"{code}: expected 백분위")
        elif "GRADE" in code or code.startswith("COLLEGE_STUDENT_"):
            require(unit == "등급", f"{code}: expected 등급")
        elif "SCORE" in code:
            require(unit == "점", f"{code}: expected 점")
        elif not re.fullmatch(r"COLLEGE_CSAT_(AVERAGE|MINIMUM)", code):
            raise ValueError(f"unrecognized metric {code!r}")
        if unit == "등급":
            require(1 <= value <= 9, f"{code}: invalid grade")
        if unit == "백분위":
            require(value <= 100, f"{code}: invalid percentile")
    return len(values)


def source(kind, url):
    link = urlsplit(url)
    host = link.hostname or ""
    require(url.startswith("https://") and link.scheme == "https" and link.netloc.lower() == host and host
            and not re.search(r"[\s\\]", url), "expected an HTTPS source without credentials")
    if kind == "UNIVERSITY":
        require(host in ("portal.jnue.kr", "admissions.handong.edu", "ipsi.dongguk.edu") or re.fullmatch(r"(?:[a-z0-9-]+\.)+ac\.kr", host),
                f"unrecognized university host {host!r}")
    else:
        require(PORTALS.get(kind) == host, f"invalid source type or domain {kind!r} {host!r}")


def copy_field(value):
    # COPY ... FROM STDIN text mode, not SQL interpolation. Never interpret a
    # backslash supplied by a source as NULL, end-of-copy or a psql command.
    return r"\N" if value is None else value.replace("\\", "\\\\")


def parse(fields, names, keys):
    require(len(fields) == len(HEADER), f"expected 16 columns, got {len(fields)}")
    row = dict(zip(HEADER, fields))
    for k in LIMITS:
        require(len(row[k]) <= LIMITS[k] and row[k] == row[k].strip(), f"invalid length or whitespace in {k}")
    for k in ("school", "unit", "track", "url", "locator"):
        require(row[k], f"missing {k}")
    uid = row["uid"]
    require(re.fullmatch(r"[1-9][0-9]{0,18}", uid) and int(uid) < 2**63, "invalid uid")
    require(names.setdefault(uid, row["school"]) == row["school"], "uid has conflicting school names")
    require(row["phase"] in ("SUSI", "JEONGSI"), "invalid phase")
    source(row["type"], row["url"])
    for k in ("quota", "applicants"):
        if row[k]:
            require(re.fullmatch(r"[0-9]{1,10}", row[k]) and int(row[k]) < 2**31, f"invalid {k}")
    if row["ratio"]:
        require(re.fullmatch(r"[0-9]{1,7}(?:\.[0-9]{1,3})?", row["ratio"]), "invalid ratio")
    for k in ("quota", "applicants", "ratio"):
        row[k] = row[k] or None
    n = scores(row["metrics"], row["units"])
    key = tuple("".join(row[k].split()) for k in ("uid", "unit", "campus", "phase", "track", "name", "group"))
    require(key not in keys, f"duplicate admission key {key!r}")
    keys.add(key)
    return "\t".join(copy_field(row[k]) for k in HEADER), n


def load(folder):
    lines, names, keys, count = [], {}, set(), 0
    for file in sorted(folder.glob("*.tsv")):
        blob = file.read_bytes()
        require(b"\r" not in blob, f"{file.name}: expected LF line endings")
        rows = blob.decode("utf-8").removesuffix("\n").split("\n")
        require(len(rows) > 1 and rows[0] == "\t".join(HEADER), f"{file.name}: wrong header or empty file")
        for number, raw in enumerate(rows[1:], 2):
            try:
                require(not re.search(r"[\x00-\x08\x0b-\x1f\x7f]", raw), "unexpected control character")
                line, n = parse(raw.split("\t"), names, keys)
            except (ValueError, InvalidOperation) as exc:
                raise ValueError(f"{file.name}:{number}: {exc}") from exc
            lines.append(line)
            count += n
    require(lines, f"no TSV results under {folder}")
    return "\n".join(lines), len(lines), len(names), count


def identity(table, column, commit):
    # PostgreSQL sequences are not transactional. Rehearsals allocate explicit
    # ephemeral IDs instead of using nextval, currval or rewinding with setval.
    if commit:
        return f"nextval(pg_get_serial_sequence('public.{table}', '{column}')::regclass)"
    return f"(SELECT coalesce(max({column}),0) FROM public.{table}) + row_number() OVER ()"


def render(data, rows, schools, metrics, commit):
    unit_id = identity("recruitment_units", "recruitment_unit_id", commit)
    source_id = identity("admission_sources", "source_id", commit)
    result_id = identity("admission_results", "result_id", commit)
    metric_id = identity("admission_metrics", "metric_id", commit)
    return rf"""\set ON_ERROR_STOP on
\encoding UTF8
BEGIN ISOLATION LEVEL SERIALIZABLE;
SET LOCAL search_path = pg_catalog, pg_temp;
SET LOCAL lock_timeout = '10s';
DO $guard$
BEGIN
    IF NOT pg_try_advisory_xact_lock(2025, 41525) THEN
        RAISE EXCEPTION 'Another 2025 import holds the transaction lock';
    END IF;
    IF EXISTS (SELECT 1 FROM public.admission_results WHERE admission_year = 2025)
       OR EXISTS (SELECT 1 FROM public.admission_sources WHERE admission_year = 2025)
       OR EXISTS (SELECT 1 FROM public.admission_aggregates WHERE admission_year = 2025) THEN
        RAISE EXCEPTION '2025 data already exists. No changes made';
    END IF;
END
$guard$;

CREATE TEMP TABLE incoming (
    uid bigint NOT NULL, school text NOT NULL, dept text NOT NULL, campus text NOT NULL,
    phase text NOT NULL CHECK (phase IN ('SUSI','JEONGSI')),
    track text NOT NULL, selection text NOT NULL, grp text NOT NULL,
    quota integer CHECK (quota >= 0), ratio numeric(10,3) CHECK (ratio >= 0),
    applicants integer CHECK (applicants >= 0),
    kind text NOT NULL CHECK (kind IN ('ADIGA','PROCOLLEGE','UNIVERSITY')),
    link text NOT NULL CHECK (link LIKE 'https://%'), locator text NOT NULL CHECK (locator <> ''),
    scores jsonb NOT NULL, units jsonb NOT NULL
) ON COMMIT DROP;
COPY pg_temp.incoming FROM STDIN;
{data}
\.
CREATE TEMP TABLE normalized ON COMMIT DROP AS
SELECT i.*, regexp_replace(dept, '[[:space:]]+', '', 'g') AS uk,
       regexp_replace(campus, '[[:space:]]+', '', 'g') AS ck
FROM incoming i;
CREATE UNIQUE INDEX ON normalized (uid, uk, ck, phase, track, selection, grp);
ANALYZE normalized;

DO $validate$
DECLARE bad record;
BEGIN
    IF (SELECT count(*) FROM normalized) <> {rows}
       OR (SELECT count(DISTINCT uid) FROM normalized) <> {schools} THEN
        RAISE EXCEPTION 'Unexpected number of results or schools';
    END IF;
    SELECT DISTINCT i.uid, i.school INTO bad FROM normalized i
    LEFT JOIN public.universities u ON u.university_id = i.uid AND u.name = i.school
    WHERE u.university_id IS NULL LIMIT 1;
    IF FOUND THEN RAISE EXCEPTION 'Unknown university or name mismatch: % %', bad.uid, bad.school; END IF;
    IF EXISTS (SELECT 1 FROM normalized GROUP BY uid,uk
               HAVING count(DISTINCT ck) > 1 AND bool_or(ck = '')) THEN
        RAISE EXCEPTION 'Both specified and unspecified campus for one department';
    END IF;
END
$validate$;

-- A named campus must resolve exactly once inside the given university.
-- An unqualified unit can match at most one catalog entry. An unspecified
-- campus on a new department stays NULL, never a guessed primary campus.
CREATE TEMP TABLE candidates ON COMMIT DROP AS
WITH wanted AS (
    SELECT uid, uk, ck, min(dept) AS dept FROM normalized GROUP BY uid, uk, ck
), campuses AS (
    SELECT university_id AS uid, regexp_replace(campus_name,'[[:space:]]+','','g') AS ck,
           min(campus_id) AS cid, count(*) AS n
    FROM public.university_campuses GROUP BY 1,2
), catalog AS (
    SELECT u.university_id AS uid, regexp_replace(u.name,'[[:space:]]+','','g') AS uk,
           u.recruitment_unit_id AS id, u.campus_id, u.is_active, c.campus_id AS checked_id
    FROM public.recruitment_units u
    LEFT JOIN public.university_campuses c
      ON c.campus_id = u.campus_id AND c.university_id = u.university_id
)
SELECT w.*, min(u.id) AS old_id, coalesce(min(u.campus_id), c.cid) AS campus_id,
       (w.ck <> '' AND coalesce(c.n,0) <> 1)
       OR count(u.id) > 1
       OR coalesce(bool_or(NOT u.is_active OR u.campus_id IS DISTINCT FROM u.checked_id
                           OR (w.ck <> '' AND u.campus_id IS NULL))
                   FILTER (WHERE u.id IS NOT NULL), false) AS ambiguous
FROM wanted w
LEFT JOIN campuses c ON w.ck <> '' AND c.uid = w.uid AND c.ck = w.ck
LEFT JOIN catalog u ON u.uid = w.uid AND u.uk = w.uk
                  AND (w.ck = '' OR u.campus_id IS NULL OR u.campus_id = c.cid)
GROUP BY w.uid, w.uk, w.ck, w.dept, c.cid, c.n;
DO $campus$
DECLARE bad record;
BEGIN
    SELECT * INTO bad FROM candidates WHERE ambiguous LIMIT 1;
    IF FOUND THEN
        RAISE EXCEPTION 'Ambiguous, inactive or unknown campus/unit: uid=% unit=% campus=%',
            bad.uid, bad.dept, bad.ck;
    END IF;
END
$campus$;

CREATE TEMP TABLE matched_units ON COMMIT DROP AS
SELECT uid, uk, ck, dept, campus_id, old_id IS NULL AS is_new,
       coalesce(old_id, {unit_id}) AS unit_id
FROM candidates;
CREATE UNIQUE INDEX ON matched_units (uid,uk,ck);
CREATE UNIQUE INDEX ON matched_units (unit_id);
INSERT INTO public.recruitment_units
    (recruitment_unit_id, name, college_name, is_active, campus_id, university_id)
SELECT unit_id, dept, '', true, campus_id, uid FROM matched_units WHERE is_new;

CREATE TEMP TABLE sources_25 ON COMMIT DROP AS
SELECT s.*, {source_id} AS sid,
       encode(sha256(convert_to(jsonb_build_array(2025,uid,kind,link,locator)::text,'UTF8')), 'hex') AS checksum
FROM (SELECT DISTINCT uid,kind,link,locator FROM normalized) s;
INSERT INTO public.admission_sources
    (source_id, admission_year, university_id, source_type, source_url, document_title, collected_at, checksum)
SELECT sid, 2025, uid, kind, link, locator, current_timestamp, checksum FROM sources_25;

CREATE TEMP TABLE results_25 ON COMMIT DROP AS
SELECT {result_id} AS rid, i.uid, u.unit_id, s.sid, i.phase, i.track, i.selection, i.grp,
       i.quota, i.applicants, i.ratio, i.scores, i.units
FROM normalized i
JOIN matched_units u USING (uid,uk,ck)
JOIN sources_25 s USING (uid,kind,link,locator);
CREATE UNIQUE INDEX ON results_25 (unit_id, phase, track, selection, grp);
INSERT INTO public.admission_results
    (result_id, admission_year, university_id, recruitment_unit_id, source_id,
     admission_phase, selection_category, selection_name, recruitment_group,
     recruitment_count, applicant_count, competition_rate)
SELECT rid, 2025, uid, unit_id, sid, phase, track, selection, grp, quota, applicants, ratio
FROM results_25;

CREATE TEMP TABLE metrics_25 ON COMMIT DROP AS
SELECT {metric_id} AS mid, r.rid, v.key AS code, r.units ->> v.key AS unit, v.value::numeric AS score
FROM results_25 r CROSS JOIN LATERAL jsonb_each_text(r.scores) v;
INSERT INTO public.admission_metrics(metric_id, result_id, metric_code, unit, value)
SELECT mid, rid, code, unit, score FROM metrics_25;

-- Compare source identities, campus ownership, nullable counts and every
-- unrounded score to the staged input before allowing the transaction to end.
SET CONSTRAINTS ALL IMMEDIATE;
DO $verify$
BEGIN
    IF (SELECT count(*) FROM public.admission_sources WHERE admission_year = 2025)
          <> (SELECT count(*) FROM sources_25)
       OR EXISTS (
           SELECT 1 FROM sources_25 i LEFT JOIN public.admission_sources s
             ON s.source_id = i.sid AND s.admission_year = 2025 AND s.university_id = i.uid
            AND s.source_type = i.kind AND s.source_url = i.link
            AND s.document_title = i.locator AND s.checksum = i.checksum
           WHERE s.source_id IS NULL
       ) OR EXISTS (
           SELECT 1 FROM matched_units i LEFT JOIN public.recruitment_units u
             ON u.recruitment_unit_id = i.unit_id AND u.university_id = i.uid AND u.is_active
            AND u.campus_id IS NOT DISTINCT FROM i.campus_id
            AND regexp_replace(u.name,'[[:space:]]+','','g') = i.uk
           WHERE u.recruitment_unit_id IS NULL
       ) THEN RAISE EXCEPTION 'Source or unit verification failed';
    END IF;
    IF (SELECT count(*) FROM public.admission_results WHERE admission_year = 2025) <> {rows}
       OR (SELECT count(*) FROM results_25 i JOIN public.admission_results r
             ON r.result_id = i.rid AND r.admission_year = 2025 AND r.university_id = i.uid
            AND r.recruitment_unit_id = i.unit_id AND r.source_id = i.sid
            AND (r.admission_phase,r.selection_category,r.selection_name,r.recruitment_group)
                = (i.phase,i.track,i.selection,i.grp)
            AND (r.recruitment_count,r.applicant_count,r.competition_rate)
                IS NOT DISTINCT FROM (i.quota,i.applicants,i.ratio)) <> {rows}
       OR (SELECT count(*) FROM public.admission_metrics m
           JOIN public.admission_results r USING (result_id) WHERE r.admission_year = 2025) <> {metrics}
       OR (SELECT count(*) FROM metrics_25 i JOIN public.admission_metrics m
             ON m.metric_id = i.mid AND m.result_id = i.rid AND m.metric_code = i.code
            AND m.unit = i.unit AND m.value = i.score
           WHERE i.score > 0 AND (i.unit = '점' OR (i.unit = '등급' AND i.score BETWEEN 1 AND 9)
                  OR (i.unit = '백분위' AND i.score <= 100))) <> {metrics}
    THEN RAISE EXCEPTION '2025 result or metric count/value verification failed';
    END IF;
END
$verify$;
SELECT 2025 AS year, count(DISTINCT uid) AS schools, count(*) AS results,
       (SELECT count(*) FROM metrics_25) AS metrics, (SELECT count(*) FROM sources_25) AS sources,
       (SELECT count(*) FROM matched_units WHERE is_new) AS new_units
FROM results_25;
{"COMMIT" if commit else "ROLLBACK"};
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--input-dir", type=Path, default=DEFAULT_DIR, help="directory of UTF-8 TSV files")
    parser.add_argument("--commit", action="store_true", help="emit COMMIT instead of the default ROLLBACK")
    parser.add_argument("--expected-rows", type=int)
    parser.add_argument("--expected-schools", type=int)
    parser.add_argument("--expected-metrics", type=int)
    args = parser.parse_args()
    try:
        data, rows, schools, metrics = load(args.input_dir)
        for label, expected, actual in (("rows", args.expected_rows, rows),
                                        ("schools", args.expected_schools, schools),
                                        ("metrics", args.expected_metrics, metrics)):
            require(expected is None or expected == actual, f"expected {expected} {label}, found {actual}")
        sql = render(data, rows, schools, metrics, args.commit)
    except (ValueError, OSError) as exc:
        parser.error(str(exc))
    sys.stdout.buffer.write(sql.encode("utf-8"))


if __name__ == "__main__":
    main()
