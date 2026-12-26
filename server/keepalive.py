#!/usr/bin/env python3
"""兰大教务会话保活。

**为什么存在。** 教务的 JSESSIONID 空闲几小时就失效，而 Cadence 只在你打开 App 时
同步，隔一会儿再开就得重登。这里替你按时碰一下。

**买到的是「一天重登一次」，不是「永不失效」。** 2026-09-01 实测：每 10 分钟碰一次，
连续 84 次 alive，`00:00`~`00:10` 之间整批变 302——教务自己在午夜清会话，保活拦不住。
（登录约 10:00、死在 00:05，也可能是 14 小时绝对上限，对这个服务没区别。）

**不做鉴权。** 注册时拿这个 cookie 真去请求一次，活的才收：没有有效会话就注册不进来，
自限。也就没有 token 要发给同学、没有账号要管。

**不落盘。** 重启即空，App 下次打开会自己重新注册。反正会话活不过午夜，
持久化那点代码换不来任何东西。
"""

import json
import logging
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 8779
PING_SECONDS = 600
MAX_SESSIONS = 200
MAX_BODY = 4096
MAX_REGISTRATIONS = 8
MAX_PROBES = 8

# 教务的落地页。有效会话直接 200；失效会 302 往登录链上跳。
PROBE_URL = "https://jwk.lzu.edu.cn/academic/index_frame.jsp"
UA = ("Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/140.0.0.0 Mobile Safari/537.36")

log = logging.getLogger("keepalive")

# cookie 值 -> 最近一次确认还活着的时间戳
_sessions: dict[str, float] = {}
_lock = threading.Lock()
_registration_slots = threading.BoundedSemaphore(MAX_REGISTRATIONS)


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """不跟跳转。

    跟下去会经过 `login/lzu/loginIds6Valid.jsp`，那个入口会重新走一遍 SSO，
    **把手上有效的会话冲掉**（见 Cadence CLAUDE.md 第四节）。这里只要知道
    「200 还是 302」，没有任何理由再往下跳。
    """

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


_opener = urllib.request.build_opener(_NoRedirect)


def alive(cookie: str) -> bool | None:
    req = urllib.request.Request(
        PROBE_URL,
        headers={"Cookie": f"JSESSIONID={cookie}", "User-Agent": UA},
    )
    try:
        with _opener.open(req, timeout=25) as r:
            return True if r.status == 200 else None
    except urllib.error.HTTPError as error:
        error.close()
        return False if error.code in (301, 302, 303, 307, 308, 401, 403) else None
    except (OSError, HTTPException) as e:
        log.warning("探测失败（网络）：%s", e.__class__.__name__)
        return None


def _apply_results(cookies: dict[str, float], results: dict[str, bool | None]) -> tuple[int, int]:
    with _lock:
        now = time.monotonic()
        removed = 0
        for cookie, result in results.items():
            if _sessions.get(cookie) != cookies[cookie]:
                continue
            if result is False:
                del _sessions[cookie]
                removed += 1
            elif result is True:
                _sessions[cookie] = now
        return len(_sessions), removed


def _ping_loop() -> None:
    with ThreadPoolExecutor(max_workers=MAX_PROBES) as workers:
        deadline = time.monotonic() + PING_SECONDS
        while True:
            time.sleep(max(0, deadline - time.monotonic()))
            deadline = time.monotonic() + PING_SECONDS
            with _lock:
                cookies = _sessions.copy()
            # 网络操作在锁外完成。整轮结束后才启动下一轮，慢请求不会产生积压。
            results = dict(zip(cookies, workers.map(alive, cookies)))
            count, removed = _apply_results(cookies, results)
            log.info("保活 %d 个，本轮移除 %d 个", count, removed)


class Handler(BaseHTTPRequestHandler):
    server_version = "cadence-keepalive"
    timeout = 15

    def _send(self, code: int, body: bytes = b"") -> None:
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self) -> None:
        if self.path != "/health":
            return self._send(404)
        with _lock:
            n = len(_sessions)
        self._send(200, json.dumps({"sessions": n}).encode())

    def do_POST(self) -> None:
        if self.path != "/keepalive":
            return self._send(404)
        lengths = self.headers.get_all("Content-Length", [])
        if len(lengths) != 1 or "Transfer-Encoding" in self.headers:
            return self._send(400)
        raw = lengths[0].strip()
        if len(raw) > len(str(MAX_BODY)) or not raw.isascii() or not raw.isdecimal():
            return self._send(400)
        length = int(raw)
        if not 0 < length <= MAX_BODY:
            return self._send(400)
        body = self.rfile.read(length)
        if len(body) != length or not body.isascii():
            return self._send(400)
        cookie = body.decode("ascii")
        # 只收 JSESSIONID 长得出来的样子，别让任意字符串进到请求头里
        if not cookie or not all(c.isalnum() or c in ".-_" for c in cookie):
            return self._send(400)
        with _lock:
            known = cookie in _sessions
            full = len(_sessions) >= MAX_SESSIONS
        if known:
            return self._send(204)
        if full:
            return self._send(503)
        # 鉴权就是这一步：拿它真去请求一次，活的才收
        if not _registration_slots.acquire(blocking=False):
            return self._send(503)
        try:
            result = alive(cookie)
        finally:
            _registration_slots.release()
        if result is None:
            return self._send(503)
        if not result:
            return self._send(400, b'{"error":"session dead"}')
        with _lock:
            accepted = cookie in _sessions or len(_sessions) < MAX_SESSIONS
            if accepted:
                _sessions[cookie] = time.monotonic()
            count = len(_sessions)
        if not accepted:
            return self._send(503)
        log.info("收下一个新会话，现在 %d 个", count)
        self._send(204)

    def log_message(self, *args) -> None:
        pass                  # 默认那份 access log 会把 cookie 写进 journald


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s")
    threading.Thread(target=_ping_loop, daemon=True).start()
    log.info("听 %d，每 %d 秒碰一次", PORT, PING_SECONDS)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
