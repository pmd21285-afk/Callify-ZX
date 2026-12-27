# Callify ZX — Zero-Budget Smart Update ও Push Notification সম্পূর্ণ সেটআপ গাইড (বাংলা)

এই পুরো সিস্টেমটি **Firebase Spark Plan ($0)** এবং **GitHub Free**-তে চলে। কোনো **Blaze Upgrade**, **Billing Account**, **Cloud Functions deploy**, বা **Paid Hosting/API** লাগবে না।

> **নিরাপত্তা নিয়ম:** `FIREBASE_SERVICE_ACCOUNT_JSON` কখনো APK, Source Code বা Public GitHub Repo-তে commit করবেন না। এটি শুধু **GitHub Repository Secrets**-এ থাকবে।

---

## ধাপ ১ — প্রজেক্টটি GitHub-এ যুক্ত করুন (Free)
1. AI Studio-এর **GitHub বাটন** থেকে আপনার একটি GitHub Repository তৈরি/যুক্ত করুন।
2. এই ফাইলগুলো repo-তে push হয়েছে কি না নিশ্চিত করুন:
   - `.github/workflows/callify-release-publish.yml`
   - `.github/workflows/callify-fcm-dispatch.yml`
   - `scripts/publish_release_firestore_and_fcm.mjs`
   - `scripts/send_fcm_push_v1.mjs`
   - `releases/Callify_ZX_v1.5.2.apk`

---

## ধাপ ২ — Firebase Console থেকে Service Account Key নিন (Blaze ছাড়াই Free)
1. যান: **Firebase Console → Project Settings → Service accounts**।
2. ক্লিক করুন: **Generate new private key → Generate key**।
3. একটি `.json` ফাইল ডাউনলোড হবে (এটি কারো সাথে শেয়ার করবেন না)।
4. Firebase Spark Plan অপরিবর্তিত আছে কি না দেখে নিন (**Usage and billing → Spark plan**)।

---

## ধাপ ৩ — GitHub Repository Secret সেট করুন
1. আপনার GitHub Repo খুলুন → **Settings → Secrets and variables → Actions → New repository secret**।
2. **Name**: `FIREBASE_SERVICE_ACCOUNT_JSON`
3. **Secret**: ডাউনলোড করা `.json` ফাইলের সম্পূর্ণ text paste করুন।
4. **Add secret** ক্লিক করুন।

---

## ধাপ ৪ — GitHub Releases-এ Free APK Hosting + Auto Manifest Publish
1. GitHub Repo → **Releases → Draft a new release**।
2. **Tag**: `v1.5.2` (পরের ভার্সনে `v1.5.3`)।
3. **Release title**: `Callify ZX v1.5.2`।
4. **Release notes**-এ লিখুন (Optional Update-এর জন্য):
   ```
   versionCode=4
   - Smart Update diagnostics fixed
   - Universal Push Notification center added
   ```
   > **Mandatory / Critical Update** করতে চাইলে নোটে লিখুন: `[critical]` বা `mandatory=true`।
5. নিচে **Attach binaries** বক্সে `releases/Callify_ZX_v1.5.2.apk` আপলোড করুন।
6. **Publish release** ক্লিক করুন।

### অটোমেটিকভাবে যা ঘটবে (GitHub Actions):
- `.github/workflows/callify-release-publish.yml` চালু হবে।
- APK-এর **ZIP integrity, byte size এবং SHA-256** যাচাই করবে।
- আসল **HTTPS Release URL** তৈরি করবে:
  `https://github.com/<আপনার-username>/<repo>/releases/download/v1.5.2/Callify_ZX_v1.5.2.apk`
- `update_manifest.json` তৈরি করে ওই Release-এ আপলোড করবে (স্থায়ী লিংক: `https://github.com/<আপনার-username>/<repo>/releases/latest/download/update_manifest.json`)।
- **Firestore named database** (`ai-studio-android-callify-ee0d4062-2f1d-471a-8e97-a59778526aac`)-এর `app_updates/latest` ও `app_update_history` আপডেট করবে।
- সব ইউজারের `callify_updates` topic-এ **স্বয়ংক্রিয় FCM HTTP v1 Push Notification** পাঠাবে।

> **নোট:** Release publish করার সময় `versionCode` দিতে ভুলে গেলে GitHub → **Actions → Callify ZX Zero-Budget Release Publisher → Run workflow** থেকে ম্যানুয়ালি চালানো যাবে।

---

## ধাপ ৫ — Admin থেকে All Users বা Specific User-কে Push Notification পাঠানো
1. GitHub → **Actions → Callify ZX Zero-Budget FCM Push → Run workflow**।
2. **target_type** বেছে নিন:
   - `topic` → `callify_all_users` (সব ইউজার) অথবা `callify_updates` (আপডেট সাবস্ক্রাইবার)
   - `uid` → নির্দিষ্ট ইউজারের **Firebase UID** (স্ক্রিপ্ট নিজেই Firestore `users/{uid}/devices` থেকে ওই ইউজারের সব ফোনের FCM token খুঁজে পাঠাবে!)
   - `token` → নির্দিষ্ট একটি ফোনের FCM token
3. `notification_type`, `title`, `body` দিয়ে **Run workflow** ক্লিক করুন।

> অ্যাপের ভেতরে **Super Admin → Push & Notifications** থেকে ১টি Firestore document লিখেও সাথে সাথে লাইভ/ব্যাকগ্রাউন্ড অ্যালার্ট পাঠানো যায়।

---

## ধাপ ৬ — বাস্তব ফোনে পরীক্ষা করার তালিকা (Checklist)
1. **Android 13+ Permission:** অ্যাপ খুলে `POST_NOTIFICATIONS` allow করুন।
2. **Screen Off পরীক্ষা:** ফোনের স্ক্রিন বন্ধ করে GitHub Actions থেকে `callify_all_users` বা নিজের `uid`-তে test notification পাঠান।
3. **Background পরীক্ষা:** Home বাটন চেপে অ্যাপ background-এ রেখে push পাঠান এবং notification tap করে সঠিক স্ক্রিনে (Smart Update বা Updates tab) যায় কি না দেখুন।
4. **App-Killed (স্বাভাবিক বন্ধ) পরীক্ষা:** Recent Apps থেকে Callify ZX swipe করে বন্ধ করে `Run workflow` চালান। High-priority `app_update` / `security_alert` push আসা উচিত।
5. **Update + SHA-256 পরীক্ষা:** পরের ভার্সন (যেমন `versionCode=5`) publish করে পুরনো ফোনে Optional ও Mandatory (`[critical]`) দুটোই পরীক্ষা করুন।

---

## গুরুত্বপূর্ণ Android সীমাবদ্ধতা (সত্য তথ্য)
- **Force Stop:** ইউজার যদি ফোনের *Settings → Apps → Callify ZX → Force Stop* চাপে, তবে Android OS নিজেই সব FCM push ও background listener **সম্পূর্ণ বন্ধ করে দেয়**। ইউজার নিজে আবার অ্যাপ খোলা পর্যন্ত কোনো push পৌঁছাবে না — এটি Android-এর নিয়ম।
- **Battery Saver / OEM Killer:** Xiaomi/Redmi, Oppo/Realme, Vivo, Samsung ইত্যাদিতে *Battery → Unrestricted / No restrictions* চালু না রাখলে background notification দেরিতে আসতে পারে।
