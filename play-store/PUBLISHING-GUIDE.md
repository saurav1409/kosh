# Publishing Kosh on Google Play

What is in this folder, what you still have to do yourself, and the answers to paste into Play Console.

## What is ready

| Needed for Play | Where it is |
|---|---|
| Store text (name, short and full description) | `listing.md` |
| App icon 512 × 512 | `graphics/icon-512.png` |
| Feature graphic 1024 × 500 | `graphics/feature-graphic-1024x500.png` |
| 8 phone screenshots, 1080 × 1920 | `graphics/screenshots/` |
| Privacy policy page | `privacy-policy.html` (fill in the three `[...]` blanks, then host it) |
| Answers for the Play Console forms | this file, below |
| The app itself (`.aab`) | built in step 2 below, once you have a signing key |

The app already targets Android 16 (API 36), which Google requires for new apps since 31 August 2026.

## Step 1 — Create your signing key (once, about a minute)

Play only accepts an app signed with your own key. You create it, so only you know its password.
Run this in a terminal from the project folder and answer the questions (use the same password for both prompts if asked twice):

```bash
"$HOME/.jdks/jbr-21.0.11/bin/keytool.exe" -genkeypair -v -keystore upload-keystore.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
```

Then copy `keystore.properties.example` to `keystore.properties` and replace both `PUT_YOUR_KEYSTORE_PASSWORD_HERE`
entries with that password.

Keep `upload-keystore.jks` and its password somewhere safe outside this folder as well (a password manager, a
private drive). Both files are already excluded from git. If you lose the key you can ask Google to reset it,
but that takes days.

## Step 2 — Build the file you upload

```bash
JAVA_HOME="$HOME/.jdks/jbr-21.0.11" ./gradlew bundleRelease
```

The result is `app/build/outputs/bundle/release/app-release.aab`. That is the file Play Console asks for.

For every later update, raise `versionCode` (1 → 2 → 3 …) and `versionName` in `app/build.gradle.kts` first;
Play rejects an upload whose `versionCode` it has seen before.

## Step 3 — Play Console account

1. Sign up at https://play.google.com/console with a Google account. There is a one-time US$25 registration fee
   and an identity check (government ID; an address proof may be asked for).
2. Choose **Personal** unless you have a registered organisation.

**Important for personal accounts:** Google requires a new personal account to run a **closed test with at least
12 testers who stay opted in for 14 days in a row** before it lets you apply for production (public) release.
So plan on: closed test first, public listing roughly two to three weeks later. Line up 12 people with Android
phones and Gmail addresses.

## Step 4 — Host the privacy policy

Play needs a public web address for the policy. The simplest free route is GitHub Pages: put `privacy-policy.html`
in a public repository, enable Pages, and use the resulting URL. Any public page works (Google Sites, your own
site). Fill in the effective date, your name and a support e-mail first.

## Step 5 — Create the app and fill in "App content"

Create app → name `Kosh: Expense & Net Worth`, language English (India), App, Free.

Then Policy → App content. Suggested answers:

| Section | Answer |
|---|---|
| Privacy policy | the URL from step 4 |
| App access | All functionality is available without special access (no login) |
| Ads | No, my app does not contain ads |
| Content rating | Category: Utility / Productivity. Answer "No" to violence, sexual content, language, drugs, gambling, user-to-user communication, sharing location, and digital purchases. Result should be "Everyone" / IARC 3+ |
| Target audience | 18 and over |
| News app | No |
| Data safety | see below |
| Government app | No |
| Financial features | "My app doesn't provide any financial features" — Kosh only tracks the user's own records; it does not lend, bank, pay, advise or trade |
| Health | None |
| Sensitive permissions → SMS | see below |

### Data safety form

- Does your app collect or share any of the required user data types? **No**
- (Google counts data as "collected" only if it leaves the device. Kosh has no internet permission and sends
  nothing anywhere, so SMS content and financial entries are processed on-device only.)
- Is all user data encrypted in transit? Not applicable — no data is transmitted.
- Do you provide a way to request data deletion? Data lives only on the device; users delete it in
  Settings → Erase everything, or by uninstalling.

### SMS permission declaration (the part most likely to be scrutinised)

Google restricts `READ_SMS` and `RECEIVE_SMS`. Budget-tracking apps are an allowed exception, but you must
declare it and a reviewer checks it.

- Core functionality / use case to select: **SMS-based money management** (described by Google as "apps that
  track and manage budget").
- Permissions requested: `READ_SMS`, `RECEIVE_SMS`.
- Suggested justification text:

```
Kosh is a personal expense and net worth tracker. Its core feature is automatic expense tracking: it reads
transaction alert SMS sent by the user's banks and card issuers and converts each completed debit or credit
into a transaction record (amount, merchant, account, date). READ_SMS is used to import past bank alerts when
the user turns the feature on; RECEIVE_SMS is used to record new alerts as they arrive. Only messages from
alphanumeric sender IDs that describe a completed transaction are processed; OTPs, promotions and personal
messages are ignored. All processing happens on the device. The app has no INTERNET permission, so SMS content
is never transmitted, shared or sold. Without SMS access the app's main purpose, automatic tracking, does not work.
```

- The form asks for a **short video** showing the feature. Record your screen: open the app, tap the SMS prompt,
  grant the permission, show transactions appearing in the Review inbox with the original SMS visible.
  Upload it to YouTube as "Unlisted" and paste the link.
- The store description must prominently describe this feature. `listing.md` already leads with it.

If the reviewer rejects the declaration, the usual reasons are: the video does not clearly show the SMS
feature, or the description does not make SMS tracking the main feature. Both are fixable and you can resubmit.

### Notification access

Reading other apps' notifications has no separate declaration form, but it must be disclosed. It is described
in the store description and the privacy policy, and it is optional and off by default in the app.

## Step 6 — Store listing

Grow → Store presence → Main store listing. Paste the text from `listing.md` and upload the graphics.

## Step 7 — Closed test, then production

1. Testing → Closed testing → create a track, upload `app-release.aab`, add your testers' e-mail addresses,
   send them the opt-in link. Accept **Play App Signing** when asked (recommended; Google holds the final
   signing key and yours becomes the "upload key").
2. Submit for review. The first review usually takes a few days, sometimes longer when SMS permissions are involved.
3. After 12 testers have been opted in for 14 days, Play Console offers "Apply for production". Answer its
   questions about your test, then create the production release with the same `.aab` (or a newer one).

## Things worth knowing before you submit

- **The app ID `app.kosh` is permanent** once published, and the name "Kosh" was my placeholder. If you want a
  different name or ID, change it before the first upload. Other finance apps may already use the name "Kosh";
  check the Play Store for clashes.
- **Installing the Play version over the copy on your phone will fail**, because that copy is signed with a
  debug key. Back up from Settings → Back up, uninstall, install from Play, then restore.
- **The bank SMS parser has only been tested against sample messages** and whatever your own banks send. Public
  users with other banks will hit formats it misreads; the closed test is the time to collect those.
- **There is no in-app consent screen dedicated to SMS access** beyond the prompt on the Home screen and the
  text in Settings. If the reviewer asks for a "prominent disclosure", that is a small addition to make.
