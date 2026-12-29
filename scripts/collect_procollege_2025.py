#!/usr/bin/env python3
"""Read 2025 admissions results from the public Korean junior-college portal.

Python 3.10+, standard library. From the repository root:
    python scripts/collect_procollege_2025.py --out work/college25

The raw/ directory is a resumable snapshot. Use a fresh --out directory to
refresh it. --offline reads a complete local snapshot without network access.
No logins, browser cookies, database access or automatic publication.
The 2026 catalogue supplies identifiers only, never scores or admission units.
"""

import argparse
import collections
import concurrent.futures
import hashlib
import html
import json
import re
import threading
import time
import urllib.error
import urllib.request
import urllib.robotparser
from pathlib import Path

SITE = "https://www.procollege.kr"
BASE = SITE + "/web/entrance/webEntrancePreResult.do?sel_1=2025&pageUnit=100&pageIndex="
CATALOG = Path(__file__).resolve().parents[1] / "backend/src/main/resources/adiga-admission-criteria-2026.json"
HEAD = ("지역", "대학명", "모집시기", "전공명", "모집시기별입학정원", "주/야", "전형구분",
        "점수산출기준", "경쟁률", "합격자평균", "합격자최저") + ("수능", "학생부") * 3
PHASES = {"수시1차": "수시", "수시2차": "수시", "정시모집": "정시"}
# Match the portal region to the city in the university campus directory.
CAMPUSES = {
    ("대경대학교", "경기"): "남양주", ("대경대학교", "경북"): "경산",
    ("서영대학교", "경기"): "파주", ("서영대학교", "광주"): "광주",
}
# Do not assign historical junior-college results to a successor university.
HOLD = {"경남도립거창대학", "경남도립남해대학", "인천재능대학교"}


def clean(cell):
    return " ".join(html.unescape(re.sub("<[^>]+>", "", cell)).split())


def parse_page(content, page):
    doc = re.sub(r"<!--.*?-->", "", content.decode("utf-8"), flags=re.S)
    if not re.search(r'자료는\s*"\s*2025\s*"\s*조회', doc):
        raise ValueError(f"{page}: 2025학년도 표기 확인 불가")
    nav = doc.split('class="pagingWrap"', 1)[-1].split("</div>", 1)[0]
    if f'<strong class="on">{page}</strong>' not in nav:
        raise ValueError(f"{page}: 페이지 번호 불일치")
    total = max([page] + [int(i) for i in re.findall(r"fn_linkPage\((\d+)\)", nav)])
    table = doc.split("<caption>전년도 입시결과 보기</caption>", 1)[-1].split("</table>", 1)[0]
    headings = re.findall(r"<th\b[^>]*>(.*?)</th>", table, re.S)
    if tuple(clean(t).replace(" ", "") for t in headings) != HEAD:
        raise ValueError(f"{page}: 표 머리글 변경")
    body = table.split("<tbody>", 1)[-1]
    rows = []
    for index, line in enumerate(re.findall(r"<tr\b[^>]*>(.*?)</tr>", body, re.S), 1):
        cells = [clean(t) for t in re.findall(r"<td\b[^>]*>(.*?)</td>", line, re.S)]
        code = re.search(r"fn_goLink\(2,\s*'(\d+)'", line)
        rows.append((page, index, code[1] if code else "", cells))
    if not 1 <= len(rows) <= 100 or (page < total and len(rows) != 100):
        raise ValueError(f"{page}: 결과 행 누락")
    return total, rows


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def fetch(url):
    for attempt in range(3):
        try:
            with urllib.request.build_opener(NoRedirect()).open(url, timeout=35) as response:
                if response.status != 200:
                    raise ValueError(f"HTTP {response.status}: {url}")
                return response.read()
        except urllib.error.HTTPError:
            raise
        except (TimeoutError, urllib.error.URLError):
            if attempt == 2:
                raise
            time.sleep(3 * (1 + attempt))


def crawl(folder, offline):
    folder.mkdir(parents=True, exist_ok=True)
    if not offline:
        robots = urllib.robotparser.RobotFileParser()
        robots.parse(fetch(SITE + "/robots.txt").decode("utf-8-sig").splitlines())
        if not robots.can_fetch("*", BASE + "1"):
            raise RuntimeError("전문대학포털 자동 수집 제한")
    lock = threading.Lock()
    stopped = threading.Event()
    last = 0.0

    def load(page):
        nonlocal last
        url = BASE + str(page)
        filename = folder / f"{page:03}.html"
        if filename.is_file():
            content = filename.read_bytes()
        else:
            if offline:
                raise FileNotFoundError(filename)
            with lock:
                if stopped.is_set():
                    raise RuntimeError("수집 중단")
                time.sleep(max(0, last + 0.8 - time.monotonic()))
                last = time.monotonic()
            try:
                content = fetch(url)
            except (OSError, urllib.error.URLError):
                stopped.set()
                raise
        total, rows = parse_page(content, page)
        if not filename.exists():
            tmp = filename.with_suffix(".part")
            tmp.write_bytes(content)
            tmp.replace(filename)
        info = dict(page=page, url=url, rows=len(rows), sha256=hashlib.sha256(content).hexdigest())
        return total, rows, info

    total, rows, first = load(1)
    if not 2 <= total <= 300:
        raise ValueError(f"페이지 수 확인 필요: {total}")
    sources = [first]
    print(f"2025학년도 {total}쪽", flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        try:
            for n, page_rows, source in pool.map(load, range(2, total + 1)):
                if n != total:
                    raise ValueError("수집 중 총 페이지 수 변경")
                rows.extend(page_rows)
                sources.append(source)
                if source["page"] % 10 == 0:
                    print(f"{source['page']}/{total}", flush=True)
        finally:
            stopped.set()
    return rows, sources


def number(s):
    if s in ("", "-", "–", "―"):
        return None
    if not re.fullmatch(r"(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\.[0-9]+)?", s):
        raise ValueError("숫자 형식 확인 필요")
    value = float(s.replace(",", ""))
    if not value:
        return None
    return int(value) if value.is_integer() else value


def extract(record, catalogue, locations):
    page, index, code, cells = record
    if len(cells) != 15 or not code:
        return None, ["원문 열 수 또는 대학코드 확인 불가"]
    region, name, phase, dept, count, day, category, detail, csat, student, rate, ca, sa, cm, sm = cells
    reasons = []
    if not all((region, name, dept, detail)) or phase not in PHASES or day not in ("주간", "야간"):
        return None, ["모집시기·모집단위 확인 필요"]
    if category not in ("일반전형", "특별전형") or (category == "일반전형") != (category == detail):
        return None, ["전형 구분 확인 필요"]
    if name in HOLD or len(catalogue.get(name, ())) != 1:
        reasons.append("대학 통합·교명 변경 또는 대학 ID 확인 필요")
    campus = CAMPUSES.get((name, region))
    if len(locations[name]) > 1 and not campus:
        reasons.append("캠퍼스 구분 필요")
    if reasons:
        return None, reasons
    quota = number(count)
    if quota is not None and not isinstance(quota, int):
        return None, ["입학정원 확인 필요"]
    metrics, units = {}, {}
    for kind, unit, avg, low in (("STUDENT", student, sa, sm), ("CSAT", csat, ca, cm)):
        average, minimum = number(avg), number(low)
        observed = [v for v in (average, minimum) if v is not None]
        if not observed:
            continue
        if unit not in ("등급", "백분위"):
            reasons.append(kind + " 산출기준 미표기")
            continue
        if unit == "등급" and not 1 <= min(observed) <= max(observed) <= 9:
            reasons.append(kind + " 등급 범위 초과")
            continue
        if unit == "백분위" and (max(observed) > 100 or max(observed) <= 9):
            reasons.append(kind + " 백분위 단위 검토")
            continue
        if average is not None and minimum is not None:
            if (unit == "등급" and average > minimum) or (unit == "백분위" and average < minimum):
                reasons.append(kind + " 평균·최저 역전")
                continue
        for key, value in [("AVERAGE", average), ("MINIMUM", minimum)]:
            if value is not None:
                metric = f"COLLEGE_{kind}_{key}"
                metrics[metric], units[metric] = value, unit
    if not metrics:
        return None, reasons or ["공개 점수 없음 또는 0"]
    row = dict(
        unvCd=code, universityId=catalogue[name][0], university=name, campus=campus,
        region=region, admissionYear=2025, phase=PHASES[phase], track=category,
        selection=None if category == detail else detail, group=f"{phase} · {day}",
        unit=dept, quota=quota, ratio=number(rate), applicants=None, registered=None,
        waitlistRank=None, extraCount=None, scoreMax=None, metrics=metrics, metricUnits=units,
        sourceType="PROCOLLEGE", sourceUrl=BASE + str(page),
        locator=f"전문대학포털 2025 {page}쪽 {index}행 {region} {phase} {day} 합격자 평균·최저",
    )
    return row, reasons


def write(path, data):
    tmp = path.with_suffix(".part")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    tmp.replace(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("work/college25"))
    parser.add_argument("--catalog", type=Path, default=CATALOG)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    catalogue = collections.defaultdict(list)
    for entry in json.loads(args.catalog.read_text(encoding="utf-8-sig")):
        if entry["year"] == 2026 and not entry.get("unvCd"):
            catalogue[entry["university"]].append(entry["universityId"])
    if not catalogue:
        raise ValueError("대학 식별자 목록이 비어 있습니다")
    raw, sources = crawl(args.out / "raw", args.offline)
    places = collections.defaultdict(set)
    for _, _, code, cells in raw:
        if code and len(cells) == 15:
            places[cells[1]].add((code, cells[0]))
    review, groups = [], collections.defaultdict(list)
    for record in raw:
        page, index, code, cells = record
        try:
            row, reasons = extract(record, catalogue, places)
        except ValueError as exc:
            row, reasons = None, [str(exc)]
        if reasons:
            review.append(dict(page=page, index=index, code=code, cells=cells, reasons=reasons,
                               sourceUrl=BASE + str(page), partial=row is not None))
        if row:
            key = tuple(row[field] for field in (
                "universityId", "campus", "phase", "track", "selection", "group", "unit"))
            groups[key].append(row)
    rows = []
    for variants in groups.values():
        if len(variants) == 1:
            rows.extend(variants)
        else:
            for item in variants:
                review.append(dict(row=item, reasons=["동일 전형·모집단위 중복"], partial=False))
    if not rows:
        raise ValueError("유효 성적 자료 없음")
    if len(raw) != len(rows) + sum(not x["partial"] for x in review):
        raise ValueError("검수 내역 합계 불일치")
    summary = dict(
        year=2025, pages=len(sources), sourceRows=len(raw), sourceSchools=len(places),
        rows=len(rows), schools=len({x["universityId"] for x in rows}),
        phases=dict(collections.Counter(x["phase"] for x in rows)),
        metrics=sum(len(x["metrics"]) for x in rows),
        byMetricUnit=dict(collections.Counter(
            f"{k}:{v}" for x in rows for k, v in x["metricUnits"].items())),
        excluded=len(raw) - len(rows), partial=sum(x["partial"] for x in review),
        reasonCounts=dict(collections.Counter(reason for x in review for reason in x["reasons"])),
        unmatched=sorted(set(places) - {x["university"] for x in rows}),
    )
    for key, value in [("sources", sources), ("review", review), ("rows", rows), ("summary", summary)]:
        write(args.out / f"{key}.json", value)
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main()
