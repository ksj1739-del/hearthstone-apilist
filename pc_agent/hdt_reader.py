"""Hearthstone Deck Tracker(HDT) 가 남긴 전장 기록을 읽는다. 표준 라이브러리만 쓴다.

HDT 는 게임 메모리를 읽어 판마다 전장 점수(MMR) 전후를 저장한다. 하스스톤 로그에는 MMR 이 없으므로
리더보드 밖 사용자의 점수 그래프는 여기서 만든다 (2026-12-06 확인: DarkThorn#31181 전장 636판).

- %APPDATA%/HearthstoneDeckTracker/DefaultDeckStats.xml : 모든 판. 전장 판은 GameMode=Battlegrounds.
    BattlegroundsRating / BattlegroundsRatingAfter, StartTime/EndTime(+09:00 포함), PlayerName(#숫자 포함),
    PlayerHeroCardId (영웅 선택 전 판은 TB_BaconShop_HERO_PH 로 남는다), GameType(GT_BATTLEGROUNDS[_DUO])
- %APPDATA%/HearthstoneDeckTracker/BgsLastGames.xml : 최근 몇 판. Hero, Rating, RatingAfter,
    Placemenent(HDT 철자 그대로), Duos. 로그 파서보다 등수가 정확하다(동시 탈락 처리).
"""
from __future__ import annotations

import os
import re
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

HDT_DIR = Path(os.environ.get("APPDATA", "")) / "HearthstoneDeckTracker"


def _ts(s: str | None) -> int | None:
    if not s:
        return None
    # 2026-12-06T08:56:15.0673146+09:00 -> 소수점 6자리까지만
    s = re.sub(r"(\.\d{6})\d+", r"\1", s.strip())
    try:
        return int(datetime.fromisoformat(s).timestamp())
    except ValueError:
        return None


def _int(s: str | None) -> int | None:
    try:
        return int(s) if s not in (None, "") else None
    except ValueError:
        return None


def read_all(hdt_dir: Path = HDT_DIR) -> list[dict]:
    """HDT 의 전장 판 목록. 최근 판(BgsLastGames)의 등수·영웅을 같은 시작 시각 판에 합쳐 돌려준다."""
    games: dict[int, dict] = {}
    stats = hdt_dir / "DefaultDeckStats.xml"
    if stats.exists():
        try:
            root = ET.parse(stats).getroot()
        except ET.ParseError:
            root = None
        for g in (root.iter("Game") if root is not None else []):
            if (g.findtext("GameMode") or "") != "Battlegrounds":
                continue
            start = _ts(g.findtext("StartTime"))
            if start is None:
                continue
            hero = g.findtext("PlayerHeroCardId") or ""
            gt = g.findtext("GameType") or ""
            games[start] = {
                "hdtId": g.findtext("GameId"),
                "start": start,
                "end": _ts(g.findtext("EndTime")),
                "player": g.findtext("PlayerName"),
                "hero": None if (not hero or "HERO_PH" in hero) else hero,
                "ratingBefore": _int(g.findtext("BattlegroundsRating")),
                "ratingAfter": _int(g.findtext("BattlegroundsRatingAfter")),
                "mode": "duo" if "DUO" in gt else "solo",
                "placement": None,
                "friendly": "FRIENDLY" in gt,
            }
    last = hdt_dir / "BgsLastGames.xml"
    if last.exists():
        try:
            lroot = ET.parse(last).getroot()
        except ET.ParseError:
            lroot = None
        for g in (lroot.findall("Game") if lroot is not None else []):
            start = _ts(g.get("StartTime"))
            if start is None:
                continue
            m = match(games, start, tolerance=120) or {"start": start, "player": None, "hdtId": None, "friendly": False}
            m.update({
                "end": m.get("end") or _ts(g.get("EndTime")),
                "hero": g.get("Hero") or m.get("hero"),
                "ratingBefore": _int(g.get("Rating")) if g.get("Rating") else m.get("ratingBefore"),
                "ratingAfter": _int(g.get("RatingAfter")) if g.get("RatingAfter") else m.get("ratingAfter"),
                "placement": _int(g.get("Placemenent") or g.get("Placement")),
                "mode": "duo" if g.get("Duos") == "true" else "solo",
                "friendly": g.get("FriendlyGame") == "true",
            })
            games[m["start"]] = m
    return sorted((g for g in games.values() if not g.get("friendly")), key=lambda g: g["start"])


def match(games: dict[int, dict] | list[dict], start: int, tolerance: int = 120) -> dict | None:
    """시작 시각이 가장 가까운 판 (로그 시각과 HDT 시각은 수십 초까지 차이 난다)."""
    items = games.values() if isinstance(games, dict) else games
    best, gap = None, tolerance + 1
    for g in items:
        d = abs(g["start"] - start)
        if d < gap:
            best, gap = g, d
    return best if gap <= tolerance else None


def mtime_sig(hdt_dir: Path = HDT_DIR) -> list:
    return [[f, int((hdt_dir / f).stat().st_mtime)] for f in ("DefaultDeckStats.xml", "BgsLastGames.xml") if (hdt_dir / f).exists()]


if __name__ == "__main__":
    import sys
    sys.stdout.reconfigure(encoding="utf-8")
    gs = read_all()
    print(len(gs), "games;", sum(1 for g in gs if g["ratingAfter"] is not None), "with rating;",
          sum(1 for g in gs if g["placement"]), "with placement")
    for g in gs[-6:]:
        print(datetime.fromtimestamp(g["start"]), g["player"], g["hero"], g["ratingBefore"], "->", g["ratingAfter"], g["placement"])
