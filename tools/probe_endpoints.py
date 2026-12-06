"""하스스톤 전장 데이터 소스 실측 스크립트 (표준 라이브러리만 사용).

사용법:
    python tools/probe_endpoints.py docs/research/2026-12-06

결과:
    <out>/raw/probe_results.json   엔드포인트별 상태·크기·핵심 수치
    <out>/samples/...              응답 샘플 (64KB 이하 원본, 큰 JSON 은 .shape.json 골격)

엔드포인트는 대부분 비공개라 바뀔 수 있다. 다시 쓰기 전에 이 스크립트를 돌려 확인하라.
"""
from __future__ import annotations

import gzip
import json
import sys
import time
import urllib.error
import urllib.request
from collections import Counter
from pathlib import Path

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/130.0 Safari/537.36")
DELAY = 0.25
RAW_LIMIT = 64 * 1024

OUT = Path(sys.argv[1] if len(sys.argv) > 1 else "docs/research/latest")
SAMPLES = OUT / "samples"
RESULTS: dict = {"generatedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"), "probes": []}


def fetch(url: str, ua: str = UA, timeout: int = 60):
    req = urllib.request.Request(url, headers={"User-Agent": ua, "Accept": "application/json,*/*",
                                               "Accept-Encoding": "gzip"})
    t0 = time.time()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            body = r.read()
            status, headers = r.status, dict(r.headers)
    except urllib.error.HTTPError as e:
        body, status, headers = e.read(), e.code, dict(e.headers or {})
    except Exception as e:  # 네트워크 오류
        return {"status": None, "error": repr(e), "ms": int((time.time() - t0) * 1000)}, None
    wire = len(body)
    if body[:2] == b"\x1f\x8b":
        try:
            body = gzip.decompress(body)
        except Exception:
            pass
    meta = {"status": status, "wireBytes": wire, "bytes": len(body), "ms": int((time.time() - t0) * 1000),
            "contentType": headers.get("Content-Type"), "cacheControl": headers.get("Cache-Control"),
            "lastModified": headers.get("Last-Modified")}
    time.sleep(DELAY)
    try:
        return meta, json.loads(body.decode("utf-8"))
    except Exception:
        meta["textHead"] = body[:300].decode("utf-8", "replace")
        return meta, None


def shape(o, depth=0):
    if isinstance(o, dict):
        keys = list(o.keys())
        d = {k: shape(o[k], depth + 1) for k in keys[:30]}
        if len(keys) > 30:
            d["__more_keys__"] = len(keys) - 30
        return d
    if isinstance(o, list):
        r = [shape(x, depth + 1) for x in o[:2]]
        if len(o) > 2:
            r.append(f"... total {len(o)} items")
        return r
    if isinstance(o, str) and len(o) > 200:
        return o[:200] + "…"
    return o


def save(name: str, data) -> str:
    SAMPLES.mkdir(parents=True, exist_ok=True)
    raw = json.dumps(data, ensure_ascii=False, indent=1)
    if len(raw.encode("utf-8")) <= RAW_LIMIT:
        p = SAMPLES / f"{name}.json"
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(raw, encoding="utf-8")
    else:
        p = SAMPLES / f"{name}.shape.json"
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(shape(data), ensure_ascii=False, indent=1), encoding="utf-8")
    return str(p.relative_to(OUT)).replace("\\", "/")


def record(group: str, name: str, url: str, meta: dict, **facts):
    entry = {"group": group, "name": name, "url": url, **meta, **facts}
    RESULTS["probes"].append(entry)
    print(f"[{group}] {name}: {meta.get('status')} {meta.get('bytes', '')}B {facts if facts else ''}"[:400])
    return entry


# ---------------------------------------------------------------- 1. 공식 리더보드
LB = "https://hearthstone.blizzard.com/en-us/api/community/leaderboardsData"


def probe_leaderboard():
    g = "leaderboard"
    # UA 차단 여부
    for label, ua in [("curl", "curl/8.0"), ("python", "Python-urllib/3.13"), ("browser", UA)]:
        meta, _ = fetch(f"{LB}?region=AP&leaderboardId=battlegrounds", ua=ua)
        record(g, f"UA 테스트 {label}", LB, meta)

    meta, j = fetch(f"{LB}?region=AP&leaderboardId=battlegrounds")
    if j:
        record(g, "응답 최상위 키", LB, meta, topKeys=list(j.keys()),
               leaderboardIds=list((j.get("displayMetaData") or {}).keys()),
               seasonsField={k: (type(v).__name__) for k, v in j.items() if k not in ("leaderboard", "displayMetaData")})
        save("leaderboard/ap_battlegrounds_current_page1", j)

    for region in ["AP", "US", "EU", "KR", "CN"]:
        for lb in ["battlegrounds", "battlegroundsduo"]:
            meta, j = fetch(f"{LB}?region={region}&leaderboardId={lb}")
            lbd = (j or {}).get("leaderboard") or {}
            record(g, f"{region}/{lb} 현재 시즌", f"{LB}?region={region}&leaderboardId={lb}", meta,
                   seasonId=(j or {}).get("seasonId"), pagination=lbd.get("pagination"),
                   rows=len(lbd.get("rows") or []))

    # 시즌 범위
    seasons = {}
    for sid in range(0, 23):
        meta, j = fetch(f"{LB}?region=AP&leaderboardId=battlegrounds&seasonId={sid}")
        lbd = (j or {}).get("leaderboard") or {}
        if meta.get("status") != 200:  # 502 재시도
            time.sleep(3)
            meta, j = fetch(f"{LB}?region=AP&leaderboardId=battlegrounds&seasonId={sid}")
            lbd = (j or {}).get("leaderboard") or {}
        seasons[sid] = {"status": meta.get("status"), "seasonIdEcho": (j or {}).get("seasonId"),
                        "totalSize": (lbd.get("pagination") or {}).get("totalSize"),
                        "top1": (lbd.get("rows") or [{}])[0].get("rating") if lbd.get("rows") else None}
    record(g, "AP 전장 시즌별 규모", f"{LB}?region=AP&leaderboardId=battlegrounds&seasonId=N", {"status": 200},
           seasons=seasons)
    seasons = {}
    for sid in range(0, 23):
        meta, j = fetch(f"{LB}?region=AP&leaderboardId=battlegroundsduo&seasonId={sid}")
        lbd = (j or {}).get("leaderboard") or {}
        seasons[sid] = {"seasonIdEcho": (j or {}).get("seasonId"),
                        "totalSize": (lbd.get("pagination") or {}).get("totalSize")}
    record(g, "AP 듀오 시즌별 규모", f"{LB}?region=AP&leaderboardId=battlegroundsduo&seasonId=N", {"status": 200},
           seasons=seasons)

    # 페이지 크기 파라미터가 먹는지
    for extra in ["&pageSize=100", "&limit=100", "&page=0", "&page=999"]:
        meta, j = fetch(f"{LB}?region=AP&leaderboardId=battlegrounds&seasonId=19{extra}")
        lbd = (j or {}).get("leaderboard") or {}
        rows = lbd.get("rows") or []
        record(g, f"파라미터 {extra}", f"{LB}?...&seasonId=19{extra}", meta, rows=len(rows),
               firstRank=rows[0]["rank"] if rows else None)

    # 전체 스캔: 지난 시즌 19 (상한·이름 충돌·속도)
    # 502 와 잘린 페이지네이션(totalPages 가 갑자기 작아짐)이 실제로 관측돼서, 재시도하고
    # 첫 페이지의 totalPages 를 기준으로 고정한다.
    t0 = time.time()
    all_rows, fails, statuses = [], 0, Counter()
    expected_pages, page = None, 1
    while True:
        meta, j = None, None
        for attempt in range(5):
            meta, j = fetch(f"{LB}?region=AP&leaderboardId=battlegrounds&seasonId=19&page={page}")
            statuses[meta.get("status")] += 1
            if meta.get("status") == 200 and j and j.get("leaderboard", {}).get("rows") is not None:
                tp = j["leaderboard"]["pagination"]["totalPages"]
                if expected_pages is None or tp == expected_pages:
                    break
                statuses[f"pagination_mismatch_{tp}"] += 1
            fails += 1
            time.sleep(2 * (attempt + 1))
        if not j:
            break
        lbd = j["leaderboard"]
        if expected_pages is None:
            expected_pages = lbd["pagination"]["totalPages"]
        all_rows += lbd["rows"]
        if page >= expected_pages:
            break
        page += 1
    names = Counter(r["accountid"] for r in all_rows)
    dups = {k: v for k, v in names.items() if v > 1}
    ratings = [r["rating"] for r in all_rows]
    record(g, "AP 시즌19 전체 스캔", f"{LB}?region=AP&leaderboardId=battlegrounds&seasonId=19&page=1..N",
           {"status": 200, "ms": int((time.time() - t0) * 1000)}, pages=page, rows=len(all_rows), failures=fails, statuses=dict((str(k), v) for k, v in statuses.items()), expectedPages=expected_pages,
           uniqueNames=len(names), duplicateNames=len(dups), duplicateRows=sum(dups.values()),
           duplicateExamples=sorted(dups.items(), key=lambda x: -x[1])[:10],
           minRating=min(ratings) if ratings else None, maxRating=max(ratings) if ratings else None,
           cutoffs={str(n): all_rows[n - 1]["rating"] for n in (100, 500, 1000, 2000, 3000, 4000, len(all_rows))
                    if n <= len(all_rows)},
           hangulNames=sum(1 for k in names if any("\uac00" <= c <= "\ud7a3" for c in k)))


# ---------------------------------------------------------------- 2. 공식 카드 (사이트 프록시 / Game Data API)
CARDS = "https://hearthstone.blizzard.com/ko-kr/api/cards"


def probe_cards():
    g = "cards-official"
    meta, _ = fetch(f"{CARDS}?gameMode=battlegrounds&pageSize=1&locale=ko_KR", ua="curl/8.0")
    record(g, "UA 테스트 curl", CARDS, meta)

    meta, j = fetch(f"{CARDS}?gameMode=battlegrounds&pageSize=1&locale=ko_KR")
    record(g, "전장 전체", f"{CARDS}?gameMode=battlegrounds", meta, cardCount=(j or {}).get("cardCount"))

    types = ["hero", "minion", "quest", "reward", "anomaly", "spell", "trinket", "timewarp", "darkGift", "buddy"]
    counts = {}
    for t in types:
        meta, j = fetch(f"{CARDS}?gameMode=battlegrounds&bgCardType={t}&pageSize=3&locale=ko_KR")
        counts[t] = (j or {}).get("cardCount", meta.get("status"))
        if meta.get("status") == 200 and j and j.get("cards"):
            save(f"cards_official/bg_{t}", j)
    record(g, "bgCardType 별 개수", f"{CARDS}?gameMode=battlegrounds&bgCardType=…", {"status": 200}, counts=counts)

    tiers = {}
    for t in list(range(1, 8)) + ["hero"]:
        meta, j = fetch(f"{CARDS}?gameMode=battlegrounds&bgCardType=minion&tier={t}&pageSize=1&locale=ko_KR")
        tiers[str(t)] = (j or {}).get("cardCount", meta.get("status"))
    record(g, "하수인 tier 별 개수", f"{CARDS}?gameMode=battlegrounds&bgCardType=minion&tier=N", {"status": 200},
           tiers=tiers)

    modes = {}
    for m in ["solos", "duos"]:
        meta, j = fetch(f"{CARDS}?gameMode=battlegrounds&bgGameMode={m}&pageSize=1&locale=ko_KR")
        modes[m] = (j or {}).get("cardCount", meta.get("status"))
    record(g, "bgGameMode 별 개수", f"{CARDS}?gameMode=battlegrounds&bgGameMode=…", {"status": 200}, modes=modes)

    for ps in [450, 1000, 5000]:
        meta, j = fetch(f"{CARDS}?gameMode=battlegrounds&pageSize={ps}&locale=ko_KR")
        record(g, f"pageSize={ps}", CARDS, meta, returned=len((j or {}).get("cards") or []),
               pageCount=(j or {}).get("pageCount"))

    meta, j = fetch(f"{CARDS}?gameMode=battlegrounds&bgCardType=minion&pageSize=1&locale=ko_KR")
    if j and j.get("cards"):
        cid = j["cards"][0]["id"]
        meta2, j2 = fetch(f"{CARDS}/{cid}?gameMode=battlegrounds&locale=ko_KR")
        record(g, "단일 카드", f"{CARDS}/{{id}}?gameMode=battlegrounds", meta2,
               keys=list((j2 or {}).keys()), bgKeys=list(((j2 or {}).get("battlegrounds") or {}).keys()))
        if meta2.get("status") == 200 and j2:
            save("cards_official/single_card_bg", j2)

    for path in ["metadata", "metadata/minionTypes", "metadata/keywords", "metadata/gameModes"]:
        u = f"https://hearthstone.blizzard.com/ko-kr/api/{path}?locale=ko_KR"
        meta, j = fetch(u)
        record(g, f"사이트 프록시 {path}", u, meta, kind=type(j).__name__)
        if meta.get("status") == 200 and j:
            save(f"cards_official/{path.replace('/', '_')}", j)

    # 공식 Game Data API: 토큰 없이 호출하면?
    u = "https://kr.api.blizzard.com/hearthstone/cards?locale=ko_KR&gameMode=battlegrounds"
    meta, j = fetch(u)
    record("gamedata-official", "토큰 없이 호출", u, meta)


# ---------------------------------------------------------------- 3. HearthstoneJSON
def probe_hsjson():
    g = "hearthstonejson"
    meta, _ = fetch("https://api.hearthstonejson.com/v1/")
    record(g, "버전 목록", "https://api.hearthstonejson.com/v1/", meta)
    u = "https://api.hearthstonejson.com/v1/latest/koKR/cards.json"
    meta, j = fetch(u, timeout=120)
    if not isinstance(j, list):
        record(g, "koKR cards.json", u, meta)
        return
    bg_keys = Counter()
    for c in j:
        for k in c:
            if "battleground" in k.lower() or k in ("techLevel", "isBattlegroundsPoolMinion"):
                bg_keys[k] += 1
    types = Counter(c.get("type") for c in j if c.get("set") in ("BATTLEGROUNDS",) or "BATTLEGROUND" in str(c.get("type")))
    heroes = [c for c in j if c.get("battlegroundsHero")]
    pool = [c for c in j if c.get("isBattlegroundsPoolMinion")]
    tiers = Counter(c.get("techLevel") for c in pool)
    record(g, "koKR cards.json", u, meta, cards=len(j), bgFieldCounts=dict(bg_keys), bgTypes=dict(types),
           bgHeroes=len(heroes), poolMinions=len(pool), poolTiers=dict(sorted(tiers.items(), key=lambda x: str(x[0]))))
    save("hearthstonejson/cards_koKR", j)
    ex = [c for c in pool[:2]] + heroes[:2]
    save("hearthstonejson/bg_examples", ex)
    for u2 in ["https://art.hearthstonejson.com/v1/render/latest/koKR/256x/" + (pool[0]["id"] if pool else "EX1_001") + ".png",
               "https://art.hearthstonejson.com/v1/256x/" + (heroes[0]["id"] if heroes else "HERO_01") + ".jpg",
               "https://art.hearthstonejson.com/v1/tiles/" + (pool[0]["id"] if pool else "EX1_001") + ".png"]:
        req = urllib.request.Request(u2, headers={"User-Agent": UA}, method="HEAD")
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                record(g, "이미지 HEAD", u2, {"status": r.status, "contentType": r.headers.get("Content-Type")})
        except urllib.error.HTTPError as e:
            record(g, "이미지 HEAD", u2, {"status": e.code})


# ---------------------------------------------------------------- 4. Firestone (zerotoheroes)
FS = "https://static.zerotoheroes.com/api/bgs"


def summarize(j):
    if isinstance(j, dict):
        out = {"keys": list(j.keys())[:20]}
        for k, v in j.items():
            if isinstance(v, list):
                out[f"len({k})"] = len(v)
            elif isinstance(v, (str, int, float)) and len(str(v)) < 60:
                out[k] = v
        return out
    if isinstance(j, list):
        return {"listLen": len(j)}
    return {}


def probe_firestone():
    g = "firestone"
    seen = [
        f"{FS}/hero-stats-v3/mmr-100/last-patch/overview-from-hourly.gz.json",
        f"{FS}/hero-stats-v3/mmr-100/last-patch/tavern-stats.gz.json",
        f"{FS}/hero-stats-v3/mmr-100/last-patch/tavern-board-stats.gz.json",
        f"{FS}/hero-stats-v3/mmr-100/last-patch/dark-gift-picks.gz.json",
        f"{FS}/card-stats/mmr-100/last-patch/overview-from-hourly.gz.json",
        f"{FS}/comp-stats/last-patch/overview-v3.gz.json",
        "https://static.zerotoheroes.com/hearthstone/data/battlegrounds-strategies/bgs-comps-strategies.gz.json",
        "https://static.zerotoheroes.com/data/cards/cards_koKR.gz.json",
        "https://static.firestoneapp.com/data/cards/card-rules.gz.json",
    ]
    for u in seen:
        meta, j = fetch(u, timeout=120)
        name = u.split("/api/bgs/")[-1] if "/api/bgs/" in u else u.rsplit("/", 1)[-1]
        record(g, "웹이 호출(확인) " + name, u, meta, summary=summarize(j))
        if j is not None and "cards_koKR" not in u:
            save("firestone/" + name.replace("/", "__").replace(".gz.json", ""), j)

    # 필터 변형 (웹 UI 필터에서 추정한 경로 — GUESS)
    guesses = []
    for mmr in ["mmr-50", "mmr-25", "mmr-10", "mmr-1"]:
        guesses.append(f"{FS}/hero-stats-v3/{mmr}/last-patch/overview-from-hourly.gz.json")
    for tf in ["past-3", "past-7", "past-three", "past-seven", "all-time"]:
        guesses.append(f"{FS}/hero-stats-v3/mmr-100/{tf}/overview-from-hourly.gz.json")
    guesses += [
        f"{FS}/card-stats/mmr-25/last-patch/overview-from-hourly.gz.json",
        f"{FS}/trinket-stats/mmr-100/last-patch/overview-from-hourly.gz.json",
        f"{FS}/quest-stats/mmr-100/last-patch/overview-from-hourly.gz.json",
        f"{FS}/anomaly-stats/mmr-100/last-patch/overview-from-hourly.gz.json",
        f"{FS}/hero-stats-v3/mmr-100/last-patch/overview-from-hourly-duo.gz.json",
        f"{FS}/hero-stats-v3/duo/mmr-100/last-patch/overview-from-hourly.gz.json",
    ]
    for u in guesses:
        meta, j = fetch(u, timeout=120)
        record(g, "추정 경로 " + u.split("/api/bgs/")[-1], u, meta, summary=summarize(j))


# ---------------------------------------------------------------- 5. HSReplay
def probe_hsreplay():
    g = "hsreplay"
    q = "BattlegroundsMMRPercentile=TOP_50_PERCENT&BattlegroundsTimeRange=LAST_7_DAYS"
    for u in ["https://hsreplay.net/api/v1/battlegrounds/meta_periods/",
              "https://hsreplay.net/api/v1/battlegrounds/meta_periods/live/?game_type=BGT_BATTLEGROUNDS",
              f"https://hsreplay.net/api/v1/battlegrounds/heroes/free/?{q}",
              "https://hsreplay.net/api/v1/battlegrounds/heroes/free/?BattlegroundsMMRPercentile=TOP_1_PERCENT&BattlegroundsTimeRange=LAST_3_DAYS",
              f"https://hsreplay.net/api/v1/battlegrounds/timewarped/free/?{q}",
              "https://hsreplay.net/api/v1/battlegrounds/compositions/?hl=en",
              "https://hsreplay.net/api/v1/battlegrounds/comp_guides/",
              "https://hsreplay.net/api/v1/analytics/query/battlegrounds_data_volume_manifest/",
              f"https://hsreplay.net/analytics/query/battlegrounds_combat_winrate_by_hero/?{q}&hero_dbf_id=134502",
              f"https://hsreplay.net/analytics/query/battlegrounds_hero_stats/?{q}",
              "https://hsreplay.net/api/v1/streams/battlegrounds/",
              "https://hsreplay.net/robots.txt"]:
        meta, j = fetch(u)
        record(g, u.split("hsreplay.net")[-1], u, meta, summary=summarize(j))
        if meta.get("status") == 200 and j is not None:
            key = u.split("hsreplay.net/")[-1].split("?")[0].strip("/").replace("api/v1/", "").replace("/", "__")
            if "TOP_1_PERCENT" in u:
                key += "__top1_3d"
            save("hsreplay/" + key, j)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    OUT.mkdir(parents=True, exist_ok=True)
    groups = {"cards": probe_cards, "hsjson": probe_hsjson, "firestone": probe_firestone,
              "hsreplay": probe_hsreplay, "leaderboard": probe_leaderboard}
    only = sys.argv[2].split(",") if len(sys.argv) > 2 else list(groups)
    prev = OUT / "raw" / "probe_results.json"
    if len(sys.argv) > 2 and prev.exists():  # 일부만 다시 돌리면 나머지 결과는 유지
        old = json.loads(prev.read_text(encoding="utf-8"))
        drop = {"cards": ("cards-official", "gamedata-official"), "hsjson": ("hearthstonejson",),
                "firestone": ("firestone",), "hsreplay": ("hsreplay",), "leaderboard": ("leaderboard",)}
        dropped = {g for k in only for g in drop[k]}
        RESULTS["probes"] = [p for p in old["probes"] if p.get("group") not in dropped]
    for fn in (groups[k] for k in only):
        try:
            fn()
        except Exception as e:
            RESULTS["probes"].append({"group": fn.__name__, "error": repr(e)})
            print("ERROR", fn.__name__, e)
    (OUT / "raw").mkdir(parents=True, exist_ok=True)
    (OUT / "raw" / "probe_results.json").write_text(json.dumps(RESULTS, ensure_ascii=False, indent=1), encoding="utf-8")
    print("saved", OUT / "raw" / "probe_results.json")
