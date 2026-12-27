#!/usr/bin/env node
/**
 * Zero-Budget Release Publisher for Callify ZX (used by GitHub Actions callify-release-publish.yml).
 * 1. Reads verified release_work/update_manifest.json
 * 2. Updates Firestore app_updates/latest + appends immutable app_update_history/{id}
 * 3. Sends an automatic FCM HTTP v1 data push to topic "callify_updates"
 *
 * Requires FIREBASE_SERVICE_ACCOUNT_JSON in environment (GitHub Repository Secret).
 * NEVER commit credentials or embed them in the Android APK.
 */
import fs from "node:fs";
import admin from "firebase-admin";
import { FieldValue, getFirestore } from "firebase-admin/firestore";

const rawCreds = process.env.FIREBASE_SERVICE_ACCOUNT_JSON || "";
if (!rawCreds.trim()) {
  console.error("Missing FIREBASE_SERVICE_ACCOUNT_JSON secret.");
  process.exit(1);
}

const manifestPath = process.env.MANIFEST_PATH || "release_work/update_manifest.json";
const databaseId = (process.env.FIRESTORE_DATABASE_ID || "").trim();
const sendPush = (process.env.SEND_PUSH || "true").toLowerCase() !== "false";

const serviceAccount = JSON.parse(rawCreds);
const manifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));

if (
  !manifest.versionCode ||
  !manifest.versionName ||
  !String(manifest.fullApkUrl || "").startsWith("https://") ||
  !/^[a-fA-F0-9]{64}$/.test(String(manifest.fullApkSha256 || "")) ||
  !manifest.fullApkSizeBytes
) {
  console.error("Manifest failed strict HTTPS / SHA-256 / size validation:", manifest);
  process.exit(1);
}

const app = admin.initializeApp({
  credential: admin.credential.cert(serviceAccount),
});
const db = databaseId ? getFirestore(app, databaseId) : getFirestore(app);

// Keep strictly inside existing firestore.rules hasOnly allowlist
const payload = {
  versionCode: Number(manifest.versionCode),
  versionName: String(manifest.versionName),
  title: String(manifest.title || `Callify ZX v${manifest.versionName}`),
  releaseDate: String(manifest.releaseDate || ""),
  releaseNotes: Array.isArray(manifest.releaseNotes) ? manifest.releaseNotes.slice(0, 30) : [],
  fullApkUrl: String(manifest.fullApkUrl),
  fullApkSha256: String(manifest.fullApkSha256).toLowerCase(),
  fullApkSizeBytes: Number(manifest.fullApkSizeBytes),
  isMandatory: Boolean(manifest.isMandatory),
  published: true,
  authorName: String(manifest.authorName || "Callify ZX GitHub Release"),
  publishedBy: "github_actions_release",
  updatedAt: FieldValue.serverTimestamp(),
};

await db.collection("app_updates").document("latest").set(payload);

const historyPayload = { ...payload };
delete historyPayload.updatedAt;
historyPayload.createdAt = FieldValue.serverTimestamp();
const historyId = `v${payload.versionCode}_${Date.now()}`;
await db.collection("app_update_history").document(historyId).set(historyPayload);

console.log(`Firestore app_updates/latest updated for v${payload.versionName} (code=${payload.versionCode}).`);

if (sendPush) {
  const sizeMb = (payload.fullApkSizeBytes / (1024 * 1024)).toFixed(1) + " MB";
  const bodyText = payload.isMandatory
    ? `Critical update v${payload.versionName} (${sizeMb}) is available. Please update Callify ZX now.`
    : `Callify ZX v${payload.versionName} (${sizeMb}) is available with new features and bug fixes.`;
  const message = {
    topic: "callify_updates",
    data: {
      type: "app_update",
      eventId: `release_v${payload.versionCode}_${payload.fullApkSha256.slice(0, 8)}`,
      versionCode: String(payload.versionCode),
      versionName: payload.versionName,
      sizeLabel: sizeMb,
      title: payload.isMandatory ? "CALLIFY ZX CRITICAL UPDATE" : "CALLIFY ZX UPDATE AVAILABLE",
      body: bodyText,
    },
    android: {
      priority: "high",
    },
  };
  const msgId = await admin.messaging().send(message);
  console.log("Automatic FCM HTTP v1 update push sent:", msgId);
} else {
  console.log("SEND_PUSH=false; skipped automatic FCM notification.");
}
