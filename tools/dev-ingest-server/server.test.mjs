// Contract tests for the dev ingest server. Run: node --test tools/dev-ingest-server/
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

process.env.DEV_INGEST_TOKEN = "test-token";
process.argv.push("--data", mkdtempSync(join(tmpdir(), "ingest-")), "--processing-ms", "0");
const { server } = await import("./server.mjs");
let base;
before(() => new Promise((r) => server.listen(0, "127.0.0.1", () => { base = `http://127.0.0.1:${server.address().port}/api/os/v1`; r(); })));
after(() => server.close());

const H = { authorization: "Bearer test-token", "content-type": "application/json" };
const sha = (b) => createHash("sha256").update(b).digest("hex");
const segs = [Buffer.alloc(100, 1), Buffer.alloc(80, 2)];
const manifest = (key) => ({
  idempotencyKey: key, clientRecordingId: "r1", title: "T", mode: "VOICE_NOTE", capturedAt: 0, durationMs: 2000,
  format: { container: "wav", codec: "pcm_s16le", sampleRateHz: 16000, channels: 1, bitsPerSample: 16 },
  segments: segs.map((b, index) => ({ index, bytes: b.length, sha256: sha(b), durationMs: 1000 })),
});
const post = (p, body) => fetch(base + p, { method: "POST", headers: H, body: JSON.stringify(body) });
const put = (p, buf, hash) => fetch(base + p, { method: "PUT", headers: { ...H, "x-content-sha256": hash }, body: buf });

test("rejects missing token", async () => {
  const r = await fetch(base + "/uploads", { method: "POST", body: "{}" });
  assert.equal(r.status, 401);
});

test("full flow with resume, idempotency and verification", async () => {
  const c1 = await (await post("/uploads", manifest("k1"))).json();
  assert.deepEqual(c1.receivedSegments, []);
  assert.equal((await put(`/uploads/${c1.uploadId}/segments/0`, segs[0], sha(segs[0]))).status, 201);

  const replay = await (await post("/uploads", manifest("k1"))).json();
  assert.equal(replay.uploadId, c1.uploadId, "same idempotency key, same upload");
  assert.deepEqual(replay.receivedSegments, [0], "server reports what it already has");

  assert.equal((await post(`/uploads/${c1.uploadId}/complete`, {})).status, 409, "cannot complete with a missing segment");
  const tampered = Buffer.alloc(80, 9);
  assert.equal((await put(`/uploads/${c1.uploadId}/segments/1`, tampered, sha(segs[1]))).status, 422, "body hash is verified");
  assert.equal((await put(`/uploads/${c1.uploadId}/segments/1`, segs[1], sha(segs[1]))).status, 201);
  assert.equal((await put(`/uploads/${c1.uploadId}/segments/1`, segs[1], sha(segs[1]))).status, 200, "re-send is harmless");

  const { jobId } = await (await post(`/uploads/${c1.uploadId}/complete`, {})).json();
  const again = await (await post(`/uploads/${c1.uploadId}/complete`, {})).json();
  assert.equal(again.jobId, jobId, "complete is idempotent");

  const j = await (await fetch(`${base}/jobs/${jobId}`, { headers: H })).json();
  assert.equal(j.state, "completed");
  assert.equal(j.result.verifiedSegments, 2);
  assert.equal(j.result.transcript, null, "never invents a transcript");
});
