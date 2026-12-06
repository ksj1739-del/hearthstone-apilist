"""배포해도 되는 상태인지 검사한다 (CI 게이트). 실패하면 종료 코드 1.

    python collector/verify.py [data 디렉터리]
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "data"
errors: list[str] = []
warnings: list[str] = []


def check(cond: bool, msg: str, warn: bool = False):
    if not cond:
        (warnings if warn else errors).append(msg)


def verify_cards(path: Path):
    d = json.loads(path.read_text(encoding="utf-8"))
    cards = d["cards"]
    by = {}
    for c in cards:
        by.setdefault(c["type"], []).append(c)
    check(len(cards) >= 1000, f"카드 수 {len(cards)} < 1000")
    check(len(by.get("hero", [])) >= 100, f"영웅 {len(by.get('hero', []))} < 100")
    check(len(by.get("minion", [])) >= 250, f"하수인 {len(by.get('minion', []))} < 250")
    for t in range(1, 8):
        n = sum(1 for c in by.get("minion", []) if c.get("tier") == t)
        check(n >= 5, f"{t}등급 하수인 {n} < 5")
    check(all(c.get("name") for c in cards), "이름 없는 카드")
    check(all(c.get("image") or c.get("cropImage") for c in by.get("minion", [])), "이미지 없는 하수인")
    check(len({c["id"] for c in cards}) == len(cards), "dbfId 중복")
    check(d.get("missingCardId", 0) <= 20, f"문자열 카드 ID 없는 카드 {d.get('missingCardId')}", warn=True)
    pool = sum(d.get("hsjsonPoolTiers", {}).values())
    check(pool == len(by.get("minion", [])), f"HearthstoneJSON 풀 {pool} != 공식 하수인 {len(by.get('minion', []))}",
          warn=True)
    print(f"cards: {len(cards)} ok")


def verify_board(path: Path):
    d = json.loads(path.read_text(encoding="utf-8"))
    rows = d["rows"]
    check(len(rows) == d["totalSize"], f"{path}: 행 {len(rows)} != totalSize {d['totalSize']}")
    for i in range(1, len(rows)):
        if rows[i][2] > rows[i - 1][2]:
            errors.append(f"{path}: 점수 역전 {rows[i - 1]} -> {rows[i]}")
            break
    check(d.get("seasonId", 0) > 0, f"{path}: seasonId 없음")
    print(f"{path.parent.name}: season {d['seasonId']} rows {len(rows)}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    if (ROOT / "cards.json").exists():
        verify_cards(ROOT / "cards.json")
    else:
        errors.append("cards.json 없음")
    for p in sorted((ROOT / "lb").glob("*/latest.json")):
        verify_board(p)
    for w in warnings:
        print("WARN", w)
    for e in errors:
        print("ERROR", e)
    sys.exit(1 if errors else 0)
