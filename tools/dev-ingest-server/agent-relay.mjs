// Agent relay, contract v1 (docs/api/foundry-os-agent-v1.md). DEVELOPMENT ONLY.
//
// The relay never executes anything. The phone queues a request for a named action, the host
// (tools/agent-host) polls outbound, asks for approval with the exact command, and only runs it
// once the phone approves. Phone and host use different tokens, so a phone token cannot act as a host.
import { randomUUID } from "node:crypto";

const APPROVAL_TTL_MS = 10 * 60 * 1000;
const HOST_STALE_MS = 60 * 1000;
const TERMINAL = new Set(["COMPLETED", "FAILED", "CANCELLED"]);
const MAX_TEXT = 8 * 1024;

const str = (v, max) => typeof v === "string" && v.length > 0 && v.length <= max;
const clip = (s) => (typeof s === "string" ? s.slice(0, MAX_TEXT) : undefined);

export function agentRoutes({ state, save, json, err, readJson }) {
  state.agent ??= { sessions: {}, byKey: {}, hosts: {}, approvals: {} };
  const A = state.agent;
  const now = () => Date.now();

  const event = (s, type, message) => {
    s.events.push({ at: now(), type, message: clip(message) ?? null });
    if (s.events.length > 200) s.events.shift();
    s.updatedAt = now();
  };
  const approvalView = (a) => {
    if (a.decision === "PENDING" && now() > a.expiresAt) a.decision = "EXPIRED";
    return a;
  };
  const view = (s) => ({
    ...s,
    pendingApproval: s.approvalId ? approvalView(A.approvals[s.approvalId]) : null,
  });

  // ----- phone -----
  async function createSession(req, res) {
    const b = await readJson(req, 64 * 1024);
    if (!str(b.idempotencyKey, 200) || !str(b.hostId, 100) || !str(b.action, 64)) return err(res, 400, "idempotencyKey, hostId and action are required");
    const args = b.args ?? {};
    if (typeof args !== "object" || Array.isArray(args) || Object.values(args).some((v) => typeof v !== "string" || v.length > 4000))
      return err(res, 400, "args must be an object of strings up to 4000 chars");
    const existing = A.byKey[b.idempotencyKey];
    if (existing) return json(res, 200, view(A.sessions[existing]));
    const host = A.hosts[b.hostId];
    if (!host) return err(res, 404, "Unknown host");
    if (!host.actions.some((a) => a.id === b.action)) return err(res, 422, "Host does not offer that action");
    const id = randomUUID();
    const s = { id, hostId: b.hostId, action: b.action, args, state: "QUEUED", createdAt: now(), updatedAt: now(), events: [], approvalId: null, result: null };
    event(s, "QUEUED", `Queued ${b.action}`);
    A.sessions[id] = s;
    A.byKey[b.idempotencyKey] = id;
    save();
    json(res, 201, view(s));
  }

  function listHosts(res) {
    const hosts = Object.values(A.hosts).map((h) => ({ ...h, online: now() - h.lastSeenAt < HOST_STALE_MS }));
    json(res, 200, { hosts });
  }

  function getSession(res, id) {
    const s = A.sessions[id];
    if (!s) return err(res, 404, "Unknown session");
    json(res, 200, view(s));
  }

  async function decide(req, res, approvalId) {
    const a = A.approvals[approvalId];
    if (!a) return err(res, 404, "Unknown approval");
    const b = await readJson(req, 4 * 1024);
    if (b.decision !== "APPROVE" && b.decision !== "DENY") return err(res, 400, "decision must be APPROVE or DENY");
    approvalView(a);
    if (a.decision !== "PENDING") return err(res, 409, `Approval already ${a.decision}`);
    a.decision = b.decision === "APPROVE" ? "APPROVED" : "DENIED";
    a.decidedAt = now();
    const s = A.sessions[a.sessionId];
    event(s, a.decision, a.decision === "APPROVED" ? "Approved on device" : "Denied on device");
    if (a.decision === "DENIED") { s.state = "CANCELLED"; s.approvalId = null; }
    save();
    json(res, 200, a);
  }

  function cancel(res, id) {
    const s = A.sessions[id];
    if (!s) return err(res, 404, "Unknown session");
    if (!TERMINAL.has(s.state)) {
      s.state = "CANCELLED";
      if (s.approvalId) A.approvals[s.approvalId].decision = "DENIED";
      event(s, "CANCELLED", "Cancelled on device");
      save();
    }
    json(res, 200, view(s));
  }

  // ----- host -----
  async function heartbeat(req, res) {
    const b = await readJson(req, 64 * 1024);
    if (!str(b.hostId, 100) || !str(b.name, 100) || !Array.isArray(b.actions)) return err(res, 400, "hostId, name and actions are required");
    const actions = b.actions.slice(0, 50).map((a) => ({
      id: String(a.id).slice(0, 64), description: String(a.description ?? "").slice(0, 300),
      risk: ["LOW", "SENSITIVE", "DESTRUCTIVE"].includes(a.risk) ? a.risk : "SENSITIVE",
      params: Array.isArray(a.params) ? a.params.slice(0, 10).map((p) => ({ name: String(p.name).slice(0, 40), maxLength: Number(p.maxLength) || 0 })) : [],
    }));
    A.hosts[b.hostId] = { hostId: b.hostId, name: b.name, actions, lastSeenAt: now() };
    save();
    json(res, 200, { ok: true });
  }

  function next(res, hostId) {
    if (A.hosts[hostId]) A.hosts[hostId].lastSeenAt = now();
    const s = Object.values(A.sessions).filter((x) => x.hostId === hostId && x.state === "QUEUED").sort((a, b) => a.createdAt - b.createdAt)[0];
    if (!s) { res.writeHead(204); return res.end(); }
    s.state = "WORKING";
    event(s, "CLAIMED", "Picked up by host");
    save();
    json(res, 200, s);
  }

  async function hostEvent(req, res, id) {
    const s = A.sessions[id];
    if (!s) return err(res, 404, "Unknown session");
    if (TERMINAL.has(s.state)) return json(res, 409, { error: "Session is finished", state: s.state });
    const b = await readJson(req, 64 * 1024);
    if (b.type === "APPROVAL_REQUEST") {
      if (!str(b.summary, 300) || !str(b.detail, MAX_TEXT)) return err(res, 400, "summary and detail are required");
      const a = { id: randomUUID(), sessionId: id, summary: b.summary, detail: b.detail, risk: ["LOW", "SENSITIVE", "DESTRUCTIVE"].includes(b.risk) ? b.risk : "SENSITIVE", decision: "PENDING", requestedAt: now(), expiresAt: now() + APPROVAL_TTL_MS };
      A.approvals[a.id] = a;
      s.approvalId = a.id;
      s.state = "WAITING_FOR_APPROVAL";
      event(s, "APPROVAL_REQUEST", b.summary);
      save();
      return json(res, 201, a);
    }
    if (b.type === "PROGRESS") { s.state = "WORKING"; s.approvalId = null; event(s, "PROGRESS", b.message); save(); return json(res, 200, { ok: true }); }
    if (b.type === "COMPLETED" || b.type === "FAILED") {
      s.state = b.type;
      s.approvalId = null;
      s.result = { exitCode: Number.isInteger(b.exitCode) ? b.exitCode : null, output: clip(b.output) ?? "", truncated: !!b.truncated };
      event(s, b.type, b.message);
      save();
      return json(res, 200, { ok: true });
    }
    err(res, 400, "type must be APPROVAL_REQUEST, PROGRESS, COMPLETED or FAILED");
  }

  function hostApproval(res, id) {
    const a = A.approvals[id];
    if (!a) return err(res, 404, "Unknown approval");
    const s = A.sessions[a.sessionId];
    json(res, 200, { ...approvalView(a), sessionState: s.state });
  }

  /** r: path segments after /api/os/v1. role: "phone" | "host". Returns false if not an agent route. */
  return async function route(req, res, r, role) {
    if (r[0] !== "agent") return false;
    const m = req.method, q = r.slice(1);
    if (role === "host") {
      if (q[0] !== "host") return err(res, 403, "Host token can only use host routes"), true;
      if (m === "POST" && q[1] === "heartbeat" && q.length === 2) return await heartbeat(req, res), true;
      if (m === "GET" && q[1] === "next" && q.length === 3) return next(res, q[2]), true;
      if (m === "POST" && q[1] === "sessions" && q[3] === "events" && q.length === 4) return await hostEvent(req, res, q[2]), true;
      if (m === "GET" && q[1] === "approvals" && q.length === 3) return hostApproval(res, q[2]), true;
      return err(res, 404, "Not found"), true;
    }
    if (q[0] === "host") return err(res, 403, "Device token cannot use host routes"), true;
    if (m === "GET" && q[0] === "hosts" && q.length === 1) return listHosts(res), true;
    if (m === "POST" && q[0] === "sessions" && q.length === 1) return await createSession(req, res), true;
    if (m === "GET" && q[0] === "sessions" && q.length === 2) return getSession(res, q[1]), true;
    if (m === "POST" && q[0] === "sessions" && q[2] === "cancel" && q.length === 3) return cancel(res, q[1]), true;
    if (m === "POST" && q[0] === "approvals" && q.length === 2) return await decide(req, res, q[1]), true;
    return err(res, 404, "Not found"), true;
  };
}
