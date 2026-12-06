"""전장 카드 도감 수집: 공식 사이트 카드 프록시 + HearthstoneJSON -> data/cards.json

    python collector/fetch_cards.py [출력경로]

공식 프록시가 목록·이미지·한국어 본문의 기준이고, HearthstoneJSON 은
문자열 카드 ID(Firestone 통계와 잇는 키), 종족 이름, 영웅 능력, 황금 버전을 채운다.
앱(android/.../CardRefresher.kt)도 같은 규칙으로 직접 갱신하므로 둘을 함께 고친다.
"""
from __future__ import annotations

import re
import sys
import time
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from net import get_json, write_json  # noqa: E402

PROXY = "https://hearthstone.blizzard.com/ko-kr/api/cards"
HSJSON = "https://api.hearthstonejson.com/v1/latest/koKR/cards.json"
# 우선순위 순. 한 카드가 두 종류에 걸치면 앞의 것을 쓴다.
TYPES = ["hero", "minion", "quest", "reward", "anomaly", "spell", "trinket", "timewarp", "darkGift"]

# HearthstoneJSON race 문자열 -> (키, 한국어). 한국어는 Firestone koKR 사전(app.battlegrounds.tribes)과 같다.
RACE_KO = {
    "BEAST": ("beast", "야수"), "DEMON": ("demon", "악마"), "DRAGON": ("dragon", "용족"),
    "ELEMENTAL": ("elemental", "정령"), "MECHANICAL": ("mech", "기계"), "MURLOC": ("murloc", "멀록"),
    "NAGA": ("naga", "나가"), "PIRATE": ("pirate", "해적"), "QUILBOAR": ("quilboar", "가시멧돼지"),
    "UNDEAD": ("undead", "언데드"), "ALL": ("all", "모두"), "ABERRATION": ("aberration", "돌연변이"),
    "TOTEM": ("totem", "토템"), "EGG": ("egg", "알"),
}


def clean(text: str | None) -> str:
    """HearthstoneJSON 본문을 공식 본문 형식(<b>, <i>, 공백)에 맞춘다."""
    if not text:
        return ""
    t = text.replace("[x]", "").replace("\n", " ")
    t = re.sub(r"[$#](\d+)", r"\1", t)
    t = re.sub(r"\s+", " ", t).strip()
    return t


def fetch_type(params: str) -> list[dict]:
    out, page = [], 1
    while True:
        j = get_json(f"{PROXY}?gameMode=battlegrounds&{params}&pageSize=500&page={page}&locale=ko_KR")
        out += j.get("cards") or []
        if page >= (j.get("pageCount") or 1):
            return out
        page += 1


def build(prev: dict | None = None) -> dict:
    by_type: dict[int, tuple[str, dict]] = {}
    for t in TYPES:
        for c in fetch_type(f"bgCardType={t}"):
            by_type.setdefault(c["id"], (t, c))
    modes: dict[int, int] = Counter()
    for bit, m in ((1, "solos"), (2, "duos")):
        for c in fetch_type(f"bgGameMode={m}"):
            modes[c["id"]] |= bit

    hs = get_json(HSJSON, timeout=180)
    by_dbf = {c["dbfId"]: c for c in hs if "dbfId" in c}

    # 공식 minionTypeId <-> HearthstoneJSON race 문자열 (종족이 하나인 하수인으로 맞춘다)
    pair = Counter()
    for dbf, (t, c) in by_type.items():
        h = by_dbf.get(dbf)
        races = (h or {}).get("races") or ([h["race"]] if h and h.get("race") else [])
        if c.get("minionTypeId") and len(races) == 1:
            pair[(c["minionTypeId"], races[0])] += 1
    tribe_of: dict[int, str] = {}
    for (tid, race), _ in pair.most_common():
        tribe_of.setdefault(tid, race)
    tribes = {}
    for tid, race in sorted(tribe_of.items()):
        key, ko = RACE_KO.get(race, (race.lower(), race.title()))
        tribes[str(tid)] = {"key": key, "name": ko, "race": race}
    race_to_id = {v["race"]: int(k) for k, v in tribes.items()}

    cards = []
    for dbf, (t, c) in by_type.items():
        bg = c.get("battlegrounds") or {}
        h = by_dbf.get(dbf) or {}
        races = h.get("races") or ([h["race"]] if h.get("race") else [])
        tr = [race_to_id[r] for r in races if r in race_to_id]
        if not tr:
            tr = [x for x in ([c.get("minionTypeId")] + (c.get("multiTypeIds") or [])) if x]
        card = {
            "id": dbf, "cardId": h.get("id"), "type": t, "name": c.get("name") or h.get("name"),
            "text": (c.get("text") or "").strip() or clean(h.get("text")),
            "tier": bg.get("tier"), "tribes": tr,
            "attack": c.get("attack"), "health": c.get("health"), "armor": c.get("armor"),
            "cost": c.get("manaCost"),
            "image": bg.get("image") or c.get("image") or None,
            "imageGold": bg.get("imageGold") or c.get("imageGold") or None,
            "cropImage": c.get("cropImage") or None,
            "modes": modes.get(dbf, 3) or 3,
            "inPool": bool(h.get("isBattlegroundsPoolMinion")) if t == "minion" else None,
        }
        gold = by_dbf.get(h.get("battlegroundsPremiumDbfId") or bg.get("upgradeId") or -1)
        if gold and t == "minion":
            card["golden"] = {"id": gold["dbfId"], "text": clean(gold.get("text")),
                              "attack": gold.get("attack"), "health": gold.get("health")}
        if t == "hero":
            hp = by_dbf.get(h.get("heroPowerDbfId") or bg.get("heroPowerId") or -1)
            if hp:
                card["heroPower"] = {"id": hp["dbfId"], "name": hp.get("name"), "text": clean(hp.get("text")),
                                     "cost": hp.get("cost")}
            buddy = by_dbf.get(h.get("battlegroundsBuddyDbfId") or bg.get("companionId") or -1)
            if buddy:
                card["buddy"] = {"id": buddy["dbfId"], "name": buddy.get("name"), "text": clean(buddy.get("text")),
                                 "tier": buddy.get("techLevel")}
        cards.append({k: v for k, v in card.items() if v is not None})

    order = {t: i for i, t in enumerate(TYPES)}
    cards.sort(key=lambda x: (order[x["type"]], x.get("tier") or 0, x["name"]))
    counts = Counter(c["type"] for c in cards)
    tiers = Counter(c.get("tier") for c in cards if c["type"] == "minion")
    pool = Counter(h.get("techLevel") for h in hs if h.get("isBattlegroundsPoolMinion"))
    return {
        "schemaVersion": 1,
        "generatedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "generatedBy": "collector",
        "counts": dict(counts),
        "minionTiers": {str(k): v for k, v in sorted(tiers.items(), key=lambda x: x[0] or 0)},
        "hsjsonPoolTiers": {str(k): v for k, v in sorted(pool.items(), key=lambda x: x[0] or 0)},
        "missingCardId": sum(1 for c in cards if not c.get("cardId")),
        "tribes": tribes,
        "cards": cards,
    }


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    out = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "data" / "cards.json")
    data = build()
    write_json(out, data)
    print(f"cards {len(data['cards'])} {data['counts']} tiers {data['minionTiers']} "
          f"tribes {[v['name'] for v in data['tribes'].values()]} missingCardId {data['missingCardId']} -> {out}")
