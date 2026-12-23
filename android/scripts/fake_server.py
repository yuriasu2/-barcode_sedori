#!/usr/bin/env python3
"""開発専用の偽サーバー。127.0.0.1:8787 で待ち受け、テスト用の JSON を返す(標準ライブラリのみ)。

本番の検索は Keepa のトークンと無料枠を使うので、画面の確認には使えない。エミュレータからは
http://10.0.2.2:8787 で届く。受け取った要求は標準出力へ1行ずつ出す(確認用の受信記録)。

出品系(GET /api/fees-estimate、GET /api/listings/restrictions、POST /api/listings)は Pro(偽の課金で得た
トークン)・連携のトークン(fake-refresh-token)・出品者 ID(X-Spapi-Seller-Id が空でない)が無いと 403。
GET /debug/listing?fees=ok|unavailable|fail&restricted=0|1&restrictions=ok|fail&submit=ok|invalid|fail|401
&delay=N&invalid_asin=<ASIN> で応答を切り替える(引数なしで既定に戻す)。受信記録はパスと status だけ。
GET /api/listings/dangerous-goods?asin=(出品系と同じゲート)の応答は GET /debug/dg?mode=none|battery|hazmat|caution|fail で切り替える(引数なしで none)。
GET /debug/dg?submit422=1 で、FBA の POST /api/listings を dangerousGoods の中身にかかわらず 422 にする(0 で戻す)。
GET /debug/samples?on=1 で、架空の商品6件の検索・グラフをストア画像用の見本データにする(on=0 で戻す。既定はオフ)。
画像は GET /img/item-<1〜6>.png(design/playstore/samples/ のもの)。
POST /api/billing/code/redeem(審査用コード)は TEST-CODE-2345-6789 だけを通す(整え方は server/src/billing/reviewCode.js と同じ)。
コードの更新用のトークンは fake-code-refresh-N(購入は fake-refresh-N)。GET /debug/billing?code=on|off で、off は発行済みの
コードの accessToken を無効にして、コードの更新に 400 purchase_not_found、入力に 400 invalid_code を返す。mode・fail_next はこの API にも効く。
"""
import base64
import gzip
import html
import json
import random
import re
import subprocess
import sys
import time
import unicodedata
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

FIXTURES = Path(__file__).resolve().parent.parent / "app/src/test/resources/fixtures"
SAMPLE_IMAGES = Path(__file__).resolve().parents[2] / "design/playstore/samples"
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
# GET /debug/title?long=1 で、以後の検索応答の商品名を長いものにする(商品名の右のバッジの見た目確認用)。long=0 で戻す。
title_long = False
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
# 審査用コードの偽物。本物のコードではない。GET /debug/billing?code=on|off で有効・無効を切り替える。
FAKE_REVIEW_CODE = "TEST-CODE-2345-6789"
FAKE_CODE_REFRESH_PREFIX = "fake-code-refresh-"
FAKE_CODE_ACCESS_PREFIX = "fake-code-access-"
billing_code_on = True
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
# 出品系(手数料見積り・出品制限・出品)の切り替え。GET /debug/listing?fees=ok|unavailable|fail&restricted=0|1&restrictions=ok|fail
# &submit=ok|invalid|fail|401&delay=N(秒)&invalid_asin=<ASIN>。引数なしで全部を既定に戻す。
# 出品系の受信記録は、パスと status だけを出す(ASIN・SKU・価格・クエリは出さない)。
listing_opts = {"fees": "ok", "restricted": "0", "restrictions": "ok", "submit": "ok", "delay": "0", "invalid_asin": ""}
LISTING_CONDITIONS = ("new_new", "used_like_new", "used_very_good", "used_good", "used_acceptable")
LISTING_PATHS = ("/api/fees-estimate", "/api/listings/restrictions", "/api/listings", "/api/listings/dangerous-goods")
# 危険物・電池の申告の確認用(GET /debug/dg?mode=…&submit422=0|1)。
dg_mode = "none"
dg_submit422 = False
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


def normalize_code(value):
    """本物(reviewCode.js)と同じ整え方: 半角の大文字にそろえ、英数字以外を除く。"""
    if not isinstance(value, str):
        return ""
    return re.sub(r"[^A-Z0-9]", "", unicodedata.normalize("NFKC", value).upper())


def review_code_matches(value):
    return (isinstance(value, str) and 1 <= len(value) <= 64
            and normalize_code(value) == normalize_code(FAKE_REVIEW_CODE))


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


# ストア画像用の見本(すべて架空)。GET /debug/samples?on=1|0。
# (JAN, 商品名, 参考価格, 順位, 新品の人数, 新品の最安, 中古の人数, 中古の最安, 発売日, 型番)。価格は送料込み。
samples_on = False
SAMPLES = (
    ("4901234500013", "ステンレスタンブラー 450ml 真空断熱 ふた付き グリーン", 3980, 5074, 12, 2680, 4, 1780, "2024-03-15", "TB-450GR"),
    ("4901234500020", "はじめての水彩画 基本の塗り方と練習帳", 2420, 18250, 5, 2980, 9, 1980, "2022-10-07", None),
    ("4901234500037", "木製つみき 24ピース 知育玩具 1歳から", 3300, 3412, 8, 2450, 3, 1650, "2023-06-20", "WB-24N"),
    ("4901234500044", "LEDデスクライト 調光5段階 折りたたみ ホワイト", 4500, 9836, 14, 3280, 6, 2150, "2024-09-05", "DL-500W"),
    ("4901234500051", "ボードゲーム 星めぐりの旅 日本語版", 3850, 7205, 6, 5480, 5, 4200, "2021-11-26", "HMT-01J"),
    ("4901234500068", "珈琲ドリッパー 陶器 1〜4杯用 ネイビー", 2200, 12690, 9, 1880, 2, 1280, "2023-02-14", "CD-14NV"),
)


def sample_number(code=None, asin=None):
    """見本の商品番号(1〜6)。該当しなければ None。"""
    for n, item in enumerate(SAMPLES, 1):
        if item[0] == code or "B0" + item[0][-8:] == asin:
            return n
    return None


def sample_offers(n):
    """新品・中古のオファー(送料込みの安い順、各8件まで)。先頭が表の最安。"""
    _, _, list_price, _, new_count, new_low, used_count, used_low, release, _ = SAMPLES[n - 1]
    rng = random.Random(100 + n)

    def offers(count, low, conditions):
        result, landed = [], low
        for i in range(min(count, 8)):
            shipping = (0, 350, 0, 450, 600, 0, 410, 500)[(i + n) % 8]
            result.append({"price": landed - shipping, "shipping": shipping, "landed": landed,
                           "condition": conditions[i % len(conditions)], "isBuyBox": False, "isAmazon": False})
            landed += rng.randrange(3, 16) * 10
        return result

    new = offers(new_count, new_low, ("new",))
    new[0]["isBuyBox"] = True
    new[2]["isAmazon"] = True
    used = offers(used_count, used_low, ("very_good", "good", "like_new", "acceptable", "good", "very_good"))
    return {"source": "spapi", "referencePrice": list_price, "newCount": new_count, "usedCount": used_count,
            "releaseDate": release, "new": new, "used": used}


def sample_search(n, linked):
    code, title, list_price, rank, new_count, new_low, used_count, used_low, release, model = SAMPLES[n - 1]

    def break_even(landed):
        # /api/fees-estimate の偽の手数料(販売手数料15%・成約料80円・FBA 434円・消費税)を引いた額。
        fees = round(landed * 15 / 100) + 80 + 434
        return landed - fees - round(fees * 0.10)

    data = {"codeType": "jan", "asin": "B0" + code[-8:], "title": title, "isbn13": None,
            "imageUrl": f"http://10.0.2.2:8787/img/item-{n}.png", "salesRank": rank, "releaseDate": release,
            "modelNumber": model, "prices": {"cart": new_low, "new": new_low, "used": used_low},
            "profitInputs": {"listPrice": list_price, "sellerCounts": {"new": new_count, "used": used_count},
                             "breakEven": {"new": break_even(new_low), "used": break_even(used_low)}},
            "source": "spapi" if linked else "keepa"}
    if linked:
        data["offers"] = sample_offers(n)
    else:
        data["landedPrices"] = {"new": new_low, "used": used_low}
    return data


def sample_graph(n):
    """400日分の階段状データ。乱数の種は商品番号。最後の点は表の値(Amazon はオファーの Amazon の価格)。"""
    _, _, _, rank_last, new_count, new_low, used_count, used_low, _, _ = SAMPLES[n - 1]
    amazon_last = sample_offers(n)["new"][2]["landed"]
    rng = random.Random(n)
    now = int(time.time())
    day = 86400
    days = [400]
    while days[-1] > 3:
        days.append(days[-1] - rng.choice((1, 2, 2, 3)))
    days.append(0)
    times = [now - d * day for d in days]

    def steps(last, spread, unit, floor, hold):
        # 最後(今)から過去へ向かって作る: hold の確率で同じ値を続け、変わるときは last の近くで上下する。
        values, value = [], last
        for _ in times:
            values.append(value)
            if rng.random() > hold:
                value += rng.choice((-2, -1, 1, 2)) * unit
                value = min(max(value, floor), last + spread)
        return values[::-1]

    new = steps(new_low, new_low // 4, max(10, new_low // 100 * 3), new_low * 9 // 10, 0.7)
    used = steps(used_low, used_low // 3, max(10, used_low // 100 * 4), used_low * 85 // 100, 0.65)
    amazon = steps(amazon_last, amazon_last // 8, max(10, amazon_last // 100 * 2), amazon_last * 95 // 100, 0.85)
    amazon = [max(a, p + 60) for a, p in zip(amazon, new)]
    amazon[-1] = amazon_last
    for start, end in ((290, 262), (58, 44)):
        amazon = [-1 if end < d < start else v for d, v in zip(days, amazon)]
    rank, value = [], rank_last * 1.3
    for _ in times:
        if rng.random() < 0.14 or value > rank_last * 2.6:
            value *= rng.uniform(0.3, 0.6)  # 売れて順位が急に上がる(数字が小さくなる)。
        else:
            value *= rng.uniform(1.05, 1.22)
        value = max(value, rank_last * 0.35)
        rank.append(int(value))
    rank[-1] = rank_last
    counts = [steps(last, 5, 1, 1, 0.8) for last in (new_count, used_count)]
    collectible = steps(1, 2, 1, 0, 0.93)

    def points(values):
        return [[t, v] for t, v in zip(times, values)]

    return {"series": {"amazon": points(amazon), "new": points(new), "used": points(used), "rank": points(rank),
                       "newCount": points(counts[0]), "usedCount": points(counts[1]),
                       "collectibleCount": points(collectible)},
            "quota": {"unitsRemaining": remaining}}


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
        # このサーバーは応答のたびに接続を閉じる(HTTP/1.0)。閉じると伝えないと、クライアントが古い接続を再利用して失敗する(再送しない出品の POST で目立つ)。
        self.send_header("Connection", "close")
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
        global remaining, rank_override, title_long, notice_override, billing_mode, billing_fail_next, billing_code_on, billing_last_access, ads_mode, rewarded_mode, grant_after, offers_many, samples_on
        url = urlparse(self.path)
        query = parse_qs(url.query)
        # 連携の経路は pk・戻りの URL・連携のヘッダーの値を出さない(有無だけ)。
        if url.path in ("/oauth/login", "/debug/oauth"):
            print(f"GET {url.path} pk={'yes' if 'pk' in query else 'no'}", flush=True)
        elif url.path in LISTING_PATHS:
            pass  # パスと status は reply 側で出す(クエリの ASIN・価格は出さない)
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
        elif re.fullmatch(r"/img/item-[1-6]\.png", url.path):
            image = SAMPLE_IMAGES / url.path.rsplit("/", 1)[1]
            if image.is_file():
                self.reply(200, image.read_bytes(), "image/png")
            else:
                self.reply(404, {"error": "not_found"})
        elif url.path == "/debug/samples":
            if query.get("on", [""])[0] in ("0", "1"):
                samples_on = query["on"][0] == "1"
            self.reply(200, {"on": samples_on})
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
            if query.get("code", [""])[0] in ("on", "off"):
                billing_code_on = query["code"][0] == "on"
                if not billing_code_on and (billing_last_access or "").startswith(FAKE_CODE_ACCESS_PREFIX):
                    billing_last_access = None
            self.reply(200, {"mode": billing_mode, "fail_next": billing_fail_next,
                             "code": "on" if billing_code_on else "off"})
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
        elif url.path == "/debug/listing":
            self.handle_debug_listing(query)
        elif url.path == "/api/fees-estimate":
            self.handle_fees_estimate(query, pro)
        elif url.path == "/api/listings/restrictions":
            self.handle_restrictions(query, pro)
        elif url.path == "/debug/dg":
            self.handle_debug_dg(query)
        elif url.path == "/api/listings/dangerous-goods":
            self.handle_dangerous_goods(query, pro)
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
                sample = sample_number(code=code) if samples_on else None
                if sample is not None:
                    data = sample_search(sample, linked)
                else:
                    data = fixture("search-spapi.json" if linked else "search-keepa.json")
                    data["imageUrl"] = "http://10.0.2.2:8787/img/test.png"
                    if code != "4901234567894" and code.isdigit() and len(code) == 13:
                        data["asin"] = "B0" + code[-8:]  # 既定のコード以外は別の ASIN にする(同じ ASIN は仕入れリストに重ねて追加できないため)。
                # 連携の検索は自分の Amazon の枠で行われる: quota を付けず、残量も減らさない。
                if pro or linked:
                    data.pop("quota", None)
                else:
                    data["quota"] = {"unitsRemaining": remaining}
                if rank_override is not None:
                    data["salesRank"] = rank_override
                if title_long:
                    data["title"] = "とても長い商品名のテスト用タイトル " * 6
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
        elif url.path == "/debug/title":
            title_long = query.get("long", ["0"])[0] == "1"
            self.reply(200, {"long": title_long})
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
                sample = sample_number(asin=query.get("asin", [""])[0]) if samples_on else None
                if sample is not None:
                    data = sample_graph(sample)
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

    def listing_reply(self, path, status, body):
        """出品系の応答。受信記録にはパスと status だけを出す。"""
        print(f"{self.command} {path} -> {status}", flush=True)
        self.reply(status, body)

    def listing_gate(self, path, pro):
        """本物の requireProByoCredentials と同じ順のゲート。通れば true。落ちたら応答を返して false。"""
        if not pro:
            self.listing_reply(path, 403, {"error": "plan_required", "message": "この機能はProプランでご利用いただけます。"})
            return False
        if self.headers.get("X-Spapi-Refresh-Token") != FAKE_REFRESH_TOKEN:
            self.listing_reply(path, 403, {"error": "spapi_link_required",
                                           "message": "出品にはSP-API連携が必要です。設定タブでAmazon連携を行ってください。"})
            return False
        if not (self.headers.get("X-Spapi-Seller-Id") or "").strip():
            self.listing_reply(path, 403, {"error": "seller_id_required",
                                           "message": "出品にはAmazon連携のやり直しが必要です。設定タブでAmazon連携を行い直してください。"})
            return False
        return True

    def handle_debug_listing(self, query):
        """GET /debug/listing?…。値は列挙済みのものだけ受け付ける。引数なしで既定に戻す。"""
        global listing_opts
        allowed = {"fees": ("ok", "unavailable", "fail"), "restricted": ("0", "1"), "restrictions": ("ok", "fail"),
                   "submit": ("ok", "invalid", "fail", "401")}
        if not query:
            listing_opts = {"fees": "ok", "restricted": "0", "restrictions": "ok", "submit": "ok", "delay": "0", "invalid_asin": ""}
        for key, values in allowed.items():
            if query.get(key, [""])[0] in values:
                listing_opts[key] = query[key][0]
        if query.get("delay", [""])[0].isdigit():
            listing_opts["delay"] = str(min(120, int(query["delay"][0])))
        if "invalid_asin" in query:
            listing_opts["invalid_asin"] = query["invalid_asin"][0][:20]
        self.reply(200, listing_opts)

    def handle_fees_estimate(self, query, pro):
        path = "/api/fees-estimate"
        asin = query.get("asin", [""])[0].strip()
        price = query.get("price", [""])[0]
        shipping = query.get("shipping", [""])[0] or "0"
        fba = query.get("fba", [""])[0] or "0"
        error = None
        if not asin:
            error = "asinは必須です"
        elif not (re.fullmatch(r"\d+", price) and int(price) > 0):
            error = "priceは1以上の整数(円)で指定してください"
        elif not re.fullmatch(r"\d+", shipping):
            error = "shippingは0以上の整数(円)で指定してください"
        elif fba not in ("0", "1"):
            error = "fbaは1または0で指定してください"
        if error:
            self.listing_reply(path, 400, {"error": "invalid_request", "message": error})
            return
        if not self.listing_gate(path, pro):
            return
        mode = listing_opts["fees"]
        if mode == "unavailable":
            self.listing_reply(path, 502, {"error": "fees_estimate_unavailable",
                                           "message": "この商品の手数料情報を取得できませんでした。FBA未登録などの理由で見積りが提供されない場合があります。"})
            return
        if mode == "fail":
            self.listing_reply(path, 502, {"error": "fees_estimate_failed", "message": "SP-API request failed: 500 {}"})
            return
        referral = round((int(price) + int(shipping)) * 15 / 100)
        breakdown = [{"type": "referral", "label": "販売手数料", "amount": referral},
                     {"type": "closing", "label": "カテゴリ成約料", "amount": 80}]
        if fba == "1":
            breakdown.append({"type": "fba", "label": "FBA手数料", "amount": 434})
        taxable = sum(line["amount"] for line in breakdown)
        breakdown.append({"type": "tax", "label": "消費税", "amount": round(taxable * 0.10)})
        self.listing_reply(path, 200, {"total": sum(line["amount"] for line in breakdown), "breakdown": breakdown})

    def handle_debug_dg(self, query):
        """GET /debug/dg?mode=none|battery|hazmat|caution|fail&submit422=0|1。引数なしで既定(none・0)に戻す。"""
        global dg_mode, dg_submit422
        if not query:
            dg_mode, dg_submit422 = "none", False
        if query.get("mode", [""])[0] in ("none", "battery", "hazmat", "caution", "fail"):
            dg_mode = query["mode"][0]
        if query.get("submit422", [""])[0] in ("0", "1"):
            dg_submit422 = query["submit422"][0] == "1"
        self.reply(200, {"mode": dg_mode, "submit422": dg_submit422})

    def handle_dangerous_goods(self, query, pro):
        path = "/api/listings/dangerous-goods"
        if not query.get("asin", [""])[0].strip():
            self.listing_reply(path, 400, {"error": "asin query parameter is required"})
            return
        if not self.listing_gate(path, pro):
            return
        if dg_mode == "fail":
            self.listing_reply(path, 502, {"error": "dangerous_goods_failed", "message": "SP-API request failed: 500 {}"})
        elif dg_mode == "caution":
            self.listing_reply(path, 200, {"batteriesRequired": None, "hazmat": None, "productType": None, "caution": True})
        else:
            self.listing_reply(path, 200, {"batteriesRequired": dg_mode == "battery",
                                           "hazmat": "applicable" if dg_mode == "hazmat" else "not_applicable",
                                           "productType": "BOOK", "caution": False})

    def handle_restrictions(self, query, pro):
        path = "/api/listings/restrictions"
        if not query.get("asin", [""])[0].strip():
            self.listing_reply(path, 400, {"error": "asin query parameter is required"})
            return
        if query.get("condition", [""])[0] not in LISTING_CONDITIONS:
            self.listing_reply(path, 400, {"error": "invalid_condition", "message":
                                           "conditionは new_new / used_like_new / used_very_good / used_good / used_acceptable のいずれかを指定してください"})
            return
        if not self.listing_gate(path, pro):
            return
        if listing_opts["restrictions"] == "fail":
            self.listing_reply(path, 502, {"error": "restrictions_failed", "message": "SP-API request failed: 500 {}"})
        elif listing_opts["restricted"] == "1":
            self.listing_reply(path, 200, {"restricted": True, "message": "この商品は出品するために承認が必要です。",
                                           "approvalUrl": "https://sellercentral.amazon.co.jp/hz/approvalrequest"})
        else:
            self.listing_reply(path, 200, {"restricted": False, "message": None, "approvalUrl": None})

    def handle_submit_listing(self, raw):
        path = "/api/listings"
        if self.has_auth() and not self.is_pro_request():
            self.listing_reply(path, 401, {"error": "billing_unauthorized",
                                           "message": "購入状態を確認できませんでした。再購入せず、しばらくしてから再度お試しください。"})
            return
        if not self.listing_gate(path, self.is_pro_request()):
            return
        try:
            body = json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            body = {}
        if not isinstance(body, dict):
            body = {}

        def is_int(v):
            return isinstance(v, int) and not isinstance(v, bool) and v > 0

        channel = body.get("fulfillmentChannel")
        error = None
        if not str(body.get("asin") or "").strip():
            error = "asinは必須です"
        elif not (isinstance(body.get("sku"), str) and re.fullmatch(r"[A-Za-z0-9._-]{1,40}", body["sku"])):
            error = "skuは英数字と-._の1〜40文字で指定してください"
        elif body.get("conditionType") not in LISTING_CONDITIONS:
            error = "conditionTypeは new_new / used_like_new / used_very_good / used_good / used_acceptable のいずれかを指定してください"
        elif not is_int(body.get("price")):
            error = "priceは1以上の整数(円)で指定してください"
        elif not is_int(body.get("quantity")):
            error = "quantityは1以上の整数で指定してください"
        elif channel not in (None, "", "DEFAULT", "AMAZON_JP"):
            error = "fulfillmentChannelは DEFAULT / AMAZON_JP のいずれかを指定してください"
        if error:
            self.listing_reply(path, 400, {"error": "invalid_request", "message": error})
            return
        dg = body.get("dangerousGoods")
        if isinstance(dg, dict):
            # 値は列挙された文字列だけ記録に出す(ASIN・SKU・価格は出さない)。
            hz = dg.get("hazmat") if dg.get("hazmat") in ("none", "applicable") else "?"
            bt = dg.get("batteries") if dg.get("batteries") in ("none", "required") else "?"
            print(f"  dangerousGoods hazmat={hz} batteries={bt}", flush=True)
        else:
            print("  dangerousGoods=absent", flush=True)
        if channel == "AMAZON_JP" and dg_submit422:
            self.listing_reply(path, 422, {"error": "dangerous_goods_unsupported",
                                           "message": "Amazonのカタログ上、電池・危険物を含む商品です。セラーセントラルから出品してください。"})
            return
        if isinstance(dg, dict) and (dg.get("hazmat") == "applicable" or dg.get("batteries") == "required"):
            self.listing_reply(path, 422, {"error": "dangerous_goods_unsupported",
                                           "message": "電池・危険物を含む商品はアプリからFBA出品できません。セラーセントラルから出品してください。"})
            return
        delay = int(listing_opts["delay"])
        if delay > 0:
            time.sleep(delay)
        mode = listing_opts["submit"]
        invalid_asin = listing_opts["invalid_asin"]
        if mode == "401":
            self.listing_reply(path, 401, {"error": "billing_unauthorized",
                                           "message": "購入状態を確認できませんでした。再購入せず、しばらくしてから再度お試しください。"})
        elif mode == "fail":
            self.listing_reply(path, 502, {"error": "listing_failed", "message": "SP-API request failed: 403 {}"})
        elif mode == "invalid" or (invalid_asin and body.get("asin") == invalid_asin):
            self.listing_reply(path, 200, {"status": "INVALID", "submissionId": "fake-1", "issues": [
                {"code": "90220", "message": "テスト用の指摘1です。", "severity": "ERROR", "attributeNames": ["condition_type"]},
                {"code": "8541", "message": "テスト用の指摘2です。", "severity": "ERROR", "attributeNames": []}]})
        else:
            self.listing_reply(path, 200, {"status": "ACCEPTED", "submissionId": "fake-1", "issues": []})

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
            self.handle_billing(url.path, raw)
            return
        if url.path == "/api/listings":
            self.handle_submit_listing(raw)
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

    def handle_billing(self, path, raw):
        """課金の偽の経路。値(session・トークン・purchaseToken・コード)は出力しない。"""
        global billing_fail_next, billing_seq, billing_last_access
        print(f"POST {path} auth={'yes' if self.has_auth() else 'no'}", flush=True)
        if path == "/api/billing/session":
            self.reply(200, {"session": BILLING_SESSION, "appAccountToken": "00000000-0000-4000-8000-000000000001"})
            return
        if path not in ("/api/billing/google/verify", "/api/billing/refresh", "/api/billing/code/redeem"):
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
        try:
            body = json.loads(raw.decode("utf-8"))
        except ValueError:
            body = None
        body = body if isinstance(body, dict) else {}
        by_code = path == "/api/billing/code/redeem"
        if by_code and not (billing_code_on and review_code_matches(body.get("code"))):
            self.reply(400, {"error": "invalid_code", "message": "コードを確認できませんでした。"})
            return
        if path == "/api/billing/refresh" and str(body.get("refreshToken", "")).startswith(FAKE_CODE_REFRESH_PREFIX):
            by_code = True
            if not billing_code_on:
                status, code, message = BILLING_ERRORS["notfound"]
                self.reply(status, {"error": code, "message": message})
                return
        access_prefix = FAKE_CODE_ACCESS_PREFIX if by_code else "fake-access-"
        refresh_prefix = FAKE_CODE_REFRESH_PREFIX if by_code else "fake-refresh-"
        billing_seq += 1
        if billing_mode == "expired":
            billing_last_access = None
            self.reply(200, {"pro": False, "pending": False, "provisional": False, "expiresAt": 0,
                             "accessToken": None, "refreshToken": f"{refresh_prefix}{billing_seq}"})
            return
        billing_last_access = f"{access_prefix}{billing_seq}"
        self.reply(200, {"pro": True, "pending": False, "provisional": False,
                         "expiresAt": int(time.time() * 1000) + 15 * 60 * 1000,
                         "accessToken": billing_last_access, "refreshToken": f"{refresh_prefix}{billing_seq}"})

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    server = HTTPServer(("127.0.0.1", 8787), Handler)
    print("fake server: http://127.0.0.1:8787", file=sys.stderr, flush=True)
    server.serve_forever()
