"""수집기 공용 HTTP. 표준 라이브러리만 쓴다.

- 고정 UA: curl 기본 UA 는 블리자드가 403 을 준다 (조사 문서 §2, §3).
- gzip 은 Content-Encoding 이든 파일 자체(.gz.json)든 풀어 준다.
- 502·타임아웃은 지수 대기로 재시도한다.
"""
from __future__ import annotations

import gzip
import json
import time
import urllib.error
import urllib.request

UA = "hs-bg-app/0.1 (+https://github.com/ksj1739-del; personal, non-commercial)"
DELAY = 0.25


class FetchError(RuntimeError):
    pass


def get_bytes(url: str, retries: int = 4, timeout: int = 60) -> bytes:
    last = None
    for attempt in range(retries + 1):
        req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json,*/*",
                                                   "Accept-Encoding": "gzip"})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                body = r.read()
            time.sleep(DELAY)
            if body[:2] == b"\x1f\x8b":
                body = gzip.decompress(body)
            return body
        except urllib.error.HTTPError as e:
            last = f"HTTP {e.code}"
            if e.code not in (429, 500, 502, 503, 504):
                raise FetchError(f"{url} -> {last}") from e
        except Exception as e:  # 네트워크
            last = repr(e)
        time.sleep(2 * (attempt + 1))
    raise FetchError(f"{url} -> {last} (재시도 {retries}회 실패)")


def get_json(url: str, **kw):
    body = get_bytes(url, **kw)
    try:
        return json.loads(body.decode("utf-8"))
    except Exception as e:
        raise FetchError(f"{url} -> JSON 아님: {body[:120]!r}") from e


def write_json(path, data, compact: bool = True) -> None:
    """임시 파일에 쓰고 교체한다. 중간에 끊겨도 기존 파일이 깨지지 않는다."""
    from pathlib import Path
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_suffix(p.suffix + ".tmp")
    text = json.dumps(data, ensure_ascii=False, separators=(",", ":") if compact else None,
                      indent=None if compact else 1)
    tmp.write_text(text, encoding="utf-8")
    tmp.replace(p)


def read_json(path, default=None):
    from pathlib import Path
    p = Path(path)
    if not p.exists():
        return default
    return json.loads(p.read_text(encoding="utf-8"))
