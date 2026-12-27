#!/usr/bin/env node
/**
 * Zero-Budget FCM HTTP v1 Sender for Callify ZX (used by GitHub Actions workflow_dispatch).
 * Requires FIREBASE_SERVICE_ACCOUNT_JSON in environment (GitHub Repository Secret).
 * Supports:
 *   - TARGET_TYPE=topic -> sends to topic (e.g. callify_all_users or callify_updates)
 *   - TARGET_TYPE=uid   -> looks up all FCM device tokens under users/{uid}/devices in Firestore
 *   - TARGET_TYPE=token -> sends to a single FCM device token
 *
 * NEVER bundle this script or any service account key inside the Android APK.
 */
import admin from "firebase-admin";
import { getFirestore } from "firebase-admin/firestore";

const rawCreds = process.env.FIREBASE_SERVICE_ACCOUNT_JSON || "";
if (!rawCreds.trim()) {
  console.error("Missing FIREBASE_SERVICE_ACCOUNT_JSON secret in environment.");
  process.exit(1);
}

let serviceAccount;
try {
  serviceAccount = JSON.parse(rawCreds);
} catch (err) {
  console.error("FIREBASE_SERVICE_ACCOUNT_JSON is not valid JSON:", err.message);
  process.exit(1);
}

const databaseId = (process.env.FIRESTORE_DATABASE_ID || "").trim();
const targetType = (process.env.TARGET_TYPE || "topic").trim().toLowerCase();
const targetValue = (process.env.TARGET_VALUE || "callify_updates").trim();
const notifType = (process.env.NOTIFICATION_TYPE || "update_announcement").trim();
const title = (process.env.NOTIF_TITLE || "").trim();
const body = (process.env.NOTIF_BODY || "").trim();
const eventId = (process.env.EVENT_ID || `evt_${Date.now()}`).trim();
const versionCode = (process.env.VERSION_CODE || "").trim();
const versionName = (process.env.VERSION_NAME || "").trim();
const sizeLabel = (process.env.SIZE_LABEL || "").trim();
const targetUids = (process.env.TARGET_UIDS || "").trim();

if (!title || !body || !targetValue) {
  console.error("TARGET_VALUE, NOTIF_TITLE, and NOTIF_BODY are required.");
  process.exit(1);
}

const isHighPriority =
  notifType === "security_alert" ||
  notifType === "maintenance" ||
  notifType === "app_update";

const data = {
  type: notifType,
  eventId,
  title: title.slice(0, 100),
  body: body.slice(0, 500),
};
if (versionCode) data.versionCode = versionCode;
if (versionName) data.versionName = versionName;
if (sizeLabel) data.sizeLabel = sizeLabel;
if (targetUids) data.targetUids = targetUids;

const app = admin.initializeApp({
  credential: admin.credential.cert(serviceAccount),
});

const androidConfig = {
  priority: isHighPriority ? "high" : "normal",
};

if (targetType === "uid") {
  const db = databaseId ? getFirestore(app, databaseId) : getFirestore(app);
  const uids = targetValue
    .split(",")
    .map((u) => u.trim())
    .filter(Boolean);
  if (uids.length === 0) {
    console.error("No valid Firebase UID provided.");
    process.exit(1);
  }

  const tokens = [];
  for (const uid of uids) {
    const snap = await db.collection("users").doc(uid).collection("devices").get();
    snap.forEach((doc) => {
      const tok = String(doc.get("fcmToken") || "").trim();
      if (tok.length >= 10 && !tokens.includes(tok)) {
        tokens.push(tok);
      }
    });
  }

  if (tokens.length === 0) {
    console.error("No registered FCM device tokens found for UID(s):", uids.join(", "));
    process.exit(2);
  }

  data.targetUids = uids.join(",");
  const res = await admin.messaging().sendEachForMulticast({
    tokens,
    data,
    android: androidConfig,
  });
  console.log(
    `FCM HTTP v1 multicast sent: success=${res.successCount}, failure=${res.failureCount}, eventId=${eventId}`
  );
  res.responses.forEach((r, idx) => {
    if (!r.success) {
      console.warn(`Token #${idx} failed:`, r.error?.code || r.error?.message);
    }
  });
} else if (targetType === "token") {
  const response = await admin.messaging().send({
    token: targetValue,
    data,
    android: androidConfig,
  });
  console.log("FCM HTTP v1 token message sent:", response, { eventId, notifType });
} else {
  const response = await admin.messaging().send({
    topic: targetValue,
    data,
    android: androidConfig,
  });
  console.log("FCM HTTP v1 topic message sent:", response, { eventId, targetValue, notifType });
}
