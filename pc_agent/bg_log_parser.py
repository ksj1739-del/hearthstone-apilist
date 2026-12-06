"""하스스톤 Power.log 에서 전장 판 기록을 뽑는다. 표준 라이브러리만 쓴다.

로그 위치: <설치 폴더>/Logs/Hearthstone_YYYY_MM_DD_HH_MM_SS/Power.log (커지면 Power_old.log 로 넘어간다)
log.config 의 [Power] 항목이 FilePrinting=true 여야 남는다 (HDT·Firestone 을 쓰면 이미 켜져 있다).

GameState.DebugPrintPower/Game 줄만 읽는다. PowerTaskList 줄은 같은 내용의 재생이라 건너뛴다.

한 판에서 뽑는 것 (실제 로그로 확인, 2026-12-06):
- 내 배틀태그: `PlayerID=4, PlayerName=DarkThorn#31181` (#숫자 포함)
- 내 영웅: 내 플레이어 엔티티의 HERO_ENTITY -> 그 엔티티의 CardID
- 최종 등수: 내 영웅 엔티티의 마지막 PLAYER_LEADERBOARD_PLACE
- 끝: 내 PLAYSTATE 가 WON/LOST
- 로비: PLAYER_LEADERBOARD_PLACE 가 붙은 영웅 엔티티 8개. 상대 이름은 전투 때 밥(가짜 플레이어)
  엔티티 이름이 상대 이름으로 바뀌며 HERO_ENTITY 가 그 상대 영웅 복사본을 가리키는 것으로 잇는다
- 최종 보드: 전투 시작(GameEntity BOARD_VISUAL_STATE=2) 순간 내 PLAY 구역 하수인
- 로비 종족: 이번 판에 나온 풀 하수인(IS_BACON_POOL_MINION)의 CARDRACE
- 라운드: GameEntity TURN 최댓값
- 점수(MMR)는 로그에 없다 (Net.log 에 BaconRatingInfo 를 받았다는 줄만 있다)
"""
from __future__ import annotations

import os
import re
import time
from collections import Counter, defaultdict
from datetime import datetime, timedelta

LINE = re.compile(r"^D (\d\d):(\d\d):(\d\d)\.\d+ GameState\.DebugPrint(Power|Game)\(\) - (.*)$")
ENT_REF = re.compile(r"\[entityName=.*? id=(\d+) .*?\]")
CREATE = re.compile(r"^(?:FULL_ENTITY - Creating ID=(\d+)|FULL_ENTITY - Updating (\[.*?\])|SHOW_ENTITY - Updating Entity=(\S+|\[.*?\])|CHANGE_ENTITY - Updating Entity=(\S+|\[.*?\])) CardID=(\S*)")
TAG_LINE = re.compile(r"^tag=(\w+) value=(\S+)")
TAG_CHANGE = re.compile(r"^TAG_CHANGE Entity=(.+?) tag=(\w+) value=(\S+)")
PLAYER_DEF = re.compile(r"^Player EntityID=(\d+) PlayerID=(\d+)")
GAME_ENT = re.compile(r"^GameEntity EntityID=(\d+)")
PLAYER_NAME = re.compile(r"^PlayerID=(\d+), PlayerName=(.*)$")
GAME_TYPE = re.compile(r"^GameType=(\w+)")

BG_TYPES = {"GT_BATTLEGROUNDS": "solo", "GT_BATTLEGROUNDS_DUO": "duo",
            "GT_BATTLEGROUNDS_FRIENDLY": "solo", "GT_BATTLEGROUNDS_DUO_FRIENDLY": "duo"}
TRIBES = {"BEAST", "DEMON", "DRAGON", "ELEMENTAL", "MECHANICAL", "MURLOC", "NAGA", "PIRATE", "QUILBOAR",
          "UNDEAD", "ABERRATION"}


def session_start(dirname: str) -> datetime | None:
    m = re.search(r"Hearthstone_(\d{4})_(\d\d)_(\d\d)_(\d\d)_(\d\d)_(\d\d)", dirname)
    return datetime(*map(int, m.groups())) if m else None


class Game:
    def __init__(self, start: datetime):
        self.start = start
        self.end: datetime | None = None
        self.game_type: str | None = None
        self.names: dict[int, str] = {}        # PlayerID -> 이름
        self.player_ent: dict[int, int] = {}   # PlayerID -> 엔티티 id
        self.game_ent: int | None = None
        self.ents: dict[int, dict] = defaultdict(dict)
        self.max_turn = 0
        self.board: list[dict] = []
        self.board_turn = 0
        self.opp_names: dict[str, list] = defaultdict(list)  # 상대 영웅 cardId(스킨 제외) -> 본 이름들
        self.name_heroes: dict[str, set] = defaultdict(set)  # 이름 -> 그 이름으로 본 영웅들
        self.place_seq = 0
        self.result: str | None = None         # WON / LOST
        self.combats = 0

    # ---- 해석 도우미
    def my_player_id(self) -> int | None:
        for pid, name in self.names.items():
            if "#" in name:
                return pid
        return None

    def ent_by_name(self, name: str) -> int | None:
        if name == "GameEntity":
            return self.game_ent
        for pid, n in self.names.items():
            if n == name:
                return self.player_ent.get(pid)
        return None

    def resolve(self, ref: str) -> int | None:
        ref = ref.strip()
        m = ENT_REF.match(ref)
        if m:
            return int(m.group(1))
        if ref.isdigit():
            return int(ref)
        e = self.ent_by_name(ref)
        if e is not None:
            return e
        # 처음 보는 이름 = 밥(가짜 플레이어) 엔티티가 이번 전투 상대 이름으로 바뀐 것
        bob = self.bob_player_id()
        if bob is not None:
            self.names[bob] = ref
            return self.player_ent.get(bob)
        return None

    def bob_player_id(self) -> int | None:
        me = self.my_player_id()
        others = [pid for pid in self.player_ent if pid != me]
        return others[0] if others else None

    def tag(self, eid: int, k: str, v: str):
        e = self.ents[eid]
        e[k] = v
        if k == "PLAYER_LEADERBOARD_PLACE":
            self.place_seq += 1
            e["_placeSeq"] = self.place_seq
        if eid == self.game_ent:
            if k == "TURN":
                self.max_turn = max(self.max_turn, int(v) if v.isdigit() else 0)
            elif k == "BOARD_VISUAL_STATE" and v == "2":
                self.combats += 1
                self.snapshot_board()

    def snapshot_board(self):
        me = self.my_player_id()
        if me is None:
            return
        mine = [
            (int(e.get("ZONE_POSITION", "0") or 0), eid, e) for eid, e in self.ents.items()
            if e.get("CONTROLLER") == str(me) and e.get("ZONE") == "PLAY" and e.get("CARDTYPE") == "MINION"
        ]
        mine.sort()
        board = [{"cardId": e.get("_cid", ""), "atk": int(e.get("ATK", "0") or 0), "health": int(e.get("HEALTH", "0") or 0)
                  - int(e.get("DAMAGE", "0") or 0) if False else int(e.get("HEALTH", "0") or 0),
                  "golden": e.get("PREMIUM") == "1", "pos": pos} for pos, _, e in mine]
        if board or not self.board:
            self.board = board[:7]
            self.board_turn = self.max_turn

    def opp_name(self, cid: str) -> str | None:
        """탈락한 상대(유령)와 싸울 때는 밥 이름('턱시도 밥' 등)이 붙는다. 여러 영웅에 붙은 이름은 버린다."""
        for n in self.opp_names.get(base_id(cid), []):
            if len(self.name_heroes.get(n, ())) == 1:
                return n
        return None

    # ---- 결과
    def summary(self, path: str) -> dict | None:
        mode = BG_TYPES.get(self.game_type or "")
        me = self.my_player_id()
        if not mode or me is None:
            return None
        my_ent = self.player_ent.get(me)
        pe = self.ents.get(my_ent, {}) if my_ent else {}
        hero_eid = int(pe["HERO_ENTITY"]) if pe.get("HERO_ENTITY", "").isdigit() else None
        hero = self.ents.get(hero_eid, {}) if hero_eid else {}
        lobby = []
        for eid, e in self.ents.items():
            if e.get("CARDTYPE") == "HERO" and "PLAYER_LEADERBOARD_PLACE" in e and e.get("_cid") and "PH" not in e.get("_cid", "") \
                    and "Bob" not in e.get("_cid", ""):
                cid = e["_cid"]
                lobby.append({
                    "hero": cid,
                    "place": int(e["PLAYER_LEADERBOARD_PLACE"]),
                    "name": self.names[me] if eid == hero_eid else self.opp_name(cid),
                    "me": eid == hero_eid,
                    "tier": int(e.get("PLAYER_TECH_LEVEL", "0") or 0) or None,
                    "_seq": e.get("_placeSeq", 0),
                })
        # 같은 영웅이 여러 번(전투 복사본) 잡히면 나를 우선하고, 아니면 가장 나중에 등수가 바뀐 것을 쓴다
        best: dict[str, dict] = {}
        for x in lobby:
            k = base_id(x["hero"])
            cur = best.get(k)
            if cur is None or (x["me"] and not cur["me"]) or (x["me"] == cur["me"] and x["_seq"] > cur["_seq"]):
                best[k] = x
        # 같은 라운드에 탈락한 두 명은 등수 값이 겹칠 수 있다(오래된 값). 내 등수는 그대로 두고 나머지를 빈 자리에 차례로 넣는다.
        ordered = sorted(best.values(), key=lambda x: (x["place"], 0 if x["me"] else 1, -x["_seq"]))
        my_place = next((x["place"] for x in ordered if x["me"]), None)
        free = [p for p in range(1, len(ordered) + 1) if p != my_place]
        for x in ordered:
            if not x["me"]:
                x["place"] = free.pop(0)
        uniq = [{k: v for k, v in x.items() if k != "_seq"} for x in sorted(ordered, key=lambda x: x["place"])]
        race_cards = defaultdict(set)
        trinkets = []
        for e in self.ents.values():
            if e.get("IS_BACON_POOL_MINION") == "1" and e.get("CARDRACE") in TRIBES:
                race_cards[e["CARDRACE"]].add(e.get("_cid"))
            # 제시됐던 장신구가 아니라 실제로 산(PLAY 구역) 것만
            cid = e.get("_cid") or ""
            if e.get("CARDTYPE") == "BATTLEGROUND_TRINKET" and e.get("CONTROLLER") == str(me) and e.get("ZONE") == "PLAY" \
                    and cid and not cid.endswith(("_1st", "_2nd")):
                trinkets.append(cid)
        tribes = sorted([r for r, s in race_cards.items() if len(s) >= 3], key=lambda r: -len(race_cards[r]))[:5]
        placement = int(hero["PLAYER_LEADERBOARD_PLACE"]) if hero.get("PLAYER_LEADERBOARD_PLACE", "").isdigit() else None
        hero_cid = hero.get("_cid")
        if not hero_cid or "HERO_PH" in hero_cid:
            return None
        start_ts = int(time.mktime(self.start.timetuple()))
        return {
            "id": f"{self.start.strftime('%Y%m%dT%H%M%S')}-{hero_cid}",
            "start": start_ts,
            "end": int(time.mktime(self.end.timetuple())) if self.end else None,
            "complete": self.result in ("WON", "LOST"),
            "mode": mode,
            "player": self.names.get(me),
            "hero": hero_cid,
            "placement": placement,
            "rounds": self.max_turn,
            "tavernTier": int(pe.get("PLAYER_TECH_LEVEL", "0") or 0) or (uniq and next((x["tier"] for x in uniq if x["me"]), None)),
            "tribes": tribes,
            "board": [{k: v for k, v in b.items() if k != "pos"} for b in self.board],
            "trinkets": list(dict.fromkeys(trinkets)),
            "lobby": uniq,
            "source": os.path.basename(os.path.dirname(path)),
        }


def base_id(cid: str) -> str:
    return re.sub(r"_SKIN_.*$", "", cid or "")


class PowerParser:
    """줄을 하나씩 먹이는 스트리밍 파서. 실시간 감시에서도 같은 객체를 이어 쓴다."""

    def __init__(self, session_dir: str):
        self.session_dir = session_dir
        self.base = session_start(os.path.basename(session_dir)) or datetime.now()
        self.day = 0
        self.last_secs = -1
        self.game: Game | None = None
        self.games: list[dict] = []
        self.cur: int | None = None   # 이어지는 tag= 줄이 붙을 엔티티
        self.cur_kind: str | None = None
        self.path = os.path.join(session_dir, "Power.log")

    def _ts(self, h: str, m: str, s: str) -> datetime:
        secs = int(h) * 3600 + int(m) * 60 + int(s)
        base_secs = self.base.hour * 3600 + self.base.minute * 60 + self.base.second
        if self.last_secs >= 0 and secs + 3600 < self.last_secs:
            self.day += 1  # 자정을 넘김
        self.last_secs = secs
        d = self.base.date() + timedelta(days=self.day)
        if self.day == 0 and secs + 60 < base_secs:
            d = d + timedelta(days=1)
        return datetime(d.year, d.month, d.day) + timedelta(seconds=secs)

    def finish(self):
        if self.game:
            s = self.game.summary(self.path)
            if s:
                self.games.append(s)
        self.game = None

    def feed(self, line: str):
        m = LINE.match(line)
        if not m:
            return
        ts = self._ts(m.group(1), m.group(2), m.group(3))
        body = m.group(5).strip()
        g = self.game

        if body == "CREATE_GAME":
            self.finish()
            self.game = Game(ts)
            self.cur, self.cur_kind = None, None
            return
        if g is None:
            return

        t = TAG_LINE.match(body)
        if t and self.cur is not None:
            g.tag(self.cur, t.group(1), t.group(2))
            return
        self.cur = None

        mm = GAME_ENT.match(body)
        if mm:
            g.game_ent = int(mm.group(1))
            self.cur = g.game_ent
            return
        mm = PLAYER_DEF.match(body)
        if mm:
            eid, pid = int(mm.group(1)), int(mm.group(2))
            g.player_ent[pid] = eid
            self.cur = eid
            return
        if m.group(4) == "Game":
            mm = GAME_TYPE.match(body)
            if mm:
                g.game_type = mm.group(1)
                return
            mm = PLAYER_NAME.match(body)
            if mm:
                g.names[int(mm.group(1))] = mm.group(2).strip()
            return
        mm = CREATE.match(body)
        if mm:
            new_id, upd, show, change, cid = mm.groups()
            ref = new_id or upd or show or change
            eid = int(new_id) if new_id else g.resolve(ref)
            if eid is not None:
                if cid:
                    g.ents[eid]["_cid"] = cid
                self.cur = eid
            return
        mm = TAG_CHANGE.match(body)
        if mm:
            ref, k, v = mm.groups()
            eid = g.resolve(ref)
            if eid is None:
                return
            g.tag(eid, k, v)
            me = g.my_player_id()
            if k == "HERO_ENTITY" and v.isdigit():
                # 밥 엔티티가 상대 이름을 달고 상대 영웅(복사본)을 가리킴 -> 상대 이름 기록
                bob = g.bob_player_id()
                if bob is not None and eid == g.player_ent.get(bob):
                    name = g.names.get(bob)
                    cid = g.ents.get(int(v), {}).get("_cid")
                    if name and cid and "Bob" not in cid and "PH" not in cid:
                        g.name_heroes[name].add(base_id(cid))
                        if name not in g.opp_names[base_id(cid)]:
                            g.opp_names[base_id(cid)].append(name)
            if k == "PLAYSTATE" and me is not None and eid == g.player_ent.get(me) and v in ("WON", "LOST"):
                g.result = v
                g.end = ts
            elif k == "STATE" and v == "COMPLETE" and eid == g.game_ent and g.end is None:
                g.end = ts
            return


def parse_session(session_dir: str) -> list[dict]:
    """세션 폴더 하나를 처음부터 읽는다 (Power_old.log -> Power.log 순서)."""
    p = PowerParser(session_dir)
    for name in ("Power_old.log", "Power.log"):
        fp = os.path.join(session_dir, name)
        if os.path.exists(fp):
            with open(fp, encoding="utf-8", errors="replace") as f:
                for line in f:
                    p.feed(line)
    p.finish()
    return p.games


def find_log_root() -> str | None:
    for base in (r"C:\Program Files (x86)\Hearthstone", r"C:\Program Files\Hearthstone",
                 r"D:\Hearthstone", r"D:\Program Files (x86)\Hearthstone", r"E:\Hearthstone"):
        if os.path.isdir(os.path.join(base, "Logs")):
            return os.path.join(base, "Logs")
    return None


if __name__ == "__main__":
    import json
    import sys
    sys.stdout.reconfigure(encoding="utf-8")
    root = sys.argv[1] if len(sys.argv) > 1 else find_log_root()
    dirs = sorted(d for d in os.listdir(root) if d.startswith("Hearthstone_"))
    for d in dirs[-int(sys.argv[2]) if len(sys.argv) > 2 else 0:]:
        t0 = time.time()
        gs = parse_session(os.path.join(root, d))
        for g in gs:
            print(json.dumps({k: g[k] for k in ("id", "mode", "player", "hero", "placement", "rounds", "tavernTier", "tribes", "complete")},
                             ensure_ascii=False))
            print("  board", [(b["cardId"], b["atk"], b["health"], b["golden"]) for b in g["board"]])
            print("  lobby", [(x["place"], x["hero"], x["name"]) for x in g["lobby"]], "trinkets", g["trinkets"])
        print(f"# {d}: {len(gs)} games, {time.time() - t0:.1f}s")
