"""Offline stage 14 worksheet. No network calls or account information."""
import argparse
import csv
from math import ceil
from pathlib import Path

KINDS = {"first": 5, "reconnect": 20, "recover": 5}
CHECKS = "auth pack chunk move chat interact dimension saved ordered unique stable".split()
FIELDS = ["session", "result", "cache", "start_ms", "ready_ms", "end_ms",
          "rtt_ms", "jitter_ms", "sent", "lost", *CHECKS]


def schedule():
    yield "LAN-01", ("LAN", "baseline")
    for line in ("A", "B"):
        for kind, count in KINDS.items():
            for n in range(1, count + 1):
                yield f"{line}-{kind}-{n:02}", (line, kind)


def template(path):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("x", newline="", encoding="utf-8-sig") as output:
        writer = csv.DictWriter(output, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows({"session": key} for key, _ in schedule())


def p95(values):
    return sorted(values)[ceil(len(values) * .95) - 1] if values else None


def evaluate(path):
    expected = dict(schedule())
    passed, failed, seen = {}, [], set()
    with path.open(newline="", encoding="utf-8-sig") as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != FIELDS:
            raise ValueError("CSV 헤더 불일치")
        for number, row in enumerate(reader, 2):
            key = row["session"]
            if None in row or None in row.values() or key not in expected or key in seen:
                raise ValueError(f"{number}행 열 개수 또는 세션 ID 오류")
            seen.add(key)
            if not any(row[f] for f in FIELDS[1:]):
                continue
            if row["result"] == "fail":
                failed.append(key)
                continue
            if row["result"] != "ok" or row["cache"] not in ("cold", "warm"):
                raise ValueError(f"{key} 결과 또는 캐시 구분 누락")
            if any(row[f] not in ("0", "1") for f in CHECKS):
                raise ValueError(f"{key} 기능 검사값 오류")
            if any(not row[f].isascii() or not row[f].isdecimal() for f in FIELDS[3:10]):
                raise ValueError(f"{key} 측정값은 음이 아닌 정수여야 함")
            start, ready, end, rtt, jitter, sent, lost = (int(row[f]) for f in FIELDS[3:10])
            if not start < ready <= end or sent == 0 or lost > sent:
                raise ValueError(f"{key} 시간 순서 또는 손실 수 오류")
            if any(row[f] == "0" for f in CHECKS):
                failed.append(key)
                continue
            line, kind = expected[key]
            passed[key] = dict(line=line, kind=kind, cache=row["cache"], start=start, duration=ready-start,
                               ready=ready, end=end, rtt=rtt, jitter=jitter, sent=sent, lost=lost)

    if seen != expected.keys():
        raise ValueError("세션 행 누락. 미실행 행은 ID만 남기세요.")
    missing = len(expected) - len(passed) - len(failed)
    print(f"내부 기준 성공 {int('LAN-01' in passed)}/1, 미실행 {missing}/61, 실패 {len(failed)}")
    if "LAN-01" in passed:
        lan = passed["LAN-01"]
        print(f"LAN {lan['cache']} 접속 {lan['duration']}ms RTT {lan['rtt']}ms "
              f"지터 {lan['jitter']}ms 손실 {lan['lost']/lan['sent']:.2%}")
    if failed:
        print("실패 세션", *failed)
    status = "FAIL" if failed else "PENDING" if missing else "PASS"
    groups = {line: [s for s in passed.values() if s["line"] == line] for line in ("A", "B")}
    for line, rows in groups.items():
        ordered = sorted(rows, key=lambda s: s["start"])
        if any(a["end"] > b["start"] for a, b in zip(ordered, ordered[1:])):
            raise ValueError(f"{line} 동일 회선의 시험 세션 시간 중복")
        counts = [f"{kind} {sum(s['kind'] == kind for s in rows)}/{n}" for kind, n in KINDS.items()]
        print(line, *counts)
        for kind in KINDS:
            for cache in ("cold", "warm"):
                samples = [s for s in rows if s["kind"] == kind and s["cache"] == cache]
                if not samples:
                    continue
                delay = p95([s["duration"] for s in samples])
                loss = sum(s["lost"] for s in samples) / sum(s["sent"] for s in samples)
                print(f"  {kind} {cache} n={len(samples)} 접속 p95={delay}ms "
                      f"RTT p95={p95([s['rtt'] for s in samples])}ms "
                      f"지터 p95={p95([s['jitter'] for s in samples])}ms 손실={loss:.2%}")
                if kind == "reconnect" and cache == "warm" and len(samples) == 20 and delay > 10000:
                    status = "FAIL"
        if sum(s["kind"] == "reconnect" and s["cache"] == "warm" for s in rows) < 20:
            print(f"  {line} 캐시 재접속 20건 미충족")
            if status == "PASS":
                status = "PENDING"
    overlap = max([0] + [min(a["end"], b["end"]) - max(a["ready"], b["ready"])
                         for a in groups["A"] for b in groups["B"]])
    print(f"두 회선 최장 연속 동시 접속 {overlap / 1000:.3f}초")
    if overlap < 1800000 and not missing:
        status = "FAIL"
    return status


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["init", "check"])
    parser.add_argument("path", type=Path)
    args = parser.parse_args()
    try:
        if args.action == "init":
            template(args.path)
        else:
            verdict = evaluate(args.path)
            print(verdict)
            raise SystemExit({"PASS": 0, "FAIL": 1, "PENDING": 2}[verdict])
    except (ValueError, OSError, csv.Error) as error:
        parser.error(str(error))
