# IBPS CA MCQ

Offline IBPS Clerk current-affairs MCQ practice app (9,772 questions, Feb–Nov 2026 + static GK + Oliveboard capsule + Mock Archive), 49 timed Mock Tests and 100 Practice Sets.

- `overlay/android/app/src/main/assets/index.html` is the whole app (shown in a WebView).
- `overlay/android/app/src/main/assets/data.js` holds the question bank.
- Progress is saved on the phone by question id, so adding December later keeps all old progress.
- Every push builds a signed APK on GitHub Actions and publishes it under Releases.
- The app updates itself from the latest Release (Settings, Check for updates).

Secrets needed in the GitHub repo: `SIGNING_KEY` (base64 keystore) and `SIGNING_PASSWORD`.
Repo name must be `ibps-ca-mcq` under `shivamkumar-ds` (it is hard-coded as `REPO` in MainActivity.kt).

## Questions

All question files live in `overlay/android/app/src/main/assets/questions/`. Each one is `{"meta": {...}, "mcqs": [...]}`.

- On every build, `tool/make_data.py` merges every `.json` in that folder by `id` into `assets/data.js`.
- To add December or another bank, upload its JSON into that folder. No other change is needed.
- `set` can be `core`, `filler` or `static`. `subtopic` can be a string or null, and the app shows a Subtopic filter for it.
- Keep the ids stable. Progress on the phone is saved by `id`, so it is kept across updates.


## Mock tests and practice sets
Put the test files in `overlay/android/app/src/main/assets/tests/`:
- Mocks: `{meta, mocks:[{mock_no,title,duration_minutes,total_marks,questions:[...]}]}` (Section A/B, 2 or 1 marks).
- Practice sets: `{meta, sets:[{set_no,title,duration_minutes,total_marks,questions:[...]}]}` (all 1 mark).

`tool/make_data.py` checks that every question id exists in the bank and writes `assets/tests.js` (ids only, no duplicate text).
Negative marking is 1/4 of the question's marks. The timer is based on the saved start time, so it stays right in the background,
and an attempt in progress is resumed (or auto-submitted if time ran out) when the app is reopened. Answered questions also update the normal progress by id.
