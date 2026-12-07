#!/usr/bin/env node
// Foundry OS dev ingest server: a reference implementation of docs/api/foundry-os-ingest-v1.openapi.yaml.
//
// DEVELOPMENT AND TESTING ONLY. It is the "authorised test endpoint" for the vertical slice:
// it verifies uploads and returns an honest receipt. It does NOT transcribe or summarise,
// and says so in every result. It is not Gitwork Foundry and must never be exposed publicly.
//
//   DEV_INGEST_TOKEN=... node tools/dev-ingest-server/server.mjs [--port 8787] [--data ./data]
//
// No dependencies. Storage is a local folder. One process, in-memory job table.

import { createServer } from "node:http";
import { agentRoutes } from "./agent-relay.mjs";
import { createHash, randomBytes, randomUUID, timingSafeEqual } from "node:crypto";
import { mkdirSync, writeFileSync, readFileSync, existsSync, createWriteStream, rmSync, renameSync, statSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const args = Object.fromEntries(
  process.argv.slice(2).reduce((acc, a, i, all) => (a.startsWith("--") ? [...acc, [a.slice(2), all[i + 1]]] : acc), []),
);
const PORT = Number(args.port ?? process.env.PORT ?? 8787);
const HOST = args.host ?? process.env.HOST ?? "0.0.0.0";
const DATA = args.data ?? join(dirname(fileURLToPath(import.meta.url)), "data");
const PROCESSING_MS = Number(args["processing-ms"] ?? 1500);
const MAX_SEGMENT_BYTES = 50 * 1024 * 1024;
const SESSION_TTL_MS = 24 * 60 * 60 * 1000;
const TOKEN = process.env.DEV_INGEST_TOKEN || randomBytes(18).toString("base64url");
const tokenBuf = Buffer.from(TOKEN);

mkdirSync(DATA, { recursive: true });
const statePath = join(DATA, "state.json");
/** uploads: uploadId -> session; byKey: idempotencyKey -> uploadId; jobs: jobId -> job */
const state = existsSync(statePath) ? JSON.parse(readFileSync(statePath, "utf8")) : { uploads: {}, byKey: {}, jobs: {} };
const save = () => {
  writeFileSync(statePath + ".tmp", JSON.stringify(state, null, 2));
  renameSync(statePath + ".tmp", statePath);
};

const json = (res, status, body, headers = {}) => {
  res.writeHead(status, { "content-type": "application/json", "cache-control": "no-store", ...headers });
  res.end(body === undefined ? "" : JSON.stringify(body));
};
const err = (res, status, message) => json(res, status, { error: message });
const log = (...a) => console.log(new Date().toISOString(), ...a); // never logs bodies or tokens

const HOST_TOKEN = process.env.DEV_AGENT_HOST_TOKEN || randomBytes(18).toString("base64url");
const hostTokenBuf = Buffer.from(HOST_TOKEN);
const matches = (given, buf) => given.length === buf.length && timingSafeEqual(given, buf);

/** Returns "phone", "host" or null. Separate tokens so a device can never act as an agent host. */
function role(req) {
  const h = req.headers.authorization ?? "";
  if (!h.startsWith("Bearer ")) return null;
  const given = Buffer.from(h.slice(7));
  if (matches(given, tokenBuf)) return "phone";
  if (matches(given, hostTokenBuf)) return "host";
  return null;
}

async function readJson(req, limit = 1024 * 1024) {
  let size = 0;
  const chunks = [];
  for await (const c of req) {
    size += c.length;
    if (size > limit) throw Object.assign(new Error("Body too large"), { status: 413 });
    chunks.push(c);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}");
  } catch {
    throw Object.assign(new Error("Invalid JSON"), { status: 400 });
  }
}

const isHex64 = (s) => typeof s === "string" && /^[a-f0-9]{64}$/.test(s);

function validateCreate(b) {
  const problems = [];
  if (typeof b.idempotencyKey !== "string" || !b.idempotencyKey) problems.push("idempotencyKey");
  if (typeof b.clientRecordingId !== "string") problems.push("clientRecordingId");
  if (!Array.isArray(b.segments) || b.segments.length === 0 || b.segments.length > 2000) problems.push("segments");
  else
    b.segments.forEach((s, i) => {
      if (!Number.isInteger(s.index) || s.index < 0) problems.push(`segments[${i}].index`);
      if (!isHex64(s.sha256)) problems.push(`segments[${i}].sha256`);
      if (!Number.isInteger(s.bytes) || s.bytes <= 0 || s.bytes > MAX_SEGMENT_BYTES) problems.push(`segments[${i}].bytes`);
    });
  return problems;
}

async function createUpload(req, res) {
  const b = await readJson(req);
  const problems = validateCreate(b);
  if (problems.length) return err(res, 400, `Invalid fields: ${problems.join(", ")}`);
  const existing = state.byKey[b.idempotencyKey];
  if (existing && state.uploads[existing]) {
    const u = state.uploads[existing];
    log("create (idempotent replay)", existing);
    return json(res, 200, { uploadId: existing, recordingId: u.recordingId, receivedSegments: Object.keys(u.received).map(Number) });
  }
  const uploadId = randomUUID();
  state.uploads[uploadId] = {
    recordingId: `rec_${randomUUID()}`,
    createdAt: Date.now(),
    title: String(b.title ?? "Recording").slice(0, 200),
    mode: String(b.mode ?? "GENERAL").slice(0, 40),
    durationMs: Number(b.durationMs) || 0,
    format: b.format ?? null,
    manifest: Object.fromEntries(b.segments.map((s) => [s.index, { sha256: s.sha256, bytes: s.bytes }])),
    received: {},
    jobId: null,
  };
  state.byKey[b.idempotencyKey] = uploadId;
  save();
  log("create", uploadId, `${b.segments.length} segments`);
  json(res, 201, { uploadId, recordingId: state.uploads[uploadId].recordingId, receivedSegments: [] });
}

async function putSegment(req, res, uploadId, index) {
  const u = state.uploads[uploadId];
  if (!u || Date.now() - u.createdAt > SESSION_TTL_MS) return err(res, 404, "Unknown or expired upload");
  const expected = u.manifest[index];
  if (!expected) return err(res, 400, `Segment ${index} is not in the manifest`);
  const claimed = String(req.headers["x-content-sha256"] ?? "");
  if (claimed !== expected.sha256) return err(res, 422, `Segment ${index} hash header does not match the manifest`);
  if (u.received[index]) {
    req.resume();
    return json(res, 200, { index, status: "already-received" });
  }
  const dir = join(DATA, "uploads", uploadId);
  mkdirSync(dir, { recursive: true });
  const tmp = join(dir, `${index}.part`);
  const hash = createHash("sha256");
  let size = 0;
  const out = createWriteStream(tmp);
  try {
    for await (const chunk of req) {
      size += chunk.length;
      if (size > MAX_SEGMENT_BYTES) throw Object.assign(new Error("Segment too large"), { status: 413 });
      hash.update(chunk);
      if (!out.write(chunk)) await new Promise((r) => out.once("drain", r));
    }
    await new Promise((r, j) => out.end((e) => (e ? j(e) : r())));
  } catch (e) {
    out.destroy();
    rmSync(tmp, { force: true });
    throw e;
  }
  const actual = hash.digest("hex");
  if (actual !== expected.sha256 || size !== expected.bytes) {
    rmSync(tmp, { force: true });
    log("segment rejected", uploadId, index, "hash/size mismatch");
    return err(res, 422, `Segment ${index} failed verification (sha256 or size mismatch)`);
  }
  renameSync(tmp, join(dir, `${index}.wav`));
  u.received[index] = { bytes: size, at: Date.now() };
  save();
  log("segment ok", uploadId, index, `${size}B`);
  json(res, 201, { index, status: "verified" });
}

function complete(res, uploadId) {
  const u = state.uploads[uploadId];
  if (!u) return err(res, 404, "Unknown upload");
  const missing = Object.keys(u.manifest).filter((i) => !u.received[i]);
  if (missing.length) return err(res, 409, `Missing segments: ${missing.join(", ")}`);
  if (!u.jobId) {
    u.jobId = `job_${randomUUID()}`;
    state.jobs[u.jobId] = { uploadId, state: "processing", startedAt: Date.now() };
    save();
    log("complete", uploadId, "->", u.jobId);
  }
  json(res, 202, { jobId: u.jobId });
}

function job(res, jobId) {
  const j = state.jobs[jobId];
  if (!j) return err(res, 404, "Unknown job");
  if (j.state === "processing" && Date.now() - j.startedAt >= PROCESSING_MS) {
    const u = state.uploads[j.uploadId];
    const totalBytes = Object.values(u.received).reduce((a, r) => a + r.bytes, 0);
    const n = Object.keys(u.received).length;
    const mins = Math.floor(u.durationMs / 60000), secs = Math.round((u.durationMs % 60000) / 1000);
    j.state = "completed";
    j.result = {
      title: u.title,
      summary: `Received and verified ${n} segment${n === 1 ? "" : "s"} (${(totalBytes / 1048576).toFixed(2)} MB, ${mins}m ${secs}s). SHA-256 matched for every segment.`,
      processedBy: "Dev ingest server",
      verifiedSegments: n,
      totalBytes,
      transcript: null,
      actionItems: [],
      notes: ["This development server stores and verifies audio only. No transcription or summary was generated."],
    };
    save();
  }
  if (j.state === "processing") return json(res, 200, { jobId, state: "processing", retryAfterMs: 1000 });
  json(res, 200, { jobId, state: j.state, result: j.result ?? null, error: j.error ?? null });
}

const agent = agentRoutes({ state, save, json, err, readJson });

export const server = createServer(async (req, res) => {
  const url = new URL(req.url, "http://local");
  const p = url.pathname.split("/").filter(Boolean); // api os v1 ...
  try {
    if (req.method === "GET" && url.pathname === "/healthz") return json(res, 200, { ok: true });
    if (p[0] !== "api" || p[1] !== "os" || p[2] !== "v1") return err(res, 404, "Not found");
    const who = role(req);
    if (!who) return err(res, 401, "Missing or invalid bearer token");
    const r = p.slice(3);
    if (await agent(req, res, r, who)) return;
    if (who !== "phone") return err(res, 403, "Host token cannot use ingest routes");
    if (req.method === "POST" && r.length === 1 && r[0] === "uploads") return await createUpload(req, res);
    if (req.method === "PUT" && r.length === 4 && r[0] === "uploads" && r[2] === "segments" && /^\d+$/.test(r[3]))
      return await putSegment(req, res, r[1], Number(r[3]));
    if (req.method === "POST" && r.length === 3 && r[0] === "uploads" && r[2] === "complete") return complete(res, r[1]);
    if (req.method === "GET" && r.length === 2 && r[0] === "jobs") return job(res, r[1]);
    err(res, 404, "Not found");
  } catch (e) {
    const status = e.status ?? 500;
    if (status === 500) log("error", e.message);
    if (!res.headersSent) err(res, status, status === 500 ? "Internal error" : e.message);
  }
});

if (import.meta.url === `file://${process.argv[1]}`) {
  server.listen(PORT, HOST, () => {
    console.log(`Foundry OS dev ingest server on http://${HOST}:${PORT}  (data: ${DATA})`);
    console.log(`Device token: ${process.env.DEV_INGEST_TOKEN ? "(from DEV_INGEST_TOKEN)" : TOKEN}`);
    console.log(`Agent host token: ${process.env.DEV_AGENT_HOST_TOKEN ? "(from DEV_AGENT_HOST_TOKEN)" : HOST_TOKEN}`);
    console.log("DEVELOPMENT ONLY. Do not expose to the internet.");
  });
}
export { TOKEN };
