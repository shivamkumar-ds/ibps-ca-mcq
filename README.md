# IBPS CA MCQ

Offline IBPS Clerk current-affairs MCQ practice app (FINAL bank v10: 11,673 questions, Feb–Dec 2026 + static GK + Oliveboard capsule + Mock Archive + 115 "Doubtful – Review"), 30 timed GA Mock Tests and Most Probable (4 sets × 150).

- `overlay/android/app/src/main/assets/index.html` is the whole app (shown in a WebView).
- `overlay/android/app/src/main/assets/data.js` holds the question bank.
- Progress is saved on the phone by question id, so adding December later keeps all old progress.
- Every push builds a signed APK on GitHub Actions and publishes it under Releases.
- The app updates itself from the latest Release (Settings, Check for updates).

Secrets needed in the GitHub repo: `SIGNING_KEY` (base64 keystore) and `SIGNING_PASSWORD`.
Repo name must be `ibps-ca-mcq` under `shivamkumar-ds` (it is hard-coded as `REPO` in MainActivity.kt).

## Questions

All question files live in `overlay/android/app/src/main/assets/questions/`. Each one is `{"meta": {...}, "mcqs": [...]}`.

- `tool/make_data.py` merges every `.json` in that folder by `id` into `assets/data.js` (run it before uploading; `data.js` is what the app reads). Old files listed in `SUPERSEDED` in that script are skipped.
- To add December or another bank, upload its JSON into that folder. No other change is needed.
- `set` can be `core`, `filler` or `static`. `subtopic` can be a string or null, and the app shows a Subtopic filter for it.
- Keep the ids stable. Progress on the phone is saved by `id`, so it is kept across updates.


## Mock tests and Most Probable
Put the test files in `overlay/android/app/src/main/assets/tests/`:
- Mocks: `IBPS_Clerk_Mains_30_GA_Mocks.json` = `{meta, mocks:[{mock_no,title,duration_minutes,total_marks,questions:[...]}]}`. 40 Q, 50 marks, 20 min, 1.25 marks each (no 2-mark section any more).
- Most Probable: `IBPS_Clerk_Most_Probable_4x300.json` = `{meta, sets:[{set_no,title,covers,questions:[...]}]}`. In the app: Learn mode (answer after each tap, topic filter, only wrong) and Test mode in chunks of 40 inside each 150 (Top 150: Q1–40 … 121–150, Extra 150: Q151–190 … 271–300), 20 min each.

`tool/make_data.py` checks that every question id exists in the bank and writes `assets/tests.js` (ids only, no duplicate text).
Score = marks of correct − 1/4 × marks of wrong (−0.3125 per wrong). The timer is based on the saved start time, so it stays right in the
background, and an attempt in progress is resumed (or auto-submitted if time ran out) when the app is reopened. Answered questions also
update the normal progress by id (a wrong answer goes into revision).

## Doubtful – Review
Questions with month "Doubtful – Review" (month_order 99, set "doubtful") have an answer that may be wrong. They show a yellow note
with `review_reason`, are a separate filter at the end of the month list, and are left out of practice unless you pick that filter.

## Mocks v2 and Most Expected (25 Dec)
- `tests/IBPS_Clerk_Mains_20_GA_Mocks_v2.json` (file name contains "v2") → "Mocks v2 (Recommended)" at the top of Mock Tests;
  the old 30 are under "Old Mocks (v1)" (tap to open). Attempts are kept separately (keys v1..v20 / m1..m30).
- `tests/IBPS_Clerk_Most_Expected_Extra_Set.json` → Set 5 and Set 6 in Most Probable, listed first. Its 147 questions are
  not in the bank, so make_data.py adds them to the bank as month "Most Expected (Coaching)" (they work in Revise, search,
  stats). `in_app_bank: "no"` shows a NEW badge.

## Most Probable ALL v3 (26 Dec)
`tests/IBPS_Clerk_Most_Probable_ALL_v3.json` (sets 1–7) replaces the 4 x 300 file and the Most Expected file. Sets 5, 6, 7 are
listed first. Progress is per question id, so a question that is in several sets (or a month) counts everywhere.
Final Strike's 655 new questions (FS-…) join the bank as month "Final Strike (Vivek Sir)". Tests inside a set: 40 Q each inside
every block of 150; sets with more than 9 tests number the 10th onwards set*1000+k (7010…7023).
The final set button is gone; Home and Revise show "Revise N due" and "★ Starred (n)".
