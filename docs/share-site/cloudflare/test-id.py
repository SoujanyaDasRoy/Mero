"""Checks the Mero ID, library and phone-login endpoints.

Usage (from docs/share-site/cloudflare):
  python test-id.py                       against `wrangler pages dev public` on localhost:8788
  H=https://meroapp.pages.dev python test-id.py     against the live site (skips the LOCAL checks)

Exits non-zero at the first failed check. Every account it makes is deleted at the end, pass or fail.
Standard library only. One live run makes ~40 login tries and ~8 sign-ups from one address, so a second live
run within the hour hits the per-sender limits: wait, don't raise them.
"""
import base64, concurrent.futures, hashlib, http.client, json, os, secrets, subprocess, sys, time, urllib.parse

H = os.environ.get("H", "http://localhost:8788").rstrip("/")
LOCAL = "localhost" in H or "127.0.0.1" in H
TOKENS = []  # every session token made, so the accounts can be deleted at the end
HERE = os.path.dirname(os.path.abspath(__file__))


def fail(msg):
    print("FAIL:", msg)
    sys.exit(1)


def check(cond, msg):
    if not cond:
        fail(msg)


def rand():
    return base64.urlsafe_b64encode(secrets.token_bytes(32)).decode().rstrip("=")


def sha(text):
    return hashlib.sha256(text.encode()).hexdigest()


def req(method, path, body=None, token=None, raw=None, chunked=False):
    u = urllib.parse.urlsplit(H)
    conn = (http.client.HTTPSConnection if u.scheme == "https" else http.client.HTTPConnection)(u.netloc, timeout=60)
    headers = {"content-type": "application/json"}
    if token is not None:
        headers["authorization"] = token if token.startswith("Bearer") or token == "" else "Bearer " + token
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    if chunked:
        conn.putrequest(method, path)
        for k, v in headers.items():
            conn.putheader(k, v)
        conn.putheader("transfer-encoding", "chunked")
        conn.endheaders()
        for i in range(0, len(data), 65536):
            part = data[i : i + 65536]
            try:
                conn.send(b"%x\r\n" % len(part) + part + b"\r\n")
            except OSError:
                break
        try:
            conn.send(b"0\r\n\r\n")
        except OSError:
            pass
    else:
        conn.request(method, path, body=data, headers=headers)
    r = conn.getresponse()
    text = r.read().decode()
    conn.close()
    try:
        parsed = json.loads(text) if text else None
    except ValueError:
        parsed = text
    return r.status, parsed, text


def d1(sql):
    """LOCAL only: run SQL on the local database the dev server uses."""
    out = subprocess.run(["wrangler", "d1", "execute", "mero", "--local", "--json", "--command", sql],
                         cwd=HERE, capture_output=True, text=True, shell=os.name == "nt")
    if out.returncode != 0:
        fail("d1: " + out.stderr[-500:])
    return json.loads(out.stdout)[0]["results"]


class Device:
    """A device holding a recovery-code proof and its own session token."""

    def __init__(self, proof=None, name="Test phone"):
        self.proof = proof or rand()
        self.token = rand()
        self.name = name
        TOKENS.append(self.token)

    def signup(self):
        return req("POST", "/api/id", {"proof": self.proof, "session": sha(self.token), "name": self.name})


def new_account(name="Test phone"):
    d = Device(name=name)
    st, b, _ = d.signup()
    check(st == 201, f"sign up: {st} {b}")
    return d


def cleanup():
    for t in TOKENS:
        try:
            req("DELETE", "/api/id", token=t)
        except Exception:
            pass


def ids():
    if LOCAL:
        d1("DELETE FROM limits")

    # 1. sign up, retry, recovery-code login
    a = Device()
    st, b, _ = a.signup()
    check(st == 201 and b["username"] is None, f"sign up: {st} {b}")
    st, b, _ = a.signup()
    check(st == 201, f"retried sign up: {st} {b}")
    st, me, _ = req("GET", "/api/id", token=a.token)
    check(st == 200 and len(me["sessions"]) == 1 and me["sessions"][0]["current"], f"one session after retry: {me}")
    a2 = Device(proof=a.proof, name="Recovered")
    st, b, _ = a2.signup()
    check(st == 201, f"recovery-code login: {st}")
    st, me, _ = req("GET", "/api/id", token=a.token)
    check(len(me["sessions"]) == 2, f"two sessions after recovery login: {me}")

    # a typed recovery code that no Mero ID has must not make one
    typo = Device(name="Typo")
    st, b, _ = req("POST", "/api/id", {"proof": typo.proof, "session": sha(typo.token), "name": "Typo", "existing": True})
    check(st == 404 and b.get("error") == "unknown", f"existing sign-up with unknown proof: {st} {b}")
    st, _, _ = req("GET", "/api/id", token=typo.token)
    check(st == 401, f"no Mero ID was made for the typo: {st}")
    st, _, _ = req("POST", "/api/id", {"proof": a.proof, "session": sha(rand()), "name": "Again", "existing": True})
    check(st in (200, 201), f"existing sign-up with a known proof joins: {st}")

    # 2. bad input; choosing a username and PIN
    for body in ({"proof": "x" * 42, "session": sha("t")}, {"proof": rand(), "session": "nothex"}):
        st, _, _ = req("POST", "/api/id", body)
        check(st == 400, f"bad sign up {body}: {st}")
    user = "Test." + secrets.token_hex(3)
    auth, wrapped = rand(), rand() + rand()
    for u, au, w in (("ab", auth, wrapped), ("a b", auth, wrapped), ("ünï", auth, wrapped), (user, "x" * 42, wrapped), (user, auth, "w" * 201)):
        st, _, _ = req("POST", "/api/id/pin", {"proof": a.proof, "username": u, "auth": au, "wrapped": w})
        check(st == 400, f"bad pin {u!r}: {st}")
    st, b, _ = req("POST", "/api/id/pin", {"proof": a.proof, "username": user, "auth": auth, "wrapped": wrapped})
    check(st == 204, f"choose username: {st} {b}")
    other = new_account()
    st, _, _ = req("POST", "/api/id/pin", {"proof": other.proof, "username": user.upper(), "auth": rand(), "wrapped": "w"})
    check(st == 409, f"username taken: {st}")
    st, _, _ = req("POST", "/api/id/pin", {"proof": rand(), "username": "nobody" + secrets.token_hex(3), "auth": rand(), "wrapped": "w"})
    check(st == 401, f"unknown proof: {st}")

    def login(u, au, dev=None, name="Test PC"):
        dev = dev or Device(name=name)
        st, b, _ = req("POST", "/api/id/login", {"username": u, "auth": au, "session": sha(dev.token), "name": name})
        return st, b, dev

    # 3. log in by username and PIN
    st, b, pc = login(user.upper(), auth)
    check(st == 200 and b["wrapped"] == wrapped, f"login: {st} {b}")
    st, me, _ = req("GET", "/api/id", token=pc.token)
    check(st == 200 and me["username"] == user.lower() and len(me["sessions"]) == 3, f"login session: {me}")
    check(sum(s["current"] for s in me["sessions"]) == 1 and any(s["name"] == "Test PC" for s in me["sessions"]), f"sessions: {me}")

    # 4-5. wrong tries and the lock
    st, b, _ = login(user, rand())
    check(st == 401 and b.get("left") == 9, f"wrong 1: {st} {b}")
    st, b, _ = login("nosuch" + secrets.token_hex(3), rand())
    check(st == 401 and "left" not in b, f"unknown user: {st} {b}")
    for i in range(8):
        st, b, _ = login(user, rand())
    check(st == 401 and b.get("left") == 1, f"wrong 9: {st} {b}")
    st, b, _ = login(user, rand())
    check(st == 429 and b["error"] == "locked" and abs(b["retryAt"] - (time.time() * 1000 + 3600_000)) < 60_000, f"wrong 10 locks 1 h: {st} {b}")
    st, b, _ = login(user, auth)
    check(st == 429, f"right PIN while locked: {st} {b}")

    # 6. PIN change by proof clears the lock
    st, _, _ = req("POST", "/api/id/pin", {"proof": rand(), "username": user, "auth": rand(), "wrapped": "w"})
    check(st == 401, f"pin with wrong proof: {st}")
    auth2, wrapped2 = rand(), rand()
    st, _, _ = req("POST", "/api/id/pin", {"proof": a.proof, "username": user, "auth": auth2, "wrapped": wrapped2})
    check(st == 204, f"pin change: {st}")
    st, b, _ = login(user, auth)
    check(st == 401 and b.get("left") == 9, f"old PIN after change: {st} {b}")
    st, b, _ = login(user, auth2)
    check(st == 200 and b["wrapped"] == wrapped2, f"new PIN: {st} {b}")

    # 7. parallel guesses: never more than 10 checked
    p = new_account()
    puser = "par." + secrets.token_hex(4)
    req("POST", "/api/id/pin", {"proof": p.proof, "username": puser, "auth": rand(), "wrapped": "w"})
    with concurrent.futures.ThreadPoolExecutor(20) as ex:
        codes = list(ex.map(lambda _: login(puser, rand())[0], range(20)))
    check(codes.count(401) == 9 and codes.count(429) == 11, f"parallel guesses: {sorted(codes)}")

    # 8. doubling, and the cap after hundreds of tries (LOCAL)
    if LOCAL:
        d1(f"UPDATE accounts SET fails = 19, locked_until = 0 WHERE username = '{puser}'")
        st, b, _ = login(puser, rand())
        check(st == 429 and abs(b["retryAt"] - (time.time() * 1000 + 2 * 3600_000)) < 60_000, f"20th try locks 2 h: {b}")
        d1(f"UPDATE accounts SET fails = 639, locked_until = 0 WHERE username = '{puser}'")
        st, b, _ = login(puser, rand())
        check(st == 429 and abs(b["retryAt"] - (time.time() * 1000 + 168 * 3600_000)) < 60_000, f"640th try locks 168 h: {b}")

    # 9. sessions
    st, bme, _ = req("GET", "/api/id", token=other.token)
    st, _, _ = req("DELETE", f"/api/id/sessions/{bme['sessions'][0]['id']}", token=pc.token)
    check(st == 404, f"deleting another account's session: {st}")
    st, _, _ = req("DELETE", "/api/id/sessions", token=pc.token)
    check(st == 204, f"log out everywhere else: {st}")
    check(req("GET", "/api/id", token=a.token)[0] == 401, "a logged-out session still works")
    check(req("GET", "/api/id", token=pc.token)[0] == 200, "the caller was logged out")

    # 10. one 401 for everything wrong
    bodies = {req("GET", "/api/id", token=t)[2] for t in ("", "Bearer x", rand(), a.token)}
    check(len(bodies) == 1 and '"unauthorised"' in bodies.pop(), "401 bodies differ")

    # 11. delete the account; its username is free again
    st, _, _ = req("DELETE", "/api/id", token=pc.token)
    check(st == 204, f"delete account: {st}")
    check(req("GET", "/api/id", token=pc.token)[0] == 401, "deleted account's token still works")
    n = new_account()
    st, _, _ = req("POST", "/api/id/pin", {"proof": n.proof, "username": user, "auth": rand(), "wrapped": "w"})
    check(st == 204, f"username reused after delete: {st}")
    return other


def library(other):
    a = new_account()
    blob = lambda: base64.urlsafe_b64encode(secrets.token_bytes(48)).decode().rstrip("=")
    post = lambda items, t=a.token: req("POST", "/api/lib", {"items": items}, token=t)
    get = lambda since, t=a.token: req("GET", f"/api/lib?since={since}", token=t)
    s = {k: rand()[:22] for k in ("s1", "s2", "s4")}

    b1, b2, b3 = blob(), blob(), blob()
    st, b, _ = post([{"slot": s["s1"], "op": "o1", "blob": b1}, {"slot": s["s2"], "op": "o2", "blob": b2}])
    check(st == 200 and b["head"] == 2, f"post: {st} {b}")
    st, b, _ = get(0)
    check(b["items"] == [{"seq": 1, "blob": b1}, {"seq": 2, "blob": b2}] and b["head"] == 2, f"get: {b}")

    st, b, _ = post([{"slot": s["s1"], "op": "o3", "blob": b3}])
    check(b["head"] == 3, f"rewrite: {b}")
    st, b, _ = get(0)
    check(b["items"] == [{"seq": 2, "blob": b2}, {"seq": 3, "blob": b3}], f"newest per slot: {b}")
    check(get(2)[1]["items"] == [{"seq": 3, "blob": b3}], "since=2")

    st, b, _ = post([{"slot": s["s1"], "op": "o3", "blob": b3}])
    check(b["head"] == 3, f"retry moved head: {b}")

    b5 = blob()
    st, b, _ = post([{"slot": s["s4"], "op": "o4", "blob": blob()}, {"slot": s["s4"], "op": "o5", "blob": b5}])
    st, b, _ = get(3)
    check(len(b["items"]) == 1 and b["items"][0]["blob"] == b5, f"same slot twice in a batch: {b}")
    head = b["head"]

    st, b, _ = get(0, other.token)
    check(st == 200 and b == {"head": 0, "items": []}, f"other account sees items: {b}")
    post([{"slot": s["s1"], "op": "x", "blob": blob()}], other.token)
    check(get(0)[1]["head"] == head, "other account moved head")

    good = {"slot": rand()[:22], "op": "ok", "blob": "abc"}
    for bad in ([good] * 1001, [{**good, "slot": "x" * 21}], [{**good, "op": "a/b"}], [{**good, "blob": "a+b"}],
                [{**good, "blob": ""}], [{**good, "blob": "a" * 400_001}], []):
        st, b, _ = post(bad)
        check(st == 400, f"bad items ({len(bad)} items): {st} {b}")

    big = json.dumps({"items": [{"slot": rand()[:22], "op": "big", "blob": "a" * 400_000}] * 2 + [{"slot": rand()[:22], "op": "big", "blob": "a" * 200_000}]}).encode()
    st, _, _ = req("POST", "/api/lib", raw=big, token=a.token, chunked=True)
    check(st == 413, f"chunked body over 1 MB: {st}")
    check(get(0)[1]["head"] == head, "413 stored something")

    big_items = [{"slot": rand()[:22], "op": f"p{i}", "blob": "a" * 400_000} for i in range(3)]
    check(post(big_items[:2])[0] == 200 and post(big_items[2:])[0] == 200, "posting 400,000-char blobs")
    st, b, _ = get(head)
    check(len(b["items"]) == 2, f"page stops at 1,000,000 chars: {len(b['items'])}")
    check(len(get(b["items"][-1]["seq"])[1]["items"]) == 1, "next page")

    if LOCAL:
        many = [{"slot": rand()[:22], "op": f"m{i}", "blob": "ab"} for i in range(1500)]
        before = get(0)[1]["head"]
        post(many[:1000]); post(many[1000:])
        st, b, _ = get(before)
        last = b["items"][-1]["seq"]
        check(len(b["items"]) == 1000, f"page stops at 1,000 items: {len(b['items'])}")
        check(len(get(last)[1]["items"]) > 0, "page after 1,000")

        day = int(time.time() * 1000) // 86_400_000
        d1(f"UPDATE accounts SET day = {day}, day_items = 9999 WHERE id = (SELECT account FROM sessions WHERE hash = '{sha(a.token)}')")
        st, b, _ = post([good, {**good, "slot": rand()[:22]}])
        check(st == 429 and b == {"error": "quota", "retryAt": (day + 1) * 86_400_000}, f"account quota: {st} {b}")
        check(post([good])[0] == 200, "last item of the day")
        d1(f"UPDATE budget SET items = 29999 WHERE day = {day}")
        st, b, _ = post([good], other.token)
        st2, _, _ = post([{**good, "slot": rand()[:22]}], other.token)
        check(st == 200 and st2 == 429, f"site-wide quota: {st} {st2}")
        d1(f"DELETE FROM budget WHERE day = {day}")

    for t in (None, rand()):
        check(req("GET", "/api/lib", token=t)[0] == 401 and req("POST", "/api/lib", {"items": [good]}, token=t)[0] == 401, "lib without a session")


def phone_login():
    phone = new_account()
    st, me, _ = req("GET", "/api/id", token=phone.token)
    pc = Device(name="  Soujanya's PC  ")
    pub = "B" + rand() + rand()[:43]
    check(len(pub) == 87, "test pub length")

    st, b, _ = req("POST", "/api/login", {"pub": pub, "token": sha(pc.token), "name": pc.name})
    check(st == 201 and len(b["code"]) == 8 and abs(b["expires"] - (time.time() * 1000 + 600_000)) < 60_000, f"create: {st} {b}")
    code = b["code"]
    check(req("GET", f"/api/login/{code}/result", token=pc.token)[1] == {"status": "waiting"}, "waiting")
    check(req("GET", f"/api/login/{code}/result", token=rand())[0] == 404, "result with another token")

    check(req("GET", f"/api/login/{code}")[0] == 401, "details without a session")
    st, b, _ = req("GET", f"/api/login/{code}", token=phone.token)
    check(st == 200 and b == {"name": "Soujanya's PC", "pub": pub}, f"details: {b}")

    sealed = rand() + rand()
    check(req("POST", f"/api/login/{code}/approve", {"sealed": sealed}, token=phone.token)[0] == 204, "approve")
    check(req("POST", f"/api/login/{code}/approve", {"sealed": sealed}, token=phone.token)[0] == 404, "approve twice")
    check(req("GET", f"/api/login/{code}", token=phone.token)[0] == 404, "details after approval")

    first = req("GET", f"/api/login/{code}/result", token=pc.token)
    check(first[1] == {"sealed": sealed, "username": me["username"]}, f"result: {first[1]}")
    check(req("GET", f"/api/login/{code}/result", token=pc.token)[1] == first[1], "result read twice")
    st, b, _ = req("GET", "/api/id", token=pc.token)
    check(st == 200 and any(s["name"] == "Soujanya's PC" and s["current"] for s in b["sessions"]), f"PC session: {b}")

    for body in ({"pub": pub[:86], "token": sha("t")}, {"pub": "A" + pub[1:], "token": sha("t")}, {"pub": pub, "token": "nothex"}):
        check(req("POST", "/api/login", body)[0] == 400, f"bad create {body}")
    st, b, _ = req("POST", "/api/login", {"pub": pub, "token": sha(rand()), "name": "x"})
    check(req("POST", f"/api/login/{b['code']}/approve", {"sealed": "a" * 301}, token=phone.token)[0] == 400, "sealed too long")

    if LOCAL:
        x = b["code"]
        d1(f"UPDATE login_requests SET expires = 0 WHERE code = '{x}'")
        check(req("GET", f"/api/login/{x}", token=phone.token)[0] == 404, "expired details")
        check(req("POST", f"/api/login/{x}/approve", {"sealed": "abc"}, token=phone.token)[0] == 404, "expired approve")
        req("POST", "/api/login", {"pub": pub, "token": sha(rand()), "name": "y"})
        check(d1(f"SELECT COUNT(*) AS n FROM login_requests WHERE code = '{x}'")[0]["n"] == 0, "expired row not cleared")

    st, _, html = req("GET", f"/login/{code}")
    check(st == 200 and code in html and "Approve a login" in html, "login page")


try:
    other = ids()
    library(other)
    phone_login()
    print("all id checks passed")
finally:
    cleanup()
