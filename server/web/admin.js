"use strict";
const $ = id => document.getElementById(id);
async function call(path, data) {
  const r = await fetch(path, data ? { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(data) } : {});
  const j = await r.json().catch(() => ({ error: "The server did not answer" }));
  if (!r.ok) { const e = new Error(j.error); e.status = r.status; throw e; }
  return j;
}
const day = t => t ? new Date(t * 1000).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" }) : "never";
function el(tag, text, cls) { const e = document.createElement(tag); if (text) e.textContent = text; if (cls) e.className = cls; return e; }
function say(...parts) { $("message").replaceChildren(...parts); }

function row(u, me) {
  const box = el("div", "", "user");
  const top = el("div", "", "top");
  top.append(el("strong", u.name), el("span", { pending: "Waiting", active: u.role === "admin" ? "Admin" : "Active", blocked: "Blocked" }[u.status], u.status));
  box.append(top, el("div", u.status === "pending" ? "Signed up " + day(u.created) : `Last seen ${day(u.seen)}, ${u.phones} logged in, ${u.runs} runs`, "soft"));
  if (u.id === me) return box;
  const row = el("div", "", "row");
  const act = (label, what, ask) => {
    const b = el("button", label);
    b.onclick = async () => {
      if (ask && !confirm(ask)) return;
      b.disabled = true;
      try {
        const r = await call("/api/admin/users/" + u.id, { do: what });
        if (r.password) say(`New password for ${u.name}, shown only once: `, el("code", r.password)); else say(`${u.name}: done`);
      } catch (e) { say(el("span", e.message, "error")); }
      load();
    };
    row.append(b);
  };
  if (u.status !== "active") act(u.status === "pending" ? "Approve" : "Unblock", "approve");
  if (u.status === "active") { act("New password", "reset", `Give ${u.name} a new password? Their phones will be logged out.`); act("Block", "block", `Block ${u.name}? Their phones will be logged out.`); }
  act(u.status === "pending" ? "Decline" : "Delete", "delete", `Delete ${u.name} and their settings and runs? This cannot be undone.`);
  box.append(row);
  return box;
}
async function load() {
  try {
    const d = await call("/api/admin/users");
    $("login").hidden = true; $("panel").hidden = false;
    $("app").textContent = d.app ? `App version ${d.app.version}, uploaded ${day(d.app.at)}` : "No app uploaded yet";
    const waiting = d.users.filter(u => u.status === "pending");
    $("waiting").hidden = !waiting.length;
    $("pendingList").replaceChildren(...waiting.map(u => row(u, d.me)));
    $("userList").replaceChildren(...d.users.filter(u => u.status !== "pending").map(u => row(u, d.me)));
  } catch (e) {
    if (e.status === 401 || e.status === 403) { $("panel").hidden = true; $("login").hidden = false; } else say(el("span", e.message, "error"));
  }
}
$("login").onsubmit = async ev => {
  ev.preventDefault(); $("loginError").textContent = "";
  try { await call("/api/login", { name: $("name").value, password: $("password").value, device: "Admin page", web: true }); $("password").value = ""; load(); }
  catch (e) { $("loginError").textContent = e.message; }
};
$("logout").onclick = async () => { await call("/api/logout", {}).catch(() => {}); load(); };
load();
