"""Tiles Bot account server. Python standard library only; runs behind Caddy, which adds HTTPS."""
import base64, getpass, hashlib, hmac, json, os, re, secrets, sqlite3, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

DATA = os.environ.get("DATA_DIR", "/data")
UPLOAD_KEY = os.environ.get("UPLOAD_KEY", "")
PORT = int(os.environ.get("PORT", "3090"))
HOST = os.environ.get("HOST", "0.0.0.0")
HERE = os.path.dirname(os.path.abspath(__file__))
APK = os.path.join(DATA, "app.apk")
SESSION_DAYS = 180
MAX_JSON = 64 * 1024
MAX_APK = 200 * 1024 * 1024
NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.-]{2,23}$")

SCHEMA = """
CREATE TABLE IF NOT EXISTS users(
  id INTEGER PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE UNIQUE, pass TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'user', status TEXT NOT NULL DEFAULT 'pending',
  created INTEGER NOT NULL, seen INTEGER, settings TEXT, rev INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS sessions(
  hash TEXT PRIMARY KEY, user INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  device TEXT NOT NULL, created INTEGER NOT NULL, used INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS runs(
  id INTEGER PRIMARY KEY, user INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  uid TEXT NOT NULL, device TEXT NOT NULL, started INTEGER NOT NULL, items TEXT NOT NULL, UNIQUE(user, uid));
CREATE INDEX IF NOT EXISTS runs_by_user ON runs(user, started);
CREATE TABLE IF NOT EXISTS release(id INTEGER PRIMARY KEY CHECK(id=1), version TEXT, size INTEGER, sha256 TEXT, at INTEGER);
"""


class Problem(Exception):
    def __init__(self, code, text, kind="error"):
        self.code, self.text, self.kind = code, text, kind


def db():
    c = sqlite3.connect(os.path.join(DATA, "tbot.db"), timeout=15, isolation_level=None)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA foreign_keys=ON")
    return c


def setup():
    os.makedirs(DATA, exist_ok=True)
    c = db()
    c.execute("PRAGMA journal_mode=WAL")
    c.executescript(SCHEMA)
    c.close()


# ---------- passwords: scrypt with a random salt ----------
_slots = threading.Semaphore(2)  # each hash needs 32 MB, so only two at once on a small server


def _scrypt(password, salt):
    with _slots:
        return hashlib.scrypt(password.encode(), salt=salt, n=2 ** 15, r=8, p=1, maxmem=64 * 1024 * 1024, dklen=32)


def make_hash(password):
    salt = secrets.token_bytes(16)
    return base64.b64encode(salt).decode() + "$" + base64.b64encode(_scrypt(password, salt)).decode()


def check_hash(password, stored):
    salt, want = (base64.b64decode(x) for x in stored.split("$"))
    return hmac.compare_digest(_scrypt(password, salt), want)


DUMMY = make_hash(secrets.token_hex(8))  # an unknown name must take as long as a wrong password


def token_hash(token):
    return hashlib.sha256(token.encode()).hexdigest()


# ---------- limits against guessing ----------
class Limits:
    def __init__(self):
        self.lock, self.hits = threading.Lock(), {}

    def count(self, key, seconds):
        now = time.time()
        with self.lock:
            kept = [t for t in self.hits.get(key, []) if now - t < seconds]
            if kept: self.hits[key] = kept
            else: self.hits.pop(key, None)
            return len(kept)

    def add(self, key):
        with self.lock:
            if len(self.hits) > 20000: self.hits.clear()
            self.hits.setdefault(key, []).append(time.time())

    def clear(self, key):
        with self.lock: self.hits.pop(key, None)


LIMITS = Limits()


def good_password(p):
    if not isinstance(p, str) or len(p) < 8: raise Problem(400, "Use at least 8 characters for the password")
    if len(p) > 128: raise Problem(400, "The password is too long")
    return p


def text(d, key, longest, default=""):
    v = d.get(key, default)
    if not isinstance(v, str): raise Problem(400, "Wrong data")
    return v.strip()[:longest]


class Handler(BaseHTTPRequestHandler):
    server_version, sys_version = "TBot", ""
    protocol_version = "HTTP/1.1"
    timeout = 60

    def log_message(self, *a): pass  # no addresses or names in the log

    # ---------- plumbing ----------
    def ip(self):
        # Caddy puts the real address last; the port is only open on this machine
        return self.headers.get("X-Forwarded-For", self.client_address[0]).split(",")[-1].strip()

    def send(self, code, body, kind="application/json", extra=()):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        for k, v in [("Content-Type", kind), ("Content-Length", str(len(data))), ("Cache-Control", "no-store"),
                     ("X-Content-Type-Options", "nosniff"), ("X-Frame-Options", "DENY"), ("Referrer-Policy", "no-referrer"),
                     ("X-Robots-Tag", "noindex, nofollow"), ("Content-Security-Policy",
                      "default-src 'none'; style-src 'self'; script-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"),
                     *extra]:
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD": self.wfile.write(data)

    def length(self):
        try: return max(0, int(self.headers.get("Content-Length", "0")))
        except ValueError: raise Problem(400, "Wrong data")

    def body(self):
        # the JSON type cannot be sent by a form on another website, which stops forged requests
        if "application/json" not in self.headers.get("Content-Type", ""): raise Problem(415, "Wrong data type")
        n = self.length()
        if n > MAX_JSON: self.close_connection = True; raise Problem(413, "Too much data")
        try: d = json.loads(self.rfile.read(n) or b"{}")
        except ValueError: raise Problem(400, "Wrong data")
        if not isinstance(d, dict): raise Problem(400, "Wrong data")
        return d

    def token(self):
        a = self.headers.get("Authorization", "")
        if a.startswith("Bearer "): return a[7:]
        for part in self.headers.get("Cookie", "").split(";"):
            k, _, v = part.strip().partition("=")
            if k == "__Host-tbot": return v
        return ""

    def user(self, c, admin=False):
        t, now = self.token(), int(time.time())
        row = c.execute("SELECT u.*, s.used, s.hash FROM sessions s JOIN users u ON u.id=s.user WHERE s.hash=? AND s.used>?",
                        (token_hash(t), now - SESSION_DAYS * 86400)).fetchone() if t else None
        if not row: raise Problem(401, "Please log in again", "login")
        if row["status"] != "active": raise Problem(403, "This account is not active", row["status"])
        if admin and row["role"] != "admin": raise Problem(403, "Only an admin can do this")
        if now - row["used"] > 600:
            c.execute("UPDATE sessions SET used=? WHERE hash=?", (now, row["hash"]))
            c.execute("UPDATE users SET seen=? WHERE id=?", (now, row["id"]))
        return row

    def handle_all(self):
        path = urlsplit(self.path).path.rstrip("/") or "/"
        method = "GET" if self.command == "HEAD" else self.command
        c = None
        try:
            name = ROUTES.get((method, path))
            arg = None
            if not name:
                m = re.fullmatch(r"/api/admin/users/(\d{1,12})", path)
                if m and method == "POST": name, arg = "admin_user", int(m[1])
            if not name: raise Problem(404, "Not found")
            c = db()
            getattr(self, name)(c, *([arg] if arg is not None else []))
        except Problem as p:
            # unread data would be taken for the next request
            if self.command in ("POST", "PUT"): self.close_connection = True
            self.send(p.code, {"error": p.text, "kind": p.kind})
        except (BrokenPipeError, ConnectionResetError, TimeoutError): self.close_connection = True
        except Exception as e:
            print("error:", type(e).__name__, e, file=sys.stderr, flush=True)
            self.close_connection = True
            try: self.send(500, {"error": "Something went wrong on the server", "kind": "error"})
            except OSError: pass
        finally:
            if c: c.close()

    do_GET = do_HEAD = do_POST = do_PUT = handle_all

    # ---------- accounts ----------
    def signup(self, c):
        d = self.body()
        name, pw = text(d, "name", 64), good_password(d.get("password"))
        if not NAME.match(name): raise Problem(400, "Use 3 to 24 letters or numbers for the name")
        if pw.lower() == name.lower(): raise Problem(400, "The password must differ from the name")
        if LIMITS.count(("signup", self.ip()), 3600) >= 5: raise Problem(429, "Too many sign-ups, try again in an hour")
        if c.execute("SELECT count(*) FROM users WHERE status='pending'").fetchone()[0] >= 200:
            raise Problem(429, "Too many people are waiting for approval, try again later")
        LIMITS.add(("signup", self.ip()))
        try: c.execute("INSERT INTO users(name,pass,created) VALUES(?,?,?)", (name, make_hash(pw), int(time.time())))
        except sqlite3.IntegrityError: raise Problem(409, "This name is taken")
        self.send(201, {"status": "pending"})

    def login(self, c):
        d = self.body()
        name, pw, device = text(d, "name", 64), d.get("password"), text(d, "device", 40, "phone") or "phone"
        if not isinstance(pw, str) or len(pw) > 128: raise Problem(401, "Wrong name or password")
        keys = [(("login-ip", self.ip()), 30), (("login-name", name.lower(), self.ip()), 8), (("login-name", name.lower()), 60)]
        if any(LIMITS.count(k, 900) >= most for k, most in keys): raise Problem(429, "Too many tries, wait 15 minutes")
        u = c.execute("SELECT * FROM users WHERE name=?", (name,)).fetchone()
        if not check_hash(pw, u["pass"] if u else DUMMY) or not u:
            for k, _ in keys: LIMITS.add(k)
            raise Problem(401, "Wrong name or password")
        LIMITS.clear(keys[1][0])
        if u["status"] == "pending": raise Problem(403, "Your account is waiting for approval", "pending")
        if u["status"] != "active": raise Problem(403, "This account is blocked", "blocked")
        web = d.get("web") is True
        if web and u["role"] != "admin": raise Problem(403, "Only an admin can log in here")
        t, now = secrets.token_urlsafe(32), int(time.time())
        c.execute("DELETE FROM sessions WHERE used<?", (now - SESSION_DAYS * 86400,))
        c.execute("INSERT INTO sessions VALUES(?,?,?,?,?)", (token_hash(t), u["id"], device, now, now))
        c.execute("UPDATE users SET seen=? WHERE id=?", (now, u["id"]))
        out = {"name": u["name"], "role": u["role"]}
        if web: self.send(200, out, extra=[("Set-Cookie", f"__Host-tbot={t}; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=86400")])
        else: self.send(200, {**out, "token": t})

    def logout(self, c):
        self.body()
        c.execute("DELETE FROM sessions WHERE hash=?", (token_hash(self.token()),))
        self.send(200, {"ok": True}, extra=[("Set-Cookie", "__Host-tbot=; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=0")])

    def me(self, c):
        u = self.user(c)
        self.send(200, {"name": u["name"], "role": u["role"], "rev": u["rev"]})

    def confirm(self, u, password):
        k = ("confirm", u["id"])
        if LIMITS.count(k, 900) >= 8: raise Problem(429, "Too many tries, wait 15 minutes")
        if not isinstance(password, str) or len(password) > 128 or not check_hash(password, u["pass"]):
            LIMITS.add(k)
            raise Problem(400, "The current password is wrong")

    def password(self, c):
        u, d = self.user(c), self.body()
        new = good_password(d.get("new"))
        self.confirm(u, d.get("old"))
        c.execute("UPDATE users SET pass=? WHERE id=?", (make_hash(new), u["id"]))
        c.execute("DELETE FROM sessions WHERE user=? AND hash<>?", (u["id"], u["hash"]))
        self.send(200, {"ok": True})

    def delete_me(self, c):
        u, d = self.user(c), self.body()
        self.confirm(u, d.get("password"))
        if u["role"] == "admin": raise Problem(400, "The admin account cannot be deleted here")
        c.execute("DELETE FROM users WHERE id=?", (u["id"],))
        self.send(200, {"ok": True})

    # ---------- settings and runs ----------
    def get_settings(self, c):
        u = self.user(c)
        self.send(200, {"rev": u["rev"], "data": json.loads(u["settings"] or "{}")})

    def put_settings(self, c):
        u, d = self.user(c), self.body()
        data = d.get("data")
        if not isinstance(data, dict) or len(data) > 200 or not all(
                isinstance(v, (bool, int)) or (isinstance(v, str) and len(v) <= 1000) for v in data.values()):
            raise Problem(400, "Wrong data")
        rev = c.execute("UPDATE users SET settings=?, rev=rev+1 WHERE id=? RETURNING rev", (json.dumps(data), u["id"])).fetchone()[0]
        self.send(200, {"rev": rev})

    def get_runs(self, c):
        u = self.user(c)
        rows = c.execute("SELECT device,started,items FROM runs WHERE user=? ORDER BY started DESC LIMIT 40", (u["id"],)).fetchall()
        self.send(200, {"runs": [{"device": r["device"], "started": r["started"], "items": json.loads(r["items"])} for r in rows]})

    def post_run(self, c):
        u, d = self.user(c), self.body()
        items, started = d.get("items"), d.get("started")
        if not isinstance(items, list) or len(items) > 60 or type(started) is not int: raise Problem(400, "Wrong data")
        clean = []
        for i in items:
            if not isinstance(i, dict): raise Problem(400, "Wrong data")
            clean.append({"key": text(i, "key", 30), "state": text(i, "state", 12), "note": text(i, "note", 200)})
        c.execute("INSERT OR IGNORE INTO runs(user,uid,device,started,items) VALUES(?,?,?,?,?)",
                  (u["id"], text(d, "id", 64), text(d, "device", 40, "phone"), min(started, int(time.time())), json.dumps(clean)))
        c.execute("DELETE FROM runs WHERE user=? AND id NOT IN (SELECT id FROM runs WHERE user=? ORDER BY started DESC LIMIT 100)", (u["id"], u["id"]))
        self.send(200, {"ok": True})

    # ---------- admin ----------
    def admin_users(self, c):
        me = self.user(c, admin=True)
        rows = c.execute("SELECT id,name,role,status,created,seen,(SELECT count(*) FROM sessions WHERE user=users.id) phones,"
                         "(SELECT count(*) FROM runs WHERE user=users.id) runs FROM users ORDER BY status<>'pending', name").fetchall()
        rel = c.execute("SELECT version,at FROM release").fetchone()
        self.send(200, {"me": me["id"], "users": [dict(r) for r in rows], "app": dict(rel) if rel else None})

    def admin_user(self, c, uid):
        me, do = self.user(c, admin=True), self.body().get("do")
        u = c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
        if not u: raise Problem(404, "This account no longer exists")
        if u["id"] == me["id"]: raise Problem(400, "You cannot change your own account here")
        if do == "approve": c.execute("UPDATE users SET status='active' WHERE id=?", (uid,))
        elif do == "block":
            c.execute("UPDATE users SET status='blocked' WHERE id=?", (uid,))
            c.execute("DELETE FROM sessions WHERE user=?", (uid,))
        elif do == "delete": c.execute("DELETE FROM users WHERE id=?", (uid,))
        elif do == "reset":
            new = secrets.token_urlsafe(9)
            c.execute("UPDATE users SET pass=? WHERE id=?", (make_hash(new), uid))
            c.execute("DELETE FROM sessions WHERE user=?", (uid,))
            return self.send(200, {"ok": True, "password": new})
        else: raise Problem(400, "Unknown action")
        self.send(200, {"ok": True})

    # ---------- the app itself ----------
    def app_latest(self, c):
        r = c.execute("SELECT version,size,sha256 FROM release").fetchone()
        if not r or not os.path.exists(APK): raise Problem(404, "No app has been uploaded yet")
        self.send(200, dict(r))

    def app_download(self, c):
        try: f = open(APK, "rb")
        except FileNotFoundError: raise Problem(404, "No app has been uploaded yet")
        with f:
            size = os.fstat(f.fileno()).st_size
            self.send_response(200)
            for k, v in [("Content-Type", "application/vnd.android.package-archive"), ("Content-Length", str(size)),
                         ("Content-Disposition", 'attachment; filename="TilesBot.apk"'), ("Cache-Control", "no-store"),
                         ("X-Content-Type-Options", "nosniff"), ("X-Robots-Tag", "noindex")]:
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD":
                while chunk := f.read(256 * 1024): self.wfile.write(chunk)

    def app_upload(self, c):
        given = self.headers.get("Authorization", "").removeprefix("Bearer ")
        if len(UPLOAD_KEY) < 20 or not hmac.compare_digest(given.encode(), UPLOAD_KEY.encode()): raise Problem(403, "Wrong key")
        version, n = self.headers.get("X-Version", ""), self.length()
        if not re.fullmatch(r"\d{1,5}(\.\d{1,6}){1,3}", version) or not 0 < n <= MAX_APK: raise Problem(400, "Wrong data")
        tmp, sha, left = APK + "." + secrets.token_hex(4), hashlib.sha256(), n
        try:
            with open(tmp, "wb") as f:
                while left:
                    chunk = self.rfile.read(min(left, 256 * 1024))
                    if not chunk: raise Problem(400, "The upload was cut off")
                    if left == n and not chunk.startswith(b"PK"): raise Problem(400, "This is not an APK")
                    f.write(chunk); sha.update(chunk); left -= len(chunk)
            os.replace(tmp, APK)
        finally:
            if os.path.exists(tmp): os.remove(tmp)
        c.execute("INSERT OR REPLACE INTO release VALUES(1,?,?,?,?)", (version, n, sha.hexdigest(), int(time.time())))
        self.send(200, {"version": version, "sha256": sha.hexdigest()})

    # ---------- pages ----------
    def page(self, name, kind):
        with open(os.path.join(HERE, "web", name), "rb") as f: self.send(200, f.read(), kind)

    def home(self, c): self.page("index.html", "text/html; charset=utf-8")
    def admin(self, c): self.page("admin.html", "text/html; charset=utf-8")
    def css(self, c): self.page("style.css", "text/css; charset=utf-8")
    def js(self, c): self.page("admin.js", "text/javascript; charset=utf-8")
    def robots(self, c): self.send(200, b"User-agent: *\nDisallow: /\n", "text/plain")
    def health(self, c): c.execute("SELECT 1"); self.send(200, {"ok": True})


ROUTES = {
    ("GET", "/"): "home", ("GET", "/admin"): "admin", ("GET", "/style.css"): "css", ("GET", "/admin.js"): "js",
    ("GET", "/robots.txt"): "robots", ("GET", "/health"): "health",
    ("POST", "/api/signup"): "signup", ("POST", "/api/login"): "login", ("POST", "/api/logout"): "logout",
    ("GET", "/api/me"): "me", ("POST", "/api/password"): "password", ("POST", "/api/delete"): "delete_me",
    ("GET", "/api/settings"): "get_settings", ("PUT", "/api/settings"): "put_settings",
    ("GET", "/api/runs"): "get_runs", ("POST", "/api/runs"): "post_run",
    ("GET", "/api/admin/users"): "admin_users",
    ("GET", "/api/app/latest"): "app_latest", ("GET", "/api/app/download"): "app_download", ("PUT", "/api/app/upload"): "app_upload",
}


def make_admin(name):
    """Creates the admin, or gives an existing account admin rights and a new password."""
    if not NAME.match(name): sys.exit("Use 3 to 24 letters or numbers for the name")
    while True:
        pw = getpass.getpass("Password for " + name + " (at least 8 characters): ")
        if len(pw) < 8 or len(pw) > 128: print("Use 8 to 128 characters."); continue
        if pw == getpass.getpass("Same password again: "): break
        print("They were not the same, try again.")
    c = db()
    c.execute("INSERT INTO users(name,pass,role,status,created) VALUES(?,?,'admin','active',?) "
              "ON CONFLICT(name) DO UPDATE SET pass=excluded.pass, role='admin', status='active'", (name, make_hash(pw), int(time.time())))
    c.execute("DELETE FROM sessions WHERE user=(SELECT id FROM users WHERE name=?)", (name,))
    print("Admin " + name + " is ready.")


if __name__ == "__main__":
    setup()
    if len(sys.argv) == 3 and sys.argv[1] == "admin": make_admin(sys.argv[2])
    else:
        ThreadingHTTPServer.daemon_threads = True
        print("Tiles Bot server on port", PORT, flush=True)
        ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
