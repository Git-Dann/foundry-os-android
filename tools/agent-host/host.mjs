#!/usr/bin/env node
// Foundry OS agent host. Runs on a machine you control (e.g. your Mac) and connects OUTWARD to the
// relay, so nothing listens on your network. It is not a remote shell:
//   - it only runs actions named in its config file, as fixed argv arrays (no shell, no string concat);
//   - device input can only fill whole argv slots declared as "{param}", with length limits;
//   - every action waits for an explicit approval on the device, which shows the exact command;
//   - output is capped and only the tail is sent back; nothing is logged locally beyond ids and states.
//
//   FOUNDRY_AGENT_HOST_TOKEN=... node tools/agent-host/host.mjs --config ~/.foundry/agent-host.json
import { spawn } from "node:child_process";
import { readFileSync } from "node:fs";
import { homedir } from "node:os";

const OUTPUT_CAP = 64 * 1024;
const SEND_TAIL = 8 * 1024;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const log = (...a) => console.log(new Date().toISOString(), ...a);

// Foundry issues the host id with its token (phone: Settings → Remote agents → Add a machine);
// the environment wins over the file so the same config works against the dev relay and Foundry.
export function loadConfig(path, env = process.env) {
  const c = JSON.parse(readFileSync(path, "utf8"));
  if (env.FOUNDRY_AGENT_HOST_ID) c.hostId = env.FOUNDRY_AGENT_HOST_ID;
  if (env.FOUNDRY_URL) c.relay = env.FOUNDRY_URL;
  if (!c.hostId || !c.name || !c.relay || !Array.isArray(c.actions)) throw new Error("config needs hostId, name, relay and actions");
  for (const a of c.actions) validateAction(a);
  return c;
}

export function validateAction(a) {
  if (!/^[a-z0-9-]{1,64}$/.test(a.id ?? "")) throw new Error(`bad action id ${a.id}`);
  if (!Array.isArray(a.argv) || a.argv.length === 0 || a.argv.some((x) => typeof x !== "string")) throw new Error(`${a.id}: argv must be a non-empty string array`);
  if (/^\{.*\}$/.test(a.argv[0])) throw new Error(`${a.id}: the program itself cannot be a parameter`);
  const params = new Set((a.params ?? []).map((p) => p.name));
  for (const slot of a.argv.filter((x) => /^\{.*\}$/.test(x))) if (!params.has(slot.slice(1, -1))) throw new Error(`${a.id}: undeclared parameter ${slot}`);
  for (const x of a.argv) if (x.includes("{") && !/^\{[a-zA-Z0-9_]+\}$/.test(x)) throw new Error(`${a.id}: parameters must fill a whole argv slot`);
}

/** Builds the exact argv for a request, or throws. Device input never reaches a shell. */
export function buildArgv(action, args) {
  const out = [];
  for (const x of action.argv) {
    const m = /^\{([a-zA-Z0-9_]+)\}$/.exec(x);
    if (!m) { out.push(x); continue; }
    const p = action.params.find((q) => q.name === m[1]);
    const v = args?.[m[1]];
    if (typeof v !== "string" || v.length === 0) throw new Error(`missing parameter ${m[1]}`);
    if (v.length > (p.maxLength || 500)) throw new Error(`parameter ${m[1]} is too long`);
    if (v.includes("\0")) throw new Error(`parameter ${m[1]} contains a NUL byte`);
    if (v.startsWith("-") && !p.allowLeadingDash) throw new Error(`parameter ${m[1]} cannot start with "-" (option injection)`);
    out.push(v);
  }
  return out;
}

const quote = (s) => (/^[\w@%+=:,./-]+$/.test(s) ? s : `'${s.replace(/'/g, `'\\''`)}'`);
export const display = (argv, cwd) => `cd ${quote(cwd)} && ${argv.map(quote).join(" ")}`;
const expand = (p) => (p?.startsWith("~/") ? homedir() + p.slice(1) : p ?? homedir());

export function createHost(config, { token, fetchImpl = fetch, pollMs = 2000 } = {}) {
  const base = config.relay.replace(/\/$/, "") + "/api/os/v1/agent/host";
  const call = async (method, path, body) => {
    const r = await fetchImpl(base + path, { method, headers: { authorization: `Bearer ${token}`, "content-type": "application/json" }, body: body ? JSON.stringify(body) : undefined });
    if (r.status === 204) return null;
    const data = await r.json().catch(() => ({}));
    if (!r.ok && r.status !== 409) throw new Error(`${method} ${path}: HTTP ${r.status} ${data.error ?? ""}`);
    return { status: r.status, ...data };
  };
  const send = (id, body) => call("POST", `/sessions/${id}/events`, body);

  const heartbeat = () => call("POST", "/heartbeat", {
    hostId: config.hostId, name: config.name,
    actions: config.actions.map((a) => ({ id: a.id, description: a.description ?? "", risk: a.risk ?? "SENSITIVE", params: a.params ?? [] })),
  });

  async function waitForDecision(approvalId) {
    for (;;) {
      const a = await call("GET", `/approvals/${approvalId}`);
      if (a.decision !== "PENDING") return a.decision;
      await sleep(pollMs);
    }
  }

  function run(argv, cwd, timeoutMs, isCancelled) {
    return new Promise((resolve) => {
      let out = Buffer.alloc(0), truncated = false, settled = false;
      const child = spawn(argv[0], argv.slice(1), { cwd, shell: false, env: { PATH: process.env.PATH, HOME: homedir(), LANG: "en_GB.UTF-8" }, stdio: ["ignore", "pipe", "pipe"] });
      const keep = (b) => { out = Buffer.concat([out, b]); if (out.length > OUTPUT_CAP) { out = out.subarray(out.length - OUTPUT_CAP); truncated = true; } };
      child.stdout.on("data", keep); child.stderr.on("data", keep);
      const timer = setTimeout(() => { child.kill("SIGTERM"); keep(Buffer.from("\n[foundry] timed out\n")); }, timeoutMs);
      const watch = setInterval(async () => { if (await isCancelled().catch(() => false)) { child.kill("SIGTERM"); keep(Buffer.from("\n[foundry] cancelled on device\n")); } }, pollMs * 2);
      const done = (exitCode) => {
        if (settled) return; settled = true; clearTimeout(timer); clearInterval(watch);
        const text = out.toString("utf8");
        resolve({ exitCode, output: text.slice(-SEND_TAIL), truncated: truncated || text.length > SEND_TAIL });
      };
      child.on("error", (e) => { keep(Buffer.from(`[foundry] could not start: ${e.code ?? e.message}\n`)); done(null); });
      child.on("close", (code) => done(code));
    });
  }

  /** Handles at most one queued session. Returns the session id handled, or null. */
  async function runOnce() {
    const s = await call("GET", `/next/${encodeURIComponent(config.hostId)}`);
    if (!s) return null;
    log("session", s.id, "action", s.action);
    const action = config.actions.find((a) => a.id === s.action);
    let argv;
    try {
      if (!action) throw new Error("action is not configured on this host");
      argv = buildArgv(action, s.args);
    } catch (e) {
      await send(s.id, { type: "FAILED", message: `Rejected: ${e.message}` });
      return s.id;
    }
    const cwd = expand(action.cwd);
    const approval = await send(s.id, { type: "APPROVAL_REQUEST", summary: action.description || action.id, detail: display(argv, cwd), risk: action.risk ?? "SENSITIVE" });
    if (approval.status === 409) return s.id;
    const decision = await waitForDecision(approval.id);
    log("session", s.id, "decision", decision);
    if (decision !== "APPROVED") {
      if (decision === "EXPIRED") await send(s.id, { type: "FAILED", message: "Approval expired" });
      return s.id;
    }
    await send(s.id, { type: "PROGRESS", message: "Running" });
    const isCancelled = async () => (await call("GET", `/approvals/${approval.id}`)).sessionState === "CANCELLED";
    const r = await run(argv, cwd, (action.timeoutSeconds ?? 600) * 1000, isCancelled);
    log("session", s.id, "exit", r.exitCode);
    await send(s.id, { type: r.exitCode === 0 ? "COMPLETED" : "FAILED", exitCode: r.exitCode, output: r.output, truncated: r.truncated, message: `Exited with ${r.exitCode}` });
    return s.id;
  }

  async function loop() {
    let failures = 0, lastBeat = 0;
    for (;;) {
      try {
        if (Date.now() - lastBeat > 20000) { await heartbeat(); lastBeat = Date.now(); }
        const handled = await runOnce();
        failures = 0;
        if (!handled) await sleep(pollMs);
      } catch (e) {
        failures++;
        log("relay error", e.message);
        await sleep(Math.min(60000, 1000 * 2 ** Math.min(failures, 6)));
      }
    }
  }
  return { heartbeat, runOnce, loop };
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const i = process.argv.indexOf("--config");
  const path = i > 0 ? process.argv[i + 1] : `${homedir()}/.foundry/agent-host.json`;
  const token = process.env.FOUNDRY_AGENT_HOST_TOKEN;
  if (!token) { console.error("Set FOUNDRY_AGENT_HOST_TOKEN"); process.exit(1); }
  const config = loadConfig(path);
  log(`agent host ${config.hostId} with ${config.actions.length} actions, relay ${config.relay}`);
  createHost(config, { token }).loop();
}
