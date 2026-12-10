#!/usr/bin/env python3
"""開発専用の偽サーバー。127.0.0.1:8787 で待ち受け、テスト用の JSON を返す(標準ライブラリのみ)。

本番の検索は Keepa のトークンと無料枠を使うので、画面の確認には使えない。エミュレータからは
http://10.0.2.2:8787 で届く。受け取った要求は標準出力へ1行ずつ出す(確認用の受信記録)。
"""
import base64
import gzip
import html
import json
import re
import subprocess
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
# 画面確認用の切り替え。/api/graph-data は Pro 以外で quota を今の残量に合わせる(連携ヘッダー付きは1消費・0なら429、なしは消費せず)。
# GET /debug/graph?fail=1 で /api/graph-data が 500、rich=1 で400日分の起伏のあるデータ。
graph_fail = False
graph_rich = False
# GET /debug/rank?value=1234567 で、以後の検索応答の順位(salesRank)を差し替える(桁数の多い行の見た目確認用)。value を付けなければ戻す。
rank_override = None
# GET /debug/offers?many=1 で、以後の連携済みの検索応答(search-spapi.json)の新品オファーを8件に増やす(6件以上の「▼」とスクロールの確認用。
# fixture のファイルは書き換えず、応答を返すときに増やす。同じ内容の行も含む)。many=0 で戻す。
offers_many = False
# GET /debug/notice?level=warning&id=x&url=https://example.com&long=1 で、以後の /api/notice の応答を差し替える(none=1 で告知なし)。引数なしで戻す。
notice_override = None
# 課金の偽物。GET /debug/billing?mode=ok|expired|429|503|401|notfound で verify / refresh の応答を切り替え、
# GET /debug/billing?fail_next=N で次の N 回だけ 503 にする。最後に発行した accessToken だけを正しいものとして扱う。
billing_mode = "ok"
billing_fail_next = 0
billing_seq = 0
billing_last_access = None
# 広告の偽物。GET /debug/ads?mode=custom|empty|unknown|badimage|admob で GET /api/ads の応答を切り替える(既定 custom。
# admob は search_ad だけ Google 公式のテスト用アダプティブバナー、ほかの枠は custom)。
# POST /api/ads/event は受け取った slot・adId・kind を出力して {} を返す。
ads_mode = "custom"
# リワード枠。GET /debug/ads?rewarded=test|none で rewarded_scan を Google 公式のテスト用ユニットにする/なくす(既定 none)。
rewarded_mode = "none"
# リワードの付与の偽物。GET /debug/quota?units=N で残量を N にする。GET /debug/grant で残量を +5(上限 100)。
# GET /debug/grant?after=N は、次の N 回目の /api/quota で +5 する(広告の付与がサーバーに届くまでの遅れの再現)。
GRANT_UNITS = 5
MAX_UNITS = 100
grant_after = 0
AD_SLOT_IDS = ("search_ad", "products_bottom", "purchase_bottom", "settings_bottom")
BILLING_SESSION = "fake-session"
BILLING_ERRORS = {
    "429": (429, "billing_rate_limited", "購入状態の確認が集中しています。少し待って再度お試しください。"),
    "503": (503, "billing_unavailable", "購入状態を確認できませんでした。再購入せず、しばらくしてから再度お試しください。"),
    "401": (401, "billing_unauthorized", "購入状態を確認できませんでした。再購入せず、しばらくしてから再度お試しください。"),
    "notfound": (400, "purchase_not_found", "購入が見つかりませんでした。"),
}


FAKE_REFRESH_TOKEN = "fake-refresh-token"
FAKE_KEEPA_KEY = "fake-keepa-key"
ENCRYPT_SCRIPT = Path(__file__).resolve().parent / "fake_oauth_encrypt.js"
PK_PATTERN = re.compile(r"^[A-Za-z0-9_-]+$")
# 直近の /oauth/login で受け取った公開鍵(秘密ではないが記録には出さない)。/debug/oauth がこれで暗号化する。
last_pk = None


def valid_pk(pk):
    """base64url の 65 バイト(先頭 0x04)だけを通す。曲線上の点かどうかは node 側の暗号化が確かめる。"""
    if not pk or len(pk) > 100 or not PK_PATTERN.match(pk):
        return False
    try:
        raw = base64.urlsafe_b64decode(pk + "=" * (-len(pk) % 4))
    except ValueError:
        return False
    return len(raw) == 65 and raw[0] == 4


def encrypted_return_url(pk, mode="ok"):
    """本物のサーバーと同じ暗号化(server/src/oauth.js)で戻りの URL を作る。失敗したら None。"""
    seller = "empty_seller" if mode == "empty_seller" else "ok"
    result = subprocess.run(["node", str(ENCRYPT_SCRIPT), pk, seller], capture_output=True, text=True, timeout=20)
    return result.stdout.strip() if result.returncode == 0 else None


def return_page(url):
    """本物と同じ形の戻りページ(meta refresh、location.href、「アプリに戻る」リンク)。"""
    return ("<!DOCTYPE html>\n<html lang=\"ja\">\n<head>\n  <meta charset=\"utf-8\">\n"
            f"  <meta http-equiv=\"refresh\" content=\"0;url={html.escape(url)}\">\n"
            "  <title>Amazon連携</title>\n</head>\n<body>\n  <p>アプリに戻っています…</p>\n"
            f"  <p><a href=\"{html.escape(url)}\">アプリに戻る</a></p>\n"
            f"  <script>\n    location.href = {json.dumps(url)};\n  </script>\n</body>\n</html>\n").encode("utf-8")


def error_page(title, message):
    return (f"<!DOCTYPE html>\n<html lang=\"ja\">\n<head><meta charset=\"utf-8\"><title>{html.escape(title)}</title></head>\n"
            f"<body>\n  <h1>{html.escape(title)}</h1>\n  <p>{html.escape(message)}</p>\n</body>\n</html>").encode("utf-8")


def ads_response(mode, platform):
    """GET /api/ads の応答。platform=android のときだけ中身を返し、それ以外は空の設定。"""
    if platform != "android" or mode == "empty":
        return {"version": 1, "slots": {}, "affiliates": {}}

    def custom(slot_id):
        return {"type": "custom", "id": f"fake-{slot_id}", "imageUrl": "http://10.0.2.2:8787/img/test.png",
                "linkUrl": "https://sellira.jp/", "width": 320, "height": 50, "fit": "fill", "audience": "all"}

    slots = {slot_id: custom(slot_id) for slot_id in AD_SLOT_IDS}
    slots["rewarded_scan"] = None
    if rewarded_mode == "test":
        slots["rewarded_scan"] = {"type": "admob", "unitId": "ca-app-pub-3940256099942544/5224354917",
                                  "size": "adaptive", "audience": "all"}
    if mode == "unknown":
        slots["products_bottom"] = {"type": "video", "id": "fake-video"}
    elif mode == "admob":
        slots["search_ad"] = {"type": "admob", "unitId": "ca-app-pub-3940256099942544/9214589741",
                              "size": "adaptive", "audience": "all"}
    elif mode == "badimage":
        for slot in slots.values():
            if slot:
                slot["imageUrl"] = "not a url"
    return {"version": 1, "slots": slots, "affiliates": {}}


def fixture(name):
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


def rich_graph():
    """期間の切り替えで見た目が変わるよう、400日分の階段状データを作る(途中に在庫なしの区間も入れる)。"""
    now = int(time.time())
    day = 86400
    amazon, new, used, rank, new_count, used_count, collectible = [], [], [], [], [], [], []
    for i in range(400, 0, -7):
        t = now - i * day
        wave = (i * 37) % 11
        amazon.append([t, -1 if 150 < i < 190 else 1500 + wave * 40])
        new.append([t, 1400 + ((i * 13) % 9) * 30])
        used.append([t, 900 + ((i * 29) % 7) * 25])
        rank.append([t, 8000 + ((i * 53) % 17) * 5500])
        new_count.append([t, 3 + (i * 7) % 6])
        used_count.append([t, 10 + (i * 5) % 9])
        collectible.append([t, (i * 3) % 4])
    return {
        "series": {"amazon": amazon, "new": new, "used": used, "rank": rank,
                   "newCount": new_count, "usedCount": used_count, "collectibleCount": collectible},
        "quota": {"unitsRemaining": remaining},
    }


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

    def has_auth(self):
        return self.headers.get("Authorization") is not None

    def is_pro_request(self):
        """Authorization が最後に発行した accessToken と一致する(X-Billing-Session も正しい)ときだけ true。"""
        return (billing_last_access is not None
                and self.headers.get("Authorization") == f"Bearer {billing_last_access}"
                and self.headers.get("X-Billing-Session") == BILLING_SESSION)

    def reject_bad_authorization(self, path):
        """本物のサーバーと同じく、課金以外の経路でも Authorization が正しくなければ 401 にする。返したら true。"""
        if not self.has_auth() or path.startswith(("/debug/", "/img/")):
            return False
        if self.is_pro_request():
            return False
        self.reply(401, {"error": "billing_unauthorized",
                         "message": "購入状態を確認できませんでした。再購入せず、しばらくしてから再度お試しください。"})
        return True

    def do_GET(self):
        global remaining, rank_override, notice_override, billing_mode, billing_fail_next, ads_mode, rewarded_mode, grant_after, offers_many
        url = urlparse(self.path)
        query = parse_qs(url.query)
        # 連携の経路は pk・戻りの URL・連携のヘッダーの値を出さない(有無だけ)。
        if url.path in ("/oauth/login", "/debug/oauth"):
            print(f"GET {url.path} pk={'yes' if 'pk' in query else 'no'}", flush=True)
        else:
            has_link = "yes" if self.headers.get("X-Spapi-Refresh-Token") is not None else "no"
            print(f"GET {self.path} auth={'yes' if self.has_auth() else 'no'} link={has_link}", flush=True)
        if self.reject_bad_authorization(url.path):
            return
        pro = self.is_pro_request()
        if url.path == "/health":
            self.reply(200, b"ok", "text/plain")
        elif url.path == "/img/test.png":
            self.reply(200, TEST_PNG, "image/png")
        elif url.path == "/api/ads":
            self.reply(200, ads_response(ads_mode, query.get("platform", [""])[0]))
        elif url.path == "/debug/ads":
            if query.get("mode", [""])[0] in ("custom", "empty", "unknown", "badimage", "admob"):
                ads_mode = query["mode"][0]
            if query.get("rewarded", [""])[0] in ("test", "none"):
                rewarded_mode = query["rewarded"][0]
            self.reply(200, {"mode": ads_mode, "rewarded": rewarded_mode})
        elif url.path == "/debug/quota":
            if query.get("units", [""])[0].isdigit():
                remaining = min(MAX_UNITS, int(query["units"][0]))
            self.reply(200, {"unitsRemaining": remaining})
        elif url.path == "/debug/grant":
            if query.get("after", [""])[0].isdigit():
                grant_after = int(query["after"][0])
            else:
                remaining = min(MAX_UNITS, remaining + GRANT_UNITS)
            self.reply(200, {"unitsRemaining": remaining, "grantAfter": grant_after})
        elif url.path == "/api/notice":
            self.reply(200, notice_override if notice_override is not None else fixture("notice.json"))
        elif url.path == "/debug/billing":
            if "mode" in query and query["mode"][0] in ("ok", "expired", *BILLING_ERRORS.keys()):
                billing_mode = query["mode"][0]
            if query.get("fail_next", [""])[0].isdigit():
                billing_fail_next = int(query["fail_next"][0])
            self.reply(200, {"mode": billing_mode, "fail_next": billing_fail_next})
        elif url.path == "/api/quota" and pro:
            self.reply(200, {"unlimited": True, "reason": "pro"})
        elif url.path == "/api/quota":
            if grant_after > 0:
                grant_after -= 1
                if grant_after == 0:
                    remaining = min(MAX_UNITS, remaining + GRANT_UNITS)
            capped = remaining >= MAX_UNITS
            self.reply(200, {"unitsRemaining": remaining, "baseRemaining": remaining,
                             "adAvailable": not capped, "capReached": capped})
        elif url.path == "/oauth/login":
            self.handle_oauth_login(query)
        elif url.path == "/debug/oauth":
            self.handle_debug_oauth(query)
        elif url.path == "/api/spapi/test":
            token = self.headers.get("X-Spapi-Refresh-Token")
            if token is None:
                self.reply(200, {"ok": False, "message": "SP-API連携またはサーバーのKeepa設定が必要です"})
            elif token == FAKE_REFRESH_TOKEN:
                self.reply(200, {"ok": True})
            else:
                self.reply(200, {"ok": False, "message": "LWA token request failed: 400"})
        elif url.path == "/api/keepa-test":
            # キーの値は出力しない(有無だけ)。
            key = self.headers.get("X-Keepa-Key")
            print(f"  keepa-key={'yes' if key is not None else 'no'}", flush=True)
            if key is None:
                self.reply(400, {"error": "keepa_api_key_missing", "message": "Keepa APIキーが未設定です"})
            elif key == FAKE_KEEPA_KEY:
                self.reply(200, {"ok": True, "tokensLeft": 300})
            else:
                self.reply(200, {"ok": False, "message": "invalid key"})
        elif url.path == "/api/search":
            code = query.get("code", [""])[0]
            link_token = self.headers.get("X-Spapi-Refresh-Token")
            if link_token is not None and link_token != FAKE_REFRESH_TOKEN:
                self.reply(502, {"error": "search_failed", "message": "LWA token request failed: 400"})
            elif code == "0000000000000":
                self.reply(200, {"codeType": "unresolved"})
            elif code == "9990000000001":
                self.reply(429, {"error": "quota_exceeded", "quota": {"unitsRemaining": 0}})
            elif code == "9990000000002":
                self.reply(429, {"error": "keepa_busy", "message": "混み合っているので時間を空けてお試しください。"})
            elif code == "9990000000003":
                self.reply(502, b"<html><body>Bad Gateway</body></html>", "text/html")
            else:
                linked = link_token == FAKE_REFRESH_TOKEN
                data = fixture("search-spapi.json" if linked else "search-keepa.json")
                data["imageUrl"] = "http://10.0.2.2:8787/img/test.png"
                # 連携の検索は自分の Amazon の枠で行われる: quota を付けず、残量も減らさない。
                if pro or linked:
                    data.pop("quota", None)
                else:
                    data["quota"] = {"unitsRemaining": remaining}
                if rank_override is not None:
                    data["salesRank"] = rank_override
                if linked and offers_many and data.get("offers"):
                    base = {"shipping": 0, "condition": "new", "isBuyBox": False, "isAmazon": False}
                    prices = [1500, 1480, 1480, 1620, 1700, 1750, 1800, 1999]
                    data["offers"]["new"] = [dict(base, price=v, landed=v, isAmazon=(i == 3)) for i, v in enumerate(prices)]
                    data["offers"]["newCount"] = len(prices)
                if not pro and not linked:
                    remaining = max(0, remaining - 1)
                self.reply(200, data)
        elif url.path == "/debug/graph":
            global graph_fail, graph_rich
            graph_fail = query.get("fail", ["0" if not graph_fail else "1"])[0] == "1"
            graph_rich = query.get("rich", ["0" if not graph_rich else "1"])[0] == "1"
            self.reply(200, {"fail": graph_fail, "rich": graph_rich})
        elif url.path == "/debug/offers":
            offers_many = query.get("many", ["0"])[0] == "1"
            self.reply(200, {"many": offers_many})
        elif url.path == "/debug/rank":
            value = query.get("value", [""])[0]
            rank_override = int(value) if value.isdigit() else None
            self.reply(200, {"rank": rank_override})
        elif url.path == "/debug/notice":
            if not query:
                notice_override = None
            elif query.get("none", ["0"])[0] == "1":
                notice_override = {"notice": None}
            else:
                body = "長い本文の行です。\n" * 20 if query.get("long", ["0"])[0] == "1" else "テスト用の本文です。"
                notice = {"id": query.get("id", ["notice-debug"])[0], "title": "テスト用のお知らせ", "body": body,
                          "level": query.get("level", ["info"])[0]}
                if "url" in query:
                    notice["url"] = query["url"][0]
                notice_override = {"notice": notice}
            self.reply(200, {"override": notice_override})
        elif url.path == "/api/graph-data":
            if graph_fail:
                self.reply(500, {"error": "internal"})
            else:
                data = rich_graph() if graph_rich else shifted_graph()
                # 本物と同じ: Pro は quota なし。連携済みの無料利用者は(SP-API 経路の検索はグラフを先入れしないので)
                # 1 ユニット消費し、残量 0 以下なら 429。未連携は(Keepa 経路の検索が先入れ済みとみなして)消費せず今の残量を付ける。
                if pro:
                    data.pop("quota", None)
                elif self.headers.get("X-Spapi-Refresh-Token") == FAKE_REFRESH_TOKEN:
                    if remaining <= 0:
                        self.reply(429, {"error": "quota_exceeded", "message": "本日の無料枠を使い切りました。",
                                         "quota": {"unitsRemaining": remaining}})
                        return
                    remaining -= 1
                    data["quota"] = {"unitsRemaining": remaining}
                else:
                    data["quota"] = {"unitsRemaining": remaining}
                self.reply(200, data)
        else:
            self.reply(404, {"error": "not_found"})

    def handle_oauth_login(self, query):
        """GET /oauth/login?platform=android&pk=…。pk が不正なら 400。正しければ暗号化した戻りの URL へ促すページを返す。"""
        global last_pk
        pk = query.get("pk", [""])[0]
        if query.get("platform", [""])[0] != "android" or not valid_pk(pk):
            self.reply(400, error_page("リクエストエラー", "アプリの公開鍵(pk)が不正です。アプリを更新してもう一度お試しください。"),
                       "text/html; charset=utf-8")
            return
        url = encrypted_return_url(pk)
        if url is None:
            self.reply(400, error_page("リクエストエラー", "アプリの公開鍵(pk)が不正です。アプリを更新してもう一度お試しください。"),
                       "text/html; charset=utf-8")
            return
        last_pk = pk
        self.reply(200, return_page(url), "text/html; charset=utf-8")

    def handle_debug_oauth(self, query):
        """GET /debug/oauth?mode=ok|tamper|plain|empty_seller。戻りの URL を JSON で返す(確認用)。"""
        mode = query.get("mode", ["ok"])[0]
        if mode == "plain":
            self.reply(200, {"url": "barcodesedori://spapi-auth?refresh_token=fake-refresh-token&selling_partner_id=FAKESELLER"})
            return
        if mode not in ("ok", "tamper", "empty_seller") or last_pk is None:
            self.reply(400, {"error": "need_login_first_or_bad_mode"})
            return
        url = encrypted_return_url(last_pk, "empty_seller" if mode == "empty_seller" else "ok")
        if url is None:
            self.reply(500, {"error": "encrypt_failed"})
            return
        if mode == "tamper":
            # ct の1文字を変える(暗号文の改ざん)。
            head, _, ct = url.rpartition("ct=")
            ct = ("A" if ct[0] != "A" else "B") + ct[1:]
            url = head + "ct=" + ct
        self.reply(200, {"url": url})

    def do_POST(self):
        """行動計測(PostHog)の受け口。イベント名・プロパティのキー(並べ替え)・$lib・$os_name だけを出し、ほかの値は出さない。"""
        url = urlparse(self.path)
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b""
        if url.path.startswith("/api/billing/"):
            self.handle_billing(url.path)
            return
        if url.path == "/api/admin/quota-reset":
            # 管理トークンの値は出力しない。偽サーバーは fake-admin だけを正しいものとする。
            ok = self.headers.get("X-Admin-Token") == "fake-admin"
            print(f"POST {url.path} admin={'ok' if ok else 'forbidden'}", flush=True)
            if ok:
                global remaining
                remaining = 5
                self.reply(200, {"ok": True, "quota": {"unitsRemaining": remaining}})
            else:
                self.reply(403, {"error": "forbidden"})
            return
        if url.path == "/api/ads/event":
            try:
                event = json.loads(raw.decode("utf-8"))
                print(f"POST /api/ads/event slot={event.get('slot')} adId={event.get('adId')} kind={event.get('kind')}", flush=True)
            except (ValueError, AttributeError):
                print("POST /api/ads/event (unreadable body)", flush=True)
            self.reply(200, {})
            return
        # PostHog Android 4.3.3 は /i/v1/analytics/events へ送る(旧来の /batch も同じ形で受ける)。
        if url.path.rstrip("/") not in ("/batch", "/i/v1/analytics/events"):
            print(f"POST {url.path}", flush=True)
            self.reply(404, {"error": "not_found"})
            return
        try:
            if self.headers.get("Content-Encoding", "").lower() == "gzip":
                raw = gzip.decompress(raw)
            body = json.loads(raw.decode("utf-8"))
        except (OSError, ValueError, EOFError):
            print(f"POST {url.path} (unreadable body)", flush=True)
            self.reply(400, {"error": "bad_request"})
            return
        events = body.get("batch", []) if isinstance(body, dict) else body
        for event in events if isinstance(events, list) else []:
            props = event.get("properties") or {}
            keys = ",".join(sorted(props.keys()))
            print(f"POST {url.path} event={event.get('event')} lib={props.get('$lib')} os_name={props.get('$os_name')} keys=[{keys}]",
                  flush=True)
        self.reply(200, {"status": 1})

    def handle_billing(self, path):
        """課金の偽の経路。値(session・トークン・purchaseToken)は出力しない。"""
        global billing_fail_next, billing_seq, billing_last_access
        print(f"POST {path} auth={'yes' if self.has_auth() else 'no'}", flush=True)
        if path == "/api/billing/session":
            self.reply(200, {"session": BILLING_SESSION, "appAccountToken": "00000000-0000-4000-8000-000000000001"})
            return
        if path not in ("/api/billing/google/verify", "/api/billing/refresh"):
            self.reply(404, {"error": "not_found"})
            return
        if self.headers.get("X-Billing-Session") is None:
            status, code, message = BILLING_ERRORS["401"]
            self.reply(status, {"error": code, "message": message})
            return
        if billing_fail_next > 0:
            billing_fail_next -= 1
            status, code, message = BILLING_ERRORS["503"]
            self.reply(status, {"error": code, "message": message})
            return
        if billing_mode in BILLING_ERRORS:
            status, code, message = BILLING_ERRORS[billing_mode]
            self.reply(status, {"error": code, "message": message})
            return
        billing_seq += 1
        if billing_mode == "expired":
            billing_last_access = None
            self.reply(200, {"pro": False, "pending": False, "provisional": False, "expiresAt": 0,
                             "accessToken": None, "refreshToken": f"fake-refresh-{billing_seq}"})
            return
        billing_last_access = f"fake-access-{billing_seq}"
        self.reply(200, {"pro": True, "pending": False, "provisional": False,
                         "expiresAt": int(time.time() * 1000) + 15 * 60 * 1000,
                         "accessToken": billing_last_access, "refreshToken": f"fake-refresh-{billing_seq}"})

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    server = HTTPServer(("127.0.0.1", 8787), Handler)
    print("fake server: http://127.0.0.1:8787", file=sys.stderr, flush=True)
    server.serve_forever()
