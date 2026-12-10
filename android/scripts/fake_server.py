#!/usr/bin/env python3
"""開発専用の偽サーバー。127.0.0.1:8787 で待ち受け、テスト用の JSON を返す(標準ライブラリのみ)。

本番の検索は Keepa のトークンと無料枠を使うので、画面の確認には使えない。エミュレータからは
http://10.0.2.2:8787 で届く。受け取った要求は標準出力へ1行ずつ出す(確認用の受信記録)。
"""
import base64
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

FIXTURES = Path(__file__).resolve().parent.parent / "app/src/test/resources/fixtures"
# 8x8 の単色(青)PNG。商品画像の読み込み成功の表示を確かめるため。
TEST_PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAIAAABLbSncAAAAEUlEQVR4nGOwbvqGFTEMLQkAT35swc7BrU0AAAAASUVORK5CYII="
)
remaining = 4  # 通常の検索のたびに1減る(0 で止まる)


def fixture(name):
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


def shifted_graph():
    """時刻が古いと3ヶ月の表示が直線だけになるので、最後の点が今になるようにずらす。"""
    data = fixture("graph-data.json")
    series = data["series"]
    last = max((p[0] for pts in series.values() for p in pts), default=0)
    delta = int(time.time()) - last
    for pts in series.values():
        for p in pts:
            p[0] += delta
    return data


class Handler(BaseHTTPRequestHandler):
    def reply(self, status, body, content_type="application/json; charset=utf-8"):
        raw = body if isinstance(body, bytes) else json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        global remaining
        url = urlparse(self.path)
        query = parse_qs(url.query)
        print(f"GET {self.path}", flush=True)
        if url.path == "/health":
            self.reply(200, b"ok", "text/plain")
        elif url.path == "/img/test.png":
            self.reply(200, TEST_PNG, "image/png")
        elif url.path == "/api/notice":
            self.reply(200, fixture("notice.json"))
        elif url.path == "/api/search":
            code = query.get("code", [""])[0]
            if code == "0000000000000":
                self.reply(200, {"codeType": "unresolved"})
            elif code == "9990000000001":
                self.reply(429, {"error": "quota_exceeded", "quota": {"unitsRemaining": 0}})
            elif code == "9990000000002":
                self.reply(429, {"error": "keepa_busy", "message": "混み合っているので時間を空けてお試しください。"})
            elif code == "9990000000003":
                self.reply(502, b"<html><body>Bad Gateway</body></html>", "text/html")
            else:
                data = fixture("search-keepa.json")
                data["imageUrl"] = "http://10.0.2.2:8787/img/test.png"
                data["quota"] = {"unitsRemaining": remaining}
                remaining = max(0, remaining - 1)
                self.reply(200, data)
        elif url.path == "/api/graph-data":
            self.reply(200, shifted_graph())
        else:
            self.reply(404, {"error": "not_found"})

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    server = HTTPServer(("127.0.0.1", 8787), Handler)
    print("fake server: http://127.0.0.1:8787", file=sys.stderr, flush=True)
    server.serve_forever()
