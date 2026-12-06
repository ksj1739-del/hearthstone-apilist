"""공식 전장 리더보드 스냅샷 + 점수 이력 샤드 (선택 호스팅용).

    python collector/fetch_leaderboard.py [AP-solo,AP-duo,EU-solo,...] [--data data]

앱은 리더보드를 직접 받을 수 있으므로 이 수집기가 없어도 동작한다.
이 수집기를 GitHub Actions 로 돌리면 앱이 '즐겨찾기하지 않은 사람'의 점수 이력까지 볼 수 있다.

출력 (data/lb/{board}/):
  latest.json                   현재 시즌 전체 {"seasonId", "rows": [[rank, name, rating], ...]}
  s{seasonId}/players/{xx}.json 점수 이력. xx = sha1(소문자 이름) 앞 2자리
                                {"이름": [[[t, rank, rating], ...], ...]}  (같은 이름 여러 명이면 배열 여러 개)
  s{seasonId}/final.json        시즌이 바뀌면 이전 시즌 확정본
"""
from __future__ import annotations

import hashlib
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from net import FetchError, get_json, read_json, write_json  # noqa: E402

LB = "https://hearthstone.blizzard.com/en-us/api/community/leaderboardsData"
BOARDS = {"AP-solo": ("AP", "battlegrounds"), "AP-duo": ("AP", "battlegroundsduo"),
          "EU-solo": ("EU", "battlegrounds"), "EU-duo": ("EU", "battlegroundsduo"),
          "US-solo": ("US", "battlegrounds"), "US-duo": ("US", "battlegroundsduo")}


class ScanError(RuntimeError):
    pass


def season_names(j: dict, region: str, lb_id: str) -> dict[str, str]:
    """seasonId -> 게임 표기 (예: 20 -> '15시즘'). 앱의 지난 시즌 칩에 쓴다."""
    smd = (j.get("seasonMetaData") or {}).get(region, {}).get(lb_id, {})
    out = {}
    for s in smd.get("seasons") or []:
        dn = s.get("display_name") or {}
        name = dn.get("ko_KR") or dn.get("en_US")
        if name and s.get("season_id") is not None:
            out[str(s["season_id"])] = name
    return out


def scan(region: str, lb_id: str, season_id: int | None = None) -> dict:
    """한 리더보드를 끝까지 받는다. 502 재시도, 1페이지 totalPages 고정, 행 수 검사."""
    q = f"{LB}?region={region}&leaderboardId={lb_id}" + (f"&seasonId={season_id}" if season_id else "")
    first = get_json(q + "&page=1")
    sid = first["seasonId"]
    pag = first["leaderboard"]["pagination"]
    total_pages, total_size = pag["totalPages"], pag["totalSize"]
    rows = list(first["leaderboard"]["rows"])
    for page in range(2, total_pages + 1):
        for attempt in range(5):
            j = get_json(f"{q}&page={page}")
            p = j["leaderboard"]["pagination"]
            if j.get("seasonId") == sid and p["totalPages"] == total_pages:
                break
            time.sleep(2 * (attempt + 1))
        else:
            raise ScanError(f"{region}/{lb_id} page {page}: totalPages {p['totalPages']} != {total_pages}")
        rows += j["leaderboard"]["rows"]
    out = [[r["rank"], r["accountid"], r["rating"]] for r in rows]
    check_rows(out, total_size)
    names = season_names(first, region, lb_id)
    return {"region": region, "leaderboardId": lb_id, "seasonId": sid,
            "season": names.get(str(sid)), "seasonNames": names,
            "fetchedAt": int(time.time()), "totalSize": total_size, "rows": out}


def check_rows(rows: list, total_size: int) -> None:
    """verify.py 와 같은 규칙. 통과 못 하면 저장하지 않는다."""
    if len(rows) != total_size:
        raise ScanError(f"행 수 {len(rows)} != totalSize {total_size}")
    for i, (rank, _name, rating) in enumerate(rows):
        if rank < 1:
            raise ScanError(f"순위 이상 {rank}")
        if i and rating > rows[i - 1][2]:
            raise ScanError(f"점수가 순위를 따라 올라감: {rows[i - 1]} -> {rows[i]}")


def shard_key(name: str) -> str:
    return hashlib.sha1(name.lower().encode("utf-8")).hexdigest()[:2]


def append_history(base: Path, snap: dict, prev: dict | None) -> int:
    """직전 스냅샷과 점수가 다른 사람만 한 점씩 추가한다. 바뀐 샤드만 다시 쓴다."""
    prev_rows = {}
    if prev and prev.get("seasonId") == snap["seasonId"]:
        for rank, name, rating in prev["rows"]:
            prev_rows.setdefault(name, []).append((rank, rating))
    t = snap["fetchedAt"]
    changed: dict[str, list] = {}
    for rank, name, rating in snap["rows"]:
        if not name:
            continue
        olds = prev_rows.get(name) or []
        if any(o[1] == rating for o in olds):
            continue
        changed.setdefault(shard_key(name), []).append((name, rank, rating))
    d = base / f"s{snap['seasonId']}" / "players"
    for key, items in changed.items():
        path = d / f"{key}.json"
        data = read_json(path, {})
        for name, rank, rating in items:
            series = data.setdefault(name, [])
            # 같은 이름 여러 명: 마지막 점수가 가장 가까운 줄에 붙인다
            best = min(series, key=lambda s: abs(s[-1][2] - rating), default=None)
            if best is None or abs(best[-1][2] - rating) > 1500:
                series.append([[t, rank, rating]])
            else:
                best.append([t, rank, rating])
        write_json(path, data)
    return sum(len(v) for v in changed.values())


def run(board: str, data_dir: Path) -> str:
    region, lb_id = BOARDS[board]
    base = data_dir / "lb" / board
    prev = read_json(base / "latest.json")
    snap = scan(region, lb_id)
    if prev and prev.get("seasonId") == snap["seasonId"] and len(snap["rows"]) < 0.8 * len(prev["rows"]):
        raise ScanError(f"{board}: 행 수 급감 {len(prev['rows'])} -> {len(snap['rows'])}")
    if prev and prev.get("seasonId") and prev["seasonId"] < snap["seasonId"]:
        final = scan(region, lb_id, prev["seasonId"])
        write_json(base / f"s{prev['seasonId']}" / "final.json", final)
    added = append_history(base, snap, prev)
    write_json(base / "latest.json", snap)
    return f"{board}: season {snap['seasonId']} ({snap['season']}) rows {len(snap['rows'])} history+{added}"


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    data_dir = Path(sys.argv[sys.argv.index("--data") + 1]) if "--data" in sys.argv else \
        Path(__file__).resolve().parent.parent / "data"
    boards = args[0].split(",") if args and args[0] in BOARDS or (args and "," in args[0]) else list(BOARDS)
    failed = []
    for b in boards:
        try:
            print(run(b, data_dir))
        except (FetchError, ScanError, KeyError) as e:
            failed.append(b)
            print(f"FAIL {b}: {e}")
    sys.exit(1 if failed else 0)
