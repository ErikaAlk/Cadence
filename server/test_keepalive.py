"""保活服务的自检。跑：python test_keepalive.py

只钉三件会真的坏事的：cookie 注入、死会话不许注册、活会话收得下。
探测本身打真实教务，这里替换掉。
"""

import http.client
from contextlib import ExitStack, closing
import threading
import unittest
from http.server import ThreadingHTTPServer

import keepalive


class RegistrationTest(unittest.TestCase):
    def test_probe_results_preserve_newer_registrations_and_network_errors(self):
        original = keepalive._sessions.copy()
        self.addCleanup(keepalive._sessions.update, original)
        self.addCleanup(keepalive._sessions.clear)
        keepalive._sessions.clear()
        snapshot = dict.fromkeys(("renewed", "expired", "offline", "valid"), 1.0)
        keepalive._sessions.update(snapshot)
        keepalive._sessions["renewed"] = 2.0
        results = {"expired": False, "offline": None, "valid": True, "renewed": False}
        self.assertEqual((3, 1), keepalive._apply_results(snapshot, results))
        self.assertNotIn("expired", keepalive._sessions)
        self.assertEqual(2.0, keepalive._sessions["renewed"])
        self.assertEqual(1.0, keepalive._sessions["offline"])
        self.assertGreater(keepalive._sessions["valid"], 1.0)

    def test_registration_capacity_keeps_health_available(self):
        with ThreadingHTTPServer(("127.0.0.1", 0), keepalive.Handler) as server, ExitStack() as cleanup:
            worker = threading.Thread(target=server.serve_forever)
            worker.start()
            cleanup.callback(worker.join)
            cleanup.callback(server.shutdown)
            for _ in range(keepalive.MAX_REGISTRATIONS):
                self.assertTrue(keepalive._registration_slots.acquire(blocking=False))
                cleanup.callback(keepalive._registration_slots.release)
            with closing(http.client.HTTPConnection(*server.server_address, timeout=5)) as client:
                client.request("GET", "/health")
                with client.getresponse() as response:
                    self.assertEqual(200, response.status)
            self.assertEqual(503, post(server.server_port, "registration-capacity"))

    def test_invalid_length(self):
        with ThreadingHTTPServer(("127.0.0.1", 0), keepalive.Handler) as server:
            worker = threading.Thread(target=server.handle_request)
            worker.start()
            connection = http.client.HTTPConnection(*server.server_address, timeout=5)
            connection.request("POST", "/keepalive", b"", {"Content-Length": "invalid"})
            self.assertEqual(400, connection.getresponse().status)
            connection.close()
            worker.join()


def post(port, body):
    with closing(http.client.HTTPConnection("127.0.0.1", port, timeout=5)) as c:
        c.request("POST", "/keepalive", body.encode())
        with c.getresponse() as response:
            return response.status


def main():
    srv = ThreadingHTTPServer(("127.0.0.1", 0), keepalive.Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    port = srv.server_address[1]

    keepalive.alive = lambda c: True
    assert post(port, "83FF9127C44809A95FC1B90FD3BB5E44.TA2") == 204
    assert len(keepalive._sessions) == 1

    # 换行 / 分号能往请求头里塞东西，必须挡在解析这一层
    for bad in ["a; Path=/", "a\r\nX-Evil: 1", "", " "]:
        assert post(port, bad) == 400, bad
    assert len(keepalive._sessions) == 1

    keepalive.alive = lambda c: False
    assert post(port, "DEADBEEF00000000000000000000000") == 400
    assert len(keepalive._sessions) == 1, "死会话不该被收下"

    c = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    c.request("GET", "/health")
    r = c.getresponse()
    assert r.status == 200 and b'"sessions": 1' in r.read()

    srv.shutdown()
    print("全过")


if __name__ == "__main__":
    main()
