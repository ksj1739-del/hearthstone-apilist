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
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from bg_log_parser import find_log_root, parse_session  # noqa: E402

VERSION = 1
PORT = int(os.environ.get("HS_BG_PORT", "8765"))
DATA = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hs-bg-agent"
STATE = DATA / "state.json"
MATCHES = DATA / "matches.json"
LOG = DATA / "agent.log"

lock = threading.Lock()
store: dict = {"version": VERSION, "updatedAt": 0, "games": {}, "sessions": {}}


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
    with lock:
        store["updatedAt"] = int(time.time())
        state = json.dumps(store, ensure_ascii=False)
        games = sorted(store["games"].values(), key=lambda g: -g["start"])
        out = json.dumps({"version": VERSION, "updatedAt": store["updatedAt"], "players": players(), "games": games},
                         ensure_ascii=False)
    for path, text in ((STATE, state), (MATCHES, out)):
        tmp = path.with_suffix(".tmp")
        tmp.write_text(text, encoding="utf-8")
        tmp.replace(path)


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
    added = scan(root)
    save()
    log(f"로그 폴더 {root} · 저장된 판 {len(store['games'])}개 (새로 {added}) · 배틀태그 {players()}")
    if once:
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
            if sig != last_sig:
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
