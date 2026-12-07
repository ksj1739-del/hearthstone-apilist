"""전장 기록 PC 에이전트. 하스스톤 로그를 감시해 판 기록을 만들고, 같은 와이파이의 폰 앱에 넘겨준다.

    python pc_agent/hs_bg_agent.py            # 감시 + 서버 (기본 포트 8765)
    python pc_agent/hs_bg_agent.py --once     # 지금까지의 로그만 정리하고 끝
    pythonw pc_agent/hs_bg_agent.py           # 창 없이 (시작 프로그램용, install_startup.ps1)

- 판 기록은 %LOCALAPPDATA%\\hs-bg-agent\\matches.json 에 쌓인다. 하스스톤이 오래된 로그 폴더를 지워도 남는다.
- 폰 앱 설정의 'PC 연동 주소'에 시작할 때 출력되는 http://<PC IP>:8765 를 넣는다.
- 처음 실행하면 Windows 방화벽이 '개인 네트워크' 허용을 묻는다. 허용해야 폰에서 닿는다.
- 읽기 전용이다. 하스스톤 프로세스나 메모리는 건드리지 않고 로그 파일만 읽는다.
"""
from __future__ import annotations

import html
import json
import os
import re
import socket
import subprocess
import sys
import threading
import time
from collections import Counter
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from bg_log_parser import find_log_root, parse_session  # noqa: E402
import hdt_reader  # noqa: E402

VERSION = 1
REPO = Path(__file__).resolve().parent.parent       # 이 폴더가 GitHub 저장소 클론이다
CONFIG = Path(__file__).resolve().parent / "config.json"
PORT = int(os.environ.get("HS_BG_PORT", "8765"))
DATA = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hs-bg-agent"
STATE = DATA / "state.json"
MATCHES = DATA / "matches.json"
LOG = DATA / "agent.log"

lock = threading.Lock()
store: dict = {"version": VERSION, "updatedAt": 0, "games": {}, "sessions": {}}
hdt_games: list[dict] = []
hdt_sig: list = []
last_published: dict[str, str] = {}


def config() -> dict:
    """pc_agent/config.json. publish: GitHub 에 올릴 배틀태그 (다른 계정 판은 올리지 않는다)."""
    try:
        return json.loads(CONFIG.read_text(encoding="utf-8"))
    except Exception:
        return {}


def slug(battletag: str) -> str:
    """DarkThorn#31181 -> DarkThorn-31181 (앱 PcSync.slug 와 같다)"""
    return battletag.replace("#", "-").replace("/", "_").strip()


def refresh_hdt() -> bool:
    global hdt_games, hdt_sig
    sig = hdt_reader.mtime_sig()
    if sig == hdt_sig:
        return False
    try:
        hdt_games = hdt_reader.read_all()
        hdt_sig = sig
        log(f"HDT 기록 {len(hdt_games)}판 읽음")
        return True
    except Exception as e:
        log(f"HDT 읽기 실패 {e!r}")
        return False


def merged_games() -> list[dict]:
    """로그 판 + HDT(MMR 전후·정확한 등수). 로그가 없는 옛 판은 HDT 만으로 넣는다."""
    with lock:
        logs = [dict(g) for g in store["games"].values()]
    names = Counter(g.get("player") for g in hdt_games if g.get("player"))
    names.update(g.get("player") for g in logs if g.get("player"))
    default_player = names.most_common(1)[0][0] if names else None
    used = set()
    for g in logs:
        h = hdt_reader.match(hdt_games, g["start"], tolerance=180)
        if h:
            used.add(h["start"])
            g["ratingBefore"] = h.get("ratingBefore")
            g["ratingAfter"] = h.get("ratingAfter")
            if h.get("placement"):
                g["placement"] = h["placement"]
    out = logs
    for h in hdt_games:
        if h["start"] in used:
            continue
        out.append({
            "id": f"hdt-{h['start']}", "start": h["start"], "end": h.get("end"), "complete": True,
            "mode": h.get("mode", "solo"), "player": h.get("player") or default_player,
            "hero": h.get("hero") or "", "placement": h.get("placement"), "rounds": 0, "tavernTier": None,
            "tribes": [], "board": [], "trinkets": [], "lobby": [],
            "ratingBefore": h.get("ratingBefore"), "ratingAfter": h.get("ratingAfter"), "source": "hdt",
        })
    return sorted(out, key=lambda g: -g["start"])


def publish(games: list[dict]):
    """config.json 의 publish 배틀태그 판을 저장소 data/players/<이름-숫자>.json 으로 올린다.
    폰 앱은 이 파일을 배틀태그로 받는다 (집 밖에서도). 상대 이름은 빼고 영웅·순위만 남긴다."""
    tags = config().get("publish") or []
    if not tags or not (REPO / ".git").exists():
        return
    changed = []
    for tag in tags:
        mine = [g for g in games if (g.get("player") or "").lower() == tag.lower()]
        public = []
        for g in mine:
            p = dict(g)
            p["lobby"] = [{k: v for k, v in x.items() if k != "name" or x.get("me")} for x in g.get("lobby", [])]
            p.pop("source", None)
            public.append(p)
        body = json.dumps({"version": VERSION, "player": tag, "updatedAt": int(time.time()), "games": public},
                          ensure_ascii=False, separators=(",", ":"))
        key = json.dumps(public, sort_keys=True)
        if last_published.get(tag) == key:
            continue
        path = REPO / "data" / "players" / f"{slug(tag)}.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        old = path.read_text(encoding="utf-8") if path.exists() else ""
        if json.loads(old or "{}").get("games") == public:
            last_published[tag] = key
            continue
        path.write_text(body, encoding="utf-8")
        last_published[tag] = key
        changed.append(str(path.relative_to(REPO)).replace("\\", "/"))
    # 앱은 이 목록으로 파일을 찾는다 (raw.githubusercontent 는 대소문자를 구분해서, 앱에 Darkthorn 처럼
    # 다르게 등록하면 404 가 난다. #숫자 없이 등록해도 이름으로 찾는다).
    idx_path = REPO / "data" / "players" / "index.json"
    idx = {"version": VERSION, "players": [{"battletag": t, "file": f"{slug(t)}.json"} for t in tags]}
    idx_text = json.dumps(idx, ensure_ascii=False, indent=1)
    if not idx_path.exists() or idx_path.read_text(encoding="utf-8") != idx_text:
        idx_path.parent.mkdir(parents=True, exist_ok=True)
        idx_path.write_text(idx_text, encoding="utf-8")
        changed.append("data/players/index.json")
    if not changed:
        return
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0")

    def git(*args):
        return subprocess.run(["git", "-C", str(REPO), *args], capture_output=True, text=True, env=env, timeout=120,
                              encoding="utf-8", errors="replace",
                              creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    try:
        git("add", *changed)
        r = git("-c", "user.name=hs-bg-agent", "-c", "user.email=hs-bg-agent@users.noreply.github.com",
                "commit", "-m", f"내 판 기록: {', '.join(tags)}", "--", *changed)
        if r.returncode != 0 and "nothing to commit" not in (r.stdout + r.stderr):
            log(f"commit 실패: {r.stderr.strip()[:200]}")
            return
        git("pull", "--rebase", "--autostash", "-q")
        r = git("push", "-q")
        log("GitHub 에 올림: " + ", ".join(changed) if r.returncode == 0 else f"push 실패: {r.stderr.strip()[:200]}")
    except Exception as e:
        log(f"올리기 오류 {e!r}")


def log(msg: str):
    line = time.strftime("%Y-%m-%d %H:%M:%S ") + msg
    try:
        print(line, flush=True)
    except Exception:
        pass
    try:
        DATA.mkdir(parents=True, exist_ok=True)
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    except Exception:
        pass


def load():
    global store
    try:
        s = json.loads(STATE.read_text(encoding="utf-8"))
        if s.get("version") == VERSION:
            store = s
    except Exception:
        pass


def save():
    DATA.mkdir(parents=True, exist_ok=True)
    games = merged_games()
    with lock:
        store["updatedAt"] = int(time.time())
        state = json.dumps(store, ensure_ascii=False)
        out = json.dumps({"version": VERSION, "updatedAt": store["updatedAt"], "players": players(), "games": games},
                         ensure_ascii=False)
    for path, text in ((STATE, state), (MATCHES, out)):
        tmp = path.with_suffix(".tmp")
        tmp.write_text(text, encoding="utf-8")
        tmp.replace(path)
    # 게임 중에는 올리지 않는다(끝난 판만 바뀜). git 은 느릴 수 있어 따로 돈다.
    if "--once" not in sys.argv:
        threading.Thread(target=publish, args=(games,), daemon=True).start()


def players() -> list[str]:
    return sorted({g["player"] for g in store["games"].values() if g.get("player")})


def signature(d: Path) -> list:
    # JSON 에 저장했다 읽으면 튜플이 리스트가 되므로 처음부터 리스트로 둔다 (안 그러면 켤 때마다 전부 다시 읽는다)
    return [[f.name, f.stat().st_size] for f in sorted(d.glob("Power*.log"))]


def scan(root: Path, only_latest: bool = False) -> int:
    """바뀐 세션 폴더만 다시 읽는다. 새로 생긴 판 수를 돌려준다."""
    dirs = sorted(p for p in root.iterdir() if p.is_dir() and p.name.startswith("Hearthstone_"))
    if only_latest:
        dirs = dirs[-1:]
    added = 0
    for d in dirs:
        sig = signature(d)
        if not sig or store["sessions"].get(d.name) == sig:
            continue
        t0 = time.time()
        try:
            games = parse_session(str(d))
        except Exception as e:  # 쓰는 중인 파일 등
            log(f"{d.name}: 읽기 실패 {e!r}")
            continue
        with lock:
            for g in games:
                if g["id"] not in store["games"]:
                    added += 1
                    log(f"새 판: {g['player']} {g['hero']} {g['placement']}등 ({g['rounds']}라운드)")
                store["games"][g["id"]] = g
            store["sessions"][d.name] = sig
        log(f"{d.name}: {len(games)}판, {time.time() - t0:.1f}s")
    return added


def lan_ips() -> list[str]:
    ips = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))
        ips.add(s.getsockname()[0])
        s.close()
    except Exception:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127."):
                ips.add(ip)
    except Exception:
        pass
    return sorted(ips)


def check_log_config() -> str | None:
    cfg = Path(os.environ.get("LOCALAPPDATA", "")) / "Blizzard" / "Hearthstone" / "log.config"
    if not cfg.exists():
        return f"{cfg} 가 없어요. [Power] FilePrinting=true 가 있어야 판이 기록돼요."
    text = cfg.read_text(encoding="utf-8", errors="replace")
    sec = text.split("[Power]", 1)
    if len(sec) < 2 or "FilePrinting=true" not in sec[1].split("[", 1)[0].replace(" ", "").replace("True", "true"):
        return f"{cfg} 의 [Power] 항목에 FilePrinting=true 가 없어요."
    return None


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _send(self, code: int, body: bytes, ctype: str):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path.split("?")[0]
        if path.startswith("/players/"):
            # 앱이 GitHub 피드와 같은 주소 모양으로 배틀태그별 판을 받을 수 있게
            p = REPO / "data" / path.lstrip("/")
            if p.exists():
                return self._send(200, p.read_bytes(), "application/json; charset=utf-8")
            return self._send(404, b"not found", "text/plain")
        if path in ("/matches.json", "/api/matches"):
            body = MATCHES.read_bytes() if MATCHES.exists() else b'{"games":[]}'
            return self._send(200, body, "application/json; charset=utf-8")
        if path == "/status":
            with lock:
                st = {"ok": True, "version": VERSION, "games": len(store["games"]), "players": players(),
                      "updatedAt": store["updatedAt"]}
            return self._send(200, json.dumps(st, ensure_ascii=False).encode(), "application/json; charset=utf-8")
        if path == "/":
            with lock:
                games = sorted(store["games"].values(), key=lambda g: -g["start"])[:50]
            rows = "".join(
                f"<tr><td>{time.strftime('%m/%d %H:%M', time.localtime(g['start']))}</td><td>{html.escape(g.get('player') or '')}</td>"
                f"<td>{html.escape(g['hero'])}</td><td><b>{g.get('placement') or '?'}</b></td><td>{g['rounds']}</td>"
                f"<td>{', '.join(g['tribes'])}</td></tr>" for g in games)
            page = (f"<!doctype html><meta charset=utf-8><title>전장 기록 PC</title>"
                    f"<body style='font-family:sans-serif;background:#14110e;color:#f2ebdd'><h2>전장 기록 PC 에이전트</h2>"
                    f"<p>{len(store['games'])}판 · 폰 앱 설정의 PC 연동 주소에 이 페이지 주소를 넣으세요.</p>"
                    f"<table cellpadding=6><tr><th>시각</th><th>배틀태그</th><th>영웅</th><th>등수</th><th>라운드</th><th>종족</th></tr>{rows}</table>")
            return self._send(200, page.encode("utf-8"), "text/html; charset=utf-8")
        self._send(404, b"not found", "text/plain")


def serve():
    srv = ThreadingHTTPServer((os.environ.get("HS_BG_BIND", "0.0.0.0"), PORT), Handler)
    srv.serve_forever()


def main():
    once = "--once" in sys.argv
    root = Path(find_log_root() or "")
    if not root.is_dir():
        log("하스스톤 Logs 폴더를 찾지 못했어요. HS_LOG_ROOT 환경 변수로 지정하세요.")
        root = Path(os.environ.get("HS_LOG_ROOT", ""))
        if not root.is_dir():
            sys.exit(1)
    warn = check_log_config()
    if warn:
        log("경고: " + warn)
    load()
    refresh_hdt()
    added = scan(root)
    save()
    log(f"로그 폴더 {root} · 저장된 판 {len(store['games'])}개 (새로 {added}) · 배틀태그 {players()}")
    if once:
        publish(merged_games())  # 데몬 스레드는 바로 죽으므로 여기서는 직접 기다린다
        return
    threading.Thread(target=serve, daemon=True).start()
    for ip in lan_ips():
        log(f"폰 앱 설정 > PC 연동 주소: http://{ip}:{PORT}")
    last_sig = None
    while True:
        time.sleep(10)
        try:
            dirs = sorted(p for p in root.iterdir() if p.is_dir() and p.name.startswith("Hearthstone_"))
            if not dirs:
                continue
            sig = (dirs[-1].name, signature(dirs[-1]))
            hdt_changed = refresh_hdt()
            if sig != last_sig or hdt_changed:
                last_sig = sig
                scan(root, only_latest=True)
                save()
        except Exception as e:
            log(f"감시 오류 {e!r}")


if __name__ == "__main__":
    if sys.stdout is None or "pythonw" in os.path.basename(sys.executable).lower():
        sys.stdout = open(os.devnull, "w", encoding="utf-8")
    else:
        sys.stdout.reconfigure(encoding="utf-8")
    main()
