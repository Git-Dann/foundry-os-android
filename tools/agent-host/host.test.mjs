// End-to-end: real relay (dev server) + real host process logic + real child processes.
// Run: node --test tools/agent-host/host.test.mjs
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { buildArgv, validateAction, createHost, display, loadConfig } from "./host.mjs";

process.env.DEV_INGEST_TOKEN = "phone-token";
process.env.DEV_AGENT_HOST_TOKEN = "host-token";
process.argv.push("--data", mkdtempSync(join(tmpdir(), "agent-")), "--processing-ms", "0");
const { server } = await import("../dev-ingest-server/server.mjs");
let relay, api;
before(() => new Promise((r) => server.listen(0, "127.0.0.1", () => { relay = `http://127.0.0.1:${server.address().port}`; api = relay + "/api/os/v1/agent"; r(); })));
after(() => server.close());

const cwd = tmpdir();
const config = () => ({
  hostId: "test-host", name: "Test host", relay,
  actions: [
    { id: "echo", description: "Echo a message", risk: "LOW", cwd, argv: ["node", "-e", "console.log(process.argv[1])", "{msg}"], params: [{ name: "msg", maxLength: 50 }] },
    { id: "fail", description: "Exit 3", risk: "SENSITIVE", cwd, argv: ["node", "-e", "process.exit(3)"] },
  ],
});
const phone = (method, path, body) => fetch(api + path, { method, headers: { authorization: "Bearer phone-token", "content-type": "application/json" }, body: body && JSON.stringify(body) });
const until = async (fn) => { for (let i = 0; i < 200; i++) { const v = await fn(); if (v) return v; await new Promise((r) => setTimeout(r, 20)); } throw new Error("timed out"); };

test("argv building never concatenates or shells out", () => {
  const a = config().actions[0];
  assert.deepEqual(buildArgv(a, { msg: "hi; rm -rf ~" }).at(-1), "hi; rm -rf ~");
  assert.throws(() => buildArgv(a, { msg: "--evil" }), /option injection/);
  assert.throws(() => buildArgv(a, { msg: "x".repeat(51) }), /too long/);
  assert.throws(() => buildArgv(a, {}), /missing/);
  assert.throws(() => validateAction({ id: "x", argv: ["{p}"], params: [{ name: "p" }] }), /program itself/);
  assert.throws(() => validateAction({ id: "x", argv: ["echo", "pre{p}"], params: [{ name: "p" }] }), /whole argv slot/);
  assert.equal(display(["echo", "a b"], "/tmp"), "cd /tmp && echo 'a b'");
});

test("tokens are separated by role", async () => {
  assert.equal((await phone("POST", "/host/heartbeat", {})).status, 403);
  const r = await fetch(relay + "/api/os/v1/uploads", { method: "POST", headers: { authorization: "Bearer host-token" }, body: "{}" });
  assert.equal(r.status, 403);
});

test("queue, approve on device, run, result", async () => {
  const host = createHost(config(), { token: "host-token", pollMs: 10 });
  await host.heartbeat();
  const hosts = await (await phone("GET", "/hosts")).json();
  assert.equal(hosts.hosts[0].online, true);

  const s = await (await phone("POST", "/sessions", { idempotencyKey: "k1", hostId: "test-host", action: "echo", args: { msg: "hello foundry" } })).json();
  assert.equal(s.state, "QUEUED");
  const again = await (await phone("POST", "/sessions", { idempotencyKey: "k1", hostId: "test-host", action: "echo", args: { msg: "hello foundry" } })).json();
  assert.equal(again.id, s.id, "idempotent");

  const handled = host.runOnce();
  const waiting = await until(async () => { const v = await (await phone("GET", `/sessions/${s.id}`)).json(); return v.state === "WAITING_FOR_APPROVAL" && v; });
  assert.match(waiting.pendingApproval.detail, /hello foundry/, "device sees the exact command");
  assert.equal((await phone("POST", `/approvals/${waiting.pendingApproval.id}`, { decision: "APPROVE" })).status, 200);
  assert.equal((await phone("POST", `/approvals/${waiting.pendingApproval.id}`, { decision: "APPROVE" })).status, 409, "single use");
  await handled;
  const done = await (await phone("GET", `/sessions/${s.id}`)).json();
  assert.equal(done.state, "COMPLETED");
  assert.equal(done.result.exitCode, 0);
  assert.equal(done.result.output.trim(), "hello foundry");
});

test("deny means nothing runs", async () => {
  const host = createHost(config(), { token: "host-token", pollMs: 10 });
  const s = await (await phone("POST", "/sessions", { idempotencyKey: "k2", hostId: "test-host", action: "fail" })).json();
  const handled = host.runOnce();
  const w = await until(async () => { const v = await (await phone("GET", `/sessions/${s.id}`)).json(); return v.pendingApproval && v; });
  await phone("POST", `/approvals/${w.pendingApproval.id}`, { decision: "DENY" });
  await handled;
  const v = await (await phone("GET", `/sessions/${s.id}`)).json();
  assert.equal(v.state, "CANCELLED");
  assert.equal(v.result, null);
});

test("invalid device input is rejected by the host before approval", async () => {
  const host = createHost(config(), { token: "host-token", pollMs: 10 });
  const s = await (await phone("POST", "/sessions", { idempotencyKey: "k3", hostId: "test-host", action: "echo", args: { msg: "-rf" } })).json();
  await host.runOnce();
  const v = await (await phone("GET", `/sessions/${s.id}`)).json();
  assert.equal(v.state, "FAILED");
  assert.equal(v.pendingApproval, null);
});

test("unknown action is refused by the relay", async () => {
  const r = await phone("POST", "/sessions", { idempotencyKey: "k4", hostId: "test-host", action: "rm" });
  assert.equal(r.status, 422);
});

test("Foundry-issued host id and URL override the config file", () => {
  const p = join(mkdtempSync(join(tmpdir(), "cfg-")), "c.json");
  writeFileSync(p, JSON.stringify({ hostId: "local", name: "Mac", relay: "http://x", actions: [{ id: "echo", argv: ["echo"] }] }));
  assert.equal(loadConfig(p, {}).hostId, "local");
  const c = loadConfig(p, { FOUNDRY_AGENT_HOST_ID: "h_123", FOUNDRY_URL: "https://f.example" });
  assert.equal(c.hostId, "h_123");
  assert.equal(c.relay, "https://f.example");
});
