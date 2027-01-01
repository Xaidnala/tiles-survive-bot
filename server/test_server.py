import json, os, subprocess, sys, tempfile, time, unittest, urllib.error, urllib.request
HERE = os.path.dirname(os.path.abspath(__file__))
KEY = "k" * 40

class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.TemporaryDirectory()
        cls.env = {**os.environ, "DATA_DIR": cls.dir.name, "PORT": "3999", "HOST": "127.0.0.1", "UPLOAD_KEY": KEY}
        cls.p = subprocess.Popen([sys.executable, os.path.join(HERE, "server.py")], env=cls.env, stdout=subprocess.DEVNULL)
        for _ in range(50):
            try: urllib.request.urlopen("http://127.0.0.1:3999/health"); break
            except OSError: time.sleep(.1)
        code = "import server,time;c=server.db();c.execute(\"INSERT INTO users(name,pass,role,status,created) VALUES('boss',?,'admin','active',1)\",(server.make_hash('bosspass1'),))"
        subprocess.run([sys.executable, "-c", code], cwd=HERE, env=cls.env, check=True)

    @classmethod
    def tearDownClass(cls): cls.p.terminate(); cls.p.wait(); cls.dir.cleanup()

    def call(self, method, path, data=None, token=None, ip="1.1.1.1", raw=None, **headers):
        h = {"X-Forwarded-For": ip, **{k.replace("_", "-"): v for k, v in headers.items()}}
        if token: h["Authorization"] = "Bearer " + token
        if data is not None: h.setdefault("Content-Type", "application/json")
        r = urllib.request.Request("http://127.0.0.1:3999" + path, raw if raw is not None else json.dumps(data).encode() if data is not None else None, h, method=method)
        try:
            with urllib.request.urlopen(r) as a: body, code, self.head = a.read(), a.status, a.headers
        except urllib.error.HTTPError as e: body, code, self.head = e.read(), e.code, e.headers
        try: return code, json.loads(body)
        except ValueError: return code, body

    def person(self, name, ip):
        self.assertEqual(self.call("POST", "/api/signup", {"name": name, "password": "password-" + name}, ip=ip)[0], 201)
        boss = self.call("POST", "/api/login", {"name": "boss", "password": "bosspass1"})[1]["token"]
        uid = next(u["id"] for u in self.call("GET", "/api/admin/users", token=boss)[1]["users"] if u["name"] == name)
        return boss, uid

    def login(self, name, ip="5.5.5.5", pw=None): return self.call("POST", "/api/login", {"name": name, "password": pw or "password-" + name, "device": "Redmi"}, ip=ip)

    def test_life_of_an_account(self):
        boss, uid = self.person("anna", "2.2.2.2")
        code, d = self.login("anna"); self.assertEqual((code, d["kind"]), (403, "pending"))
        self.assertEqual(self.call("POST", f"/api/admin/users/{uid}", {"do": "approve"}, boss)[0], 200)
        t = self.login("ANNA", pw="password-anna")[1]["token"]
        self.assertEqual(self.call("GET", "/api/admin/users", token=t)[0], 403)
        self.assertEqual(self.call("POST", f"/api/admin/users/{uid}", {"do": "approve"}, t)[0], 403)
        self.assertEqual(self.call("PUT", "/api/settings", {"data": {"vip": True, "hours": 4}}, t)[1], {"rev": 1})
        self.assertEqual(self.call("GET", "/api/settings", token=t)[1], {"rev": 1, "data": {"vip": True, "hours": 4}})
        self.assertEqual(self.call("GET", "/api/settings", token=boss)[1]["data"], {})
        run = {"id": "r1", "device": "Redmi", "started": 1000, "items": [{"key": "vip", "state": "DONE", "note": "<b>x</b>"}]}
        for _ in range(2): self.assertEqual(self.call("POST", "/api/runs", run, t)[0], 200)
        self.assertEqual(len(self.call("GET", "/api/runs", token=t)[1]["runs"]), 1)
        self.assertEqual(self.call("GET", "/api/runs", token=boss)[1]["runs"], [])
        t2 = self.login("anna")[1]["token"]
        self.assertEqual(self.call("POST", "/api/password", {"old": "nope", "new": "new-password"}, t)[0], 400)
        self.assertEqual(self.call("POST", "/api/password", {"old": "password-anna", "new": "new-password"}, t)[0], 200)
        self.assertEqual(self.call("GET", "/api/me", token=t)[0], 200)
        self.assertEqual(self.call("GET", "/api/me", token=t2)[0], 401)
        new = self.call("POST", f"/api/admin/users/{uid}", {"do": "reset"}, boss)[1]["password"]
        self.assertEqual(self.call("GET", "/api/me", token=t)[0], 401)
        t = self.login("anna", pw=new)[1]["token"]
        self.call("POST", f"/api/admin/users/{uid}", {"do": "block"}, boss)
        self.assertEqual(self.call("GET", "/api/me", token=t)[0], 401)
        self.assertEqual(self.login("anna", pw=new)[1]["kind"], "blocked")

    def test_delete_own_account(self):
        boss, uid = self.person("cleo", "2.2.2.9")
        self.call("POST", f"/api/admin/users/{uid}", {"do": "approve"}, boss)
        t = self.login("cleo", "5.5.5.6")[1]["token"]
        self.assertEqual(self.call("POST", "/api/delete", {"password": "password-cleo"}, t)[0], 200)
        self.assertEqual(self.login("cleo", "5.5.5.6")[0], 401)

    def test_bad_signups(self):
        s = lambda n, p, ip="3.3.3.3": self.call("POST", "/api/signup", {"name": n, "password": p}, ip=ip)[0]
        self.assertEqual(s("x", "longenough"), 400); self.assertEqual(s("<script>", "longenough"), 400)
        self.assertEqual(s("bobby", "1234"), 400); self.assertEqual(s("bobbybobby", "bobbybobby"), 400)
        self.assertEqual(s("BOSS", "longenough"), 409)
        self.assertEqual(self.call("POST", "/api/signup", {"name": "aaa", "password": "longenough"}, ip="3.1.1.1", Content_Type="text/plain")[0], 415)
        self.assertEqual([s(f"many{i}", "longenough", "3.3.3.4") for i in range(6)], [201] * 5 + [429])

    def test_guessing_is_slowed(self):
        codes = [self.call("POST", "/api/login", {"name": "nobody", "password": "wrong-one"}, ip="4.4.4.4")[0] for _ in range(10)]
        self.assertEqual(codes, [401] * 8 + [429] * 2)
        self.assertEqual(self.call("POST", "/api/login", {"name": "boss", "password": "bosspass1"}, ip="4.4.4.5")[0], 200)

    def test_admin_page_uses_a_safe_cookie(self):
        self.assertEqual(self.call("POST", "/api/login", {"name": "boss", "password": "bosspass1", "web": True}, ip="6.6.6.6")[1].get("token"), None)
        ck = self.head["Set-Cookie"]
        for w in ("HttpOnly", "Secure", "SameSite=Strict"): self.assertIn(w, ck)
        self.assertEqual(self.call("GET", "/api/admin/users", Cookie=ck.split(";")[0])[0], 200)
        for p in ("/", "/admin", "/admin.js", "/style.css"): self.assertEqual(self.call("GET", p)[0], 200)
        self.assertEqual(self.call("GET", "/../server.py")[0], 404)

    def test_app_updates(self):
        self.assertEqual(self.call("GET", "/api/app/latest")[0], 404)
        up = lambda key, raw, v="1.0.9": self.call("PUT", "/api/app/upload", token=key, raw=raw, X_Version=v)[0]
        self.assertEqual(up("wrong", b"PK123"), 403); self.assertEqual(up("", b"PK123"), 403)
        self.assertEqual(up(KEY, b"no apk"), 400); self.assertEqual(up(KEY, b"PK123", "../x"), 400)
        self.assertEqual(up(KEY, b"PK" + b"1" * 600000), 200)
        self.assertEqual(self.call("GET", "/api/app/latest")[1]["version"], "1.0.9")
        self.assertEqual(len(self.call("GET", "/api/app/download")[1]), 600002)

if __name__ == "__main__": unittest.main()
